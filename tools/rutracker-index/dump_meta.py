"""Titles, poster links and short descriptions from RuTracker's official XML dump.

RuTracker publishes a full dump of its releases (topic t=5591249, a torrent with rutracker-YYYYMMDD.xml.xz).
The live API no longer returns titles, so the daily snapshot takes them from the newest dump:
  <torrent id=".." registred_at=".." size="..">
    <title>..</title> <torrent hash=".." tracker_id=".."/> <forum id="..">..</forum> <content>BBCode</content> ...
  </torrent>
The dump is fetched only when its info_hash changes (every few months); otherwise the previous metadata is reused.
"""

import html
import io
import lzma
import pathlib
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

DUMP_TOPIC_ID = "5591249"
DUMP_FORUM_ID = "10"
# RuTracker's open magnet announcers (no passkey) plus DHT.
TRACKERS = [f"http://bt{n}.t-ru.org/ann?magnet" for n in ("", "2", "3", "4")]
# Public trackers as well (checked 2026-12-13): the dump swarm is still found if RuTracker's tracker is unreachable.
TRACKERS += [
    "http://tracker.opentrackr.org:1337/announce",
    "http://bt1.archive.org:6969/announce",
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://tracker.torrent.eu.org:451/announce",
]
DESCRIPTION_LIMIT = 600

_IMG = re.compile(r"\[img(?:=[^\]]*)?\]\s*(https?://[^\s\[\]\"'<>]+?)\s*\[/img\]", re.IGNORECASE)
# Forum chrome, not a release poster: smileys, rating/quality badges, tracker banners, counters.
_NOT_POSTER = re.compile(r"(smile|smiley|emoji|/icons?/|badge|banner|button|userbar|counter|spacer|static\.t-ru\.org)", re.IGNORECASE)
_TAG = re.compile(r"\[/?[a-z*]+(?:=[^\]]*)?\]", re.IGNORECASE)
_DROP_BLOCKS = re.compile(r"\[(img|code|spoiler|hide)(?:=[^\]]*)?\].*?\[/\1\]", re.IGNORECASE | re.DOTALL)


def poster_url(content):
    """First image of the post that is not forum chrome: on RuTracker that is the release poster."""
    for match in _IMG.finditer(content or ""):
        url = html.unescape(match.group(1))
        if not _NOT_POSTER.search(url):
            return url.replace("http://", "https://", 1) if url.startswith("http://") else url
    return None


def short_description(content, limit=DESCRIPTION_LIMIT):
    """Plain text of the post (no BBCode, images, spoilers) cut at a word boundary."""
    text = _DROP_BLOCKS.sub(" ", content or "")
    text = _TAG.sub("", text)
    text = html.unescape(text)
    return _cut(" ".join(text.split()), limit)


def _cut(text, limit):
    """text cut at a word boundary to at most limit characters (plus an ellipsis)."""
    if len(text) <= limit:
        return text
    cut = text[:limit]
    return (cut[: cut.rfind(" ")] if " " in cut else cut).rstrip(" ,.;:-") + "…"


_LINE_FIELD = re.compile(r"^[ \t]*([А-ЯЁA-Z][А-ЯЁа-яёA-Za-z .()/-]{1,40}?)[ \t]*:[ \t]*", re.MULTILINE)
# Post labels -> field; "_" marks known fields that only end the description block.
LABELS = {
    "описание": "description", "аннотация": "description", "о книге": "description", "сюжет": "description",
    "исполнитель": "narrator", "исполнители": "narrator", "читает": "narrator", "чтец": "narrator",
    "год выпуска": "year", "год издания": "year", "год": "year",
    "жанр": "genre",
    "время звучания": "duration", "продолжительность": "duration", "длительность": "duration",
}
_ENDS_DESCRIPTION = (
    "автор", "фамилия автора", "имя автора", "издательство", "тип аудиокниги", "аудиокодек", "битрейт", "битрейт аудио",
    "формат", "качество", "доп. информация", "дополнительная информация", "цикл", "серия", "цикл/серия", "номер книги",
    "перевод", "переводчик", "язык", "примечание", "музыка", "звукорежиссер", "обложка", "иллюстрации", "размер",
)
_INLINE_FIELD = re.compile(r"\b[А-ЯЁ][а-яё]+(?: [а-яё]+)?: ")
_JUNK = re.compile(r"(скача|торрент|раздач|битрейт|kbps|\bmp3\b|\bflac\b|сидир|зеркал|релиз|https?://|www\.)")  # matched on lowercased text
_SERIES_PREFIX = re.compile(r"^(?:Серия|Цикл)\s*:\s*[^«.]{1,80}?\(\d+\)\s*")


