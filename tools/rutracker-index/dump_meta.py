"""Titles, poster links and short descriptions from RuTracker's official XML dump.

RuTracker publishes a full dump of its releases (topic t=5591249, a torrent with rutracker-YYYYMMDD.xml.xz).
The live API no longer returns titles, so the daily snapshot takes them from the newest dump:
  <torrent id=".." registred_at=".." size="..">
    <title>..</title> <torrent hash=".." tracker_id=".."/> <forum id="..">..</forum> <content>BBCode</content> ...
  </torrent>
The dump is fetched only when its info_hash changes (every few months); otherwise the previous metadata is reused.
"""

import html
import lzma
import pathlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

DUMP_TOPIC_ID = "5591249"
DUMP_FORUM_ID = "10"
# RuTracker's open magnet announcers (no passkey) plus DHT.
TRACKERS = [f"http://bt{n}.t-ru.org/ann?magnet" for n in ("", "2", "3", "4")]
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
    text = re.sub(r"\s+", " ", text).strip()
    if len(text) <= limit:
        return text
    cut = text[:limit]
    return (cut[: cut.rfind(" ")] if " " in cut else cut).rstrip(" ,.;:-") + "…"


def parse_dump(stream, forum_ids):
    """{topic_id: (title, poster_url, description)} for topics of forum_ids, streamed (the dump is ~30 GB of XML)."""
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
                meta[topic_id] = (title, poster_url(content), short_description(content))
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


def download_dump(info_hash, work_dir):
    """Fetches the dump with aria2c (DHT + open announcers, no seeding) and returns the .xml.xz path."""
    work_dir = pathlib.Path(work_dir)
    work_dir.mkdir(parents=True, exist_ok=True)
    magnet = f"magnet:?xt=urn:btih:{info_hash}" + "".join(f"&tr={tracker}" for tracker in TRACKERS)
    subprocess.run(
        [
            "aria2c", "--dir", str(work_dir), "--seed-time=0", "--enable-dht=true", "--bt-enable-lpd=true",
            "--bt-stop-timeout=1800", "--max-connection-per-server=8", "--summary-interval=60",
            "--console-log-level=warn", magnet,
        ],
        check=True,
    )  # fmt: skip
    dumps = sorted(work_dir.rglob("*.xml.xz"))
    if not dumps:
        sys.exit("dump torrent has no .xml.xz file")
    return dumps[-1]


def read_dump(path, forum_ids):
    with lzma.open(path, "rb") as stream:
        return parse_dump(stream, forum_ids)
