"""Audiobooks from rutor.info's «Книги» category, kept as an extra shard of the snapshot.

Rutor lists every release with its magnet, size and peers, no login needed. robots.txt asks for a 3 s crawl delay, so a
run reads the newest pages plus a rotating block of older ones (all ~550 pages are refreshed about once a day at a run
every 2 hours); the first run, with nothing published yet, reads them all (~30 min). Rows not seen for KEEP_UNSEEN_SEC
are dropped (release removed or moved). The category also holds e-books: only titles that look like audio are kept.
"""

import calendar
import gzip
import html
import re
import sys
import time

BASE = "https://rutor.info"
CATEGORY = 11
FORUM = f"r{CATEGORY}"
FORUM_NAME = "Rutor: аудиокниги"
DELAY_SEC = 3  # robots.txt Crawl-delay
NEW_PAGES = 5
ROTATE_PAGES = 50
KEEP_UNSEEN_SEC = 3 * 86400

_ROW = re.compile(r'<tr class="(?:gai|tum)">(.*?)</tr>', re.S)
_DATE = re.compile(r"<td>(\d{1,2})&nbsp;(\S+?)&nbsp;(\d{2})</td>")
_TITLE = re.compile(r'<a href="/torrent/(\d+)/[^"]*">([^<]+)</a>')
_HASH = re.compile(r"magnet:\?xt=urn:btih:([0-9a-fA-F]{40})")
_SIZE = re.compile(r'<td align="right">([\d.]+)&nbsp;(B|kB|MB|GB|TB)</td>')
_SEEDS = re.compile(r'alt="S" />&nbsp;(\d+)')
_LEECH = re.compile(r'alt="L" /><span class="red">&nbsp;(\d+)')
_PAGE = re.compile(rf'href="/browse/(\d+)/{CATEGORY}/0/0"')
_MONTHS = {m: i + 1 for i, m in enumerate("Янв Фев Мар Апр Май Июн Июл Авг Сен Окт Ноя Дек".split())}
_UNITS = {"B": 1, "kB": 1 << 10, "MB": 1 << 20, "GB": 1 << 30, "TB": 1 << 40}
# Audio formats, or words only audio releases use; e-book-only releases (FB2, EPUB, PDF) are left out.
AUDIO = re.compile(r"\b(?:MP3|M4B|M4A|AAC|OGG|OPUS|FLAC|WMA)\b|аудиокниг|аудиоспектакл|радиоспектакл|kbps", re.I)


def page_url(page):
    return f"{BASE}/browse/{page}/{CATEGORY}/0/0"


def parse_page(text):
    """([{id, hash, title, size, seeders, leechers, reg_time}], page_count) of one listing page."""
    rows = []
    for row in _ROW.findall(text):
        title, magnet, size = _TITLE.search(row), _HASH.search(row), _SIZE.search(row)
        if not (title and magnet and size):
            continue
        date = _DATE.search(row)
        reg_time = 0
        if date and date.group(2) in _MONTHS:
            reg_time = calendar.timegm((2000 + int(date.group(3)), _MONTHS[date.group(2)], int(date.group(1)), 0, 0, 0))
        seeds, leech = _SEEDS.search(row), _LEECH.search(row)
        rows.append(
            {
                "id": title.group(1),
                "hash": magnet.group(1).upper(),
                "title": html.unescape(title.group(2)).strip(),
                "size": int(float(size.group(1)) * _UNITS[size.group(2)]),
                "seeders": int(seeds.group(1)) if seeds else 0,
                "leechers": int(leech.group(1)) if leech else 0,
                "reg_time": reg_time,
            }
        )
    pages = [int(p) for p in _PAGE.findall(text)]
    return rows, (max(pages) + 1 if pages else 1)


def pages_to_read(page_count, cursor, full):
    """Newest pages first, then the rotating block from [cursor]; every page when [full]."""
    if full:
        return list(range(page_count))
    block = [(cursor + i) % page_count for i in range(min(ROTATE_PAGES, page_count))]
    return list(dict.fromkeys(list(range(min(NEW_PAGES, page_count))) + block))


def crawl(fetch_text, previous, cursor, now, sleep=time.sleep):
    """(rows, next_cursor, page_count): [previous] rows ({id: row with "seen"}) refreshed from the pages read.

    A failed page stops the crawl (rutor may be down or throttling): what was read is kept, the cursor stays, and
    nothing expires, so a bad run never shrinks the shard."""
    rows = dict(previous)
    try:
        first, page_count = parse_page(fetch_text(page_url(0)))
    except Exception as exc:  # noqa: BLE001 - any failure leaves the previous shard as is
        print(f"  rutor unavailable: {exc!r}", file=sys.stderr)
        return rows, cursor, 0
    plan = pages_to_read(page_count, cursor % page_count, full=not previous)
    complete = True
    for page in plan:
        try:
            found = first if page == 0 else parse_page(fetch_text(page_url(page)))[0]
        except Exception as exc:  # noqa: BLE001
            print(f"  rutor page {page}: {exc!r}, stopping", file=sys.stderr)
            complete = False
            break
        for row in found:
            if AUDIO.search(row["title"]):
                rows[row["id"]] = {**row, "seen": now}
        if page != 0:
            sleep(DELAY_SEC)
    if complete:
        rows = {rid: row for rid, row in rows.items() if now - row["seen"] <= KEEP_UNSEEN_SEC}
        cursor = (cursor + ROTATE_PAGES) % page_count
    print(f"rutor: {len(plan)} pages read, {len(rows)} audiobooks, complete={complete}", file=sys.stderr)
    return rows, cursor, page_count


STATE_FIELDS = ["id", "hash", "title", "size", "seeders", "leechers", "reg_time", "seen"]


def load_state(data):
    """Rows from the published rutor.tsv.gz (builder-only file, with the last time each row was seen)."""
    rows = {}
    for line in gzip.decompress(data).decode().splitlines():
        cols = line.split("\t")
        if len(cols) != len(STATE_FIELDS) or not cols[0].isdigit():
            continue
        ints = ("size", "seeders", "leechers", "reg_time", "seen")
        rows[cols[0]] = {key: int(value or 0) if key in ints else value for key, value in zip(STATE_FIELDS, cols)}
    return rows


def state_rows(rows):
    return [[row[key] for key in STATE_FIELDS] for _, row in sorted(rows.items(), key=lambda kv: int(kv[0]))]


def snapshot_rows(rows):
    """Lines in the stats format the app reads (topic_id, forum_id, seeders, leechers, reg_time, size, info_hash, title)."""
    return [
        [f"r{row['id']}", FORUM, row["seeders"], row["leechers"], row["reg_time"], row["size"], row["hash"], row["title"]]
        for _, row in sorted(rows.items(), key=lambda kv: int(kv[0]))
    ]