def post_fields(content):
    """{field: raw value} from the 'Label: value' lines of a release post; the description runs until the next known label."""
    text = _DROP_BLOCKS.sub("\n", content or "")
    text = html.unescape(_TAG.sub("", text)).replace("\r", "")
    labels = [(m, m.group(1).strip().lower()) for m in _LINE_FIELD.finditer(text)]
    known = [(m, label) for m, label in labels if label in LABELS or label in _ENDS_DESCRIPTION]
    fields = {}
    for i, (match, label) in enumerate(known):
        key = LABELS.get(label)
        if not key or key in fields:
            continue
        end = known[i + 1][0].start() if i + 1 < len(known) else len(text)
        value = text[match.end():end] if key == "description" else text[match.end():].split("\n", 1)[0]
        fields[key] = value.strip()
    return fields


def clean_description(text, limit=DESCRIPTION_LIMIT):
    """The annotation or '' when it reads like release notes, links or a field list rather than a book description."""
    # Only the opening is looked at: it decides junk vs annotation and is all that is kept (fast on huge posts).
    text = " ".join((text or "")[: limit * 4].split())
    # A leading "Серия: Мир Полудня (4)" / "Цикл: ..." line is catalog data, not the annotation.
    text = _SERIES_PREFIX.sub("", text, count=1)
    text = _drop_shouting(text)
    head = text[: limit * 2]
    if len(text) < 80 or len(_JUNK.findall(head.lower())) >= 2 or len(_INLINE_FIELD.findall(head)) >= 3:
        return ""
    return _cut(text, limit)


def _drop_shouting(text):
    """Drops leading sentences written in capitals (legal notices such as 'НАСТОЯЩИЙ МАТЕРИАЛ … АГЕНТОМ …')."""
    while True:
        end = text.find(". ")
        head = text[: end if end > 0 else len(text)]
        letters = [c for c in head if c.isalpha()]
        if len(letters) < 20 or sum(c.isupper() for c in letters) < 0.7 * len(letters):
            return text
        text = text[end + 2 :] if end > 0 else ""


def clean_narrator(text):
    text = re.sub(r"\s+", " ", (text or "").split("\n")[0]).strip(" .,;-")
    if not text or len(text) > 80 or re.search(r"\d|https?://|[\[\]{}<>]", text) or text.lower() in ("нет", "не указан", "неизвестен"):
        return ""
    return text


def clean_year(text):
    years = [int(y) for y in re.findall(r"\b(19\d\d|20\d\d)\b", text or "")]
    return str(years[0]) if years and years[0] <= time.gmtime().tm_year + 1 else ""


def clean_duration(text):
    """'14:22:11', '14:22', '14 ч. 22 мин' -> '14:22:11' / '14:22:00'; '' when it is not a duration."""
    text = (text or "").lower()
    match = re.search(r"\b(\d{1,3}):([0-5]\d)(?::([0-5]\d))?\b", text)
    if match:
        hours, minutes, seconds = int(match.group(1)), int(match.group(2)), int(match.group(3) or 0)
    else:
        h = re.search(r"(\d{1,3})\s*ч", text)
        m = re.search(r"(\d{1,2})\s*мин", text)
        if not h and not m:
            return ""
        hours, minutes, seconds = int(h.group(1)) if h else 0, int(m.group(1)) if m else 0, 0
    return f"{hours}:{minutes:02d}:{seconds:02d}" if hours or minutes else ""


def clean_genre(text):
    text = re.sub(r"\s+", " ", (text or "").split("\n")[0]).strip(" .,;-")
    return "" if not text or len(text) > 80 or re.search(r"https?://|\d{3,}", text) else text


def release_details(content):
    """(description, narrator, year, genre, duration) from a release post, each validated or ''."""
    fields = post_fields(content)
    return (
        clean_description(fields.get("description")),
        clean_narrator(fields.get("narrator")),
        clean_year(fields.get("year")),
        clean_genre(fields.get("genre")),
        clean_duration(fields.get("duration")),
    )


def parse_dump(stream, forum_ids):
    """{topic_id: (title, poster_url, description, narrator, year, genre, duration)} for topics of forum_ids, streamed."""
    wanted = set(map(str, forum_ids))
    meta = {}
    depth = 0
    root = None
    for event, elem in ET.iterparse(stream, events=("start", "end")):
        if root is None:
            root = elem
        if elem.tag != "torrent":
            continue
        # A release is <torrent id=..>; it also holds a nested <torrent hash=..> element.
        if event == "start":
            depth += 1
            continue
        depth -= 1
        if depth != 0:
            continue
        forum = elem.find("forum")
        topic_id = elem.get("id", "")
        if forum is not None and forum.get("id") in wanted and topic_id.isdigit():
            content = elem.findtext("content") or ""
            title = re.sub(r"\s+", " ", elem.findtext("title") or "").strip()
            if title:
                meta[topic_id] = (title, poster_url(content), *release_details(content))
        # Cleared releases still hang off the root as empty nodes; millions of them would exhaust memory.
        root.clear()
    return meta


def find_dump_hash(get_json):
    """(info_hash, reg_time) of the current dump release, via the public per-forum API dump."""
    data = get_json(f"static/pvc/f/{DUMP_FORUM_ID}")
    fmt = data["format"]["topic_id"]
    row = (data.get("result") or {}).get(DUMP_TOPIC_ID)
    if not row:
        return None, 0
    return row[fmt.index("info_hash")], row[fmt.index("reg_time")]


# Hard cap for the ~4 GB dump: a slow swarm must not eat the job's time and leave the day without a snapshot.
DUMP_DOWNLOAD_SEC = 75 * 60


def download_dump(info_hash, work_dir, timeout=DUMP_DOWNLOAD_SEC):
    """Fetches the dump with aria2c (DHT + open announcers, no seeding) and returns the .xml.xz path.
    Raises subprocess.TimeoutExpired after [timeout]; the caller then keeps the previous metadata."""
    work_dir = pathlib.Path(work_dir)
    work_dir.mkdir(parents=True, exist_ok=True)
    magnet = f"magnet:?xt=urn:btih:{info_hash}" + "".join(f"&tr={tracker}" for tracker in TRACKERS)
    subprocess.run(
        [
            "aria2c", "--dir", str(work_dir), "--seed-time=0", "--enable-dht=true", "--bt-enable-lpd=true",
            "--bt-stop-timeout=1800", "--max-connection-per-server=8", "--summary-interval=60", "--file-allocation=falloc", "--show-console-readout=false",
            "--bt-tracker-connect-timeout=30", "--bt-tracker-timeout=30", "--console-log-level=warn", magnet,
        ],
        check=True,
        timeout=timeout,
    )  # fmt: skip
    dumps = sorted(work_dir.rglob("*.xml.xz"))
    if not dumps:
        sys.exit("dump torrent has no .xml.xz file")
    return dumps[-1]


_RELEASE_END = b"</torrent>"


def scan_dump(stream, forum_ids, chunk_size=8 << 20):
    """Same result as parse_dump, much faster: releases are cut on raw bytes and only the ~4% in wanted forums
    are handed to the XML parser. A release closes with </torrent> (its nested <torrent hash=.../> self-closes)."""
    # Only wanted forum tags are searched for (one C-level regex pass per block); each hit is widened to its release.
    wanted = re.compile(rb'<forum id="(?:' + b"|".join(re.escape(str(f).encode()) for f in forum_ids) + rb')"')
    meta = {}
    tail = b""
    while True:
        block = stream.read(chunk_size)
        data = tail + block
        end = data.rfind(_RELEASE_END)
        if block and end < 0:
            tail = data
            continue
        cut = end + len(_RELEASE_END) if end >= 0 else 0
        for hit in wanted.finditer(data, 0, cut):
            start = data.rfind(b"<torrent id=", 0, hit.start())
            stop = data.find(_RELEASE_END, hit.end())
            if start >= 0 and stop >= 0:
                release = data[start : stop + len(_RELEASE_END)]
                meta.update(parse_dump(io.BytesIO(b"<torrents>" + release + b"</torrents>"), forum_ids))
        tail = data[cut:]
        if not block:
            return meta


def read_dump(path, forum_ids):
    """Decompresses with xz in its own process (multi-threaded for multi-block files) when it is installed, so
    decompression and scanning run on two cores; falls back to Python's lzma."""
    xz = shutil.which("xz")
    if not xz:
        with lzma.open(path, "rb") as stream:
            return scan_dump(stream, forum_ids)
    with subprocess.Popen([xz, "-T0", "-dc", str(path)], stdout=subprocess.PIPE, bufsize=8 << 20) as proc:
        meta = scan_dump(proc.stdout, forum_ids)
    if proc.returncode:
        raise lzma.LZMAError(f"xz exited with {proc.returncode}")
    return meta
