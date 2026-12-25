#!/usr/bin/env python3
"""Build a compact daily snapshot of the audiobook forums from the public RuTracker API.

Output (in OUT_DIR):
  index.tsv.gz   one line per live topic, tab-separated:
                 topic_id, forum_id, seeders, leechers, reg_time, size_bytes, info_hash, title (empty if unknown)
  index.html     human-readable status page for the Pages site
  manifest.json  {"v":1,"generated":<epoch>,"count":N,"titles":bool,"fields":[...],
                  "forums":{"<id>":"<name>"},"sha256":"<of index.tsv.gz>","file":"index.tsv.gz"}

Uses only api.rutracker.cc (no login, no HTML scraping). Titles come from get_tor_topic_data,
which RuTracker sometimes disables; then the snapshot ships without titles and the app fills
them from forum pages. Poster/keeper user ids are dropped on purpose.

Usage: build_index.py OUT_DIR [--forums 1,2,3]   (default forums: read from RutrackerApi.kt)
"""

import argparse
import concurrent.futures
import gzip
import hashlib
import html
import http.client
import json
import pathlib
import random
import re
import lzma
import subprocess
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

import catalogs as catalogs_mod
import dump_meta
import rutor

from covers import CoverFinder
from render_page import render_page

API = "https://api.rutracker.cc/v1"
FORUM_IDS_SOURCE = (
    pathlib.Path(__file__).resolve().parents[2]
    / "android/app/src/main/kotlin/com/jabook/app/jabook/compose/data/remote/api/RutrackerApi.kt"
)
# tor_status values that mean the release is gone for users: 1 = closed, 7 = absorbed.
DEAD_STATUSES = {1, 7}
TITLE_BATCH = 50  # API limit for get_tor_topic_data

FIELDS = ["topic_id", "forum_id", "seeders", "leechers", "reg_time", "size", "info_hash", "title"]


# Transient failures worth another try: timeouts, resets, truncated bodies, throttling and server errors.
TRANSIENT = (urllib.error.URLError, OSError, http.client.HTTPException, json.JSONDecodeError)


def retry_wait(exc, attempt):
    """Seconds before the next try: the server's Retry-After when it throttles, else backoff with jitter."""
    if isinstance(exc, urllib.error.HTTPError) and exc.code in (429, 503):
        after = (exc.headers or {}).get("Retry-After", "")
        if after.isdigit():
            return min(int(after), 300)
    return 5 * 2**attempt + random.uniform(0, 3)


def fetch(url, retries=5, parse=None):
    """GET with retries on transient errors; 404 and other client errors are raised at once."""
    for attempt in range(retries):
        try:
            # Honest client id: the API rejects urllib's default "Python-urllib/x.y" agent.
            request = urllib.request.Request(url, headers={"User-Agent": "jabook-index/1.0"})
            with urllib.request.urlopen(request, timeout=120) as resp:
                body = resp.read()
            return parse(body) if parse else body
        except TRANSIENT as exc:
            permanent = isinstance(exc, urllib.error.HTTPError) and 400 <= exc.code < 500 and exc.code != 429
            if permanent or attempt == retries - 1:
                raise
            wait = retry_wait(exc, attempt)
            print(f"  {url}: {exc!r}, retry in {wait:.0f}s", file=sys.stderr)
            time.sleep(wait)
    raise AssertionError("unreachable")


def get_json(path, retries=5):
    return fetch(f"{API}/{path}", retries, json.loads)


def default_forum_ids():
    text = FORUM_IDS_SOURCE.read_text(encoding="utf-8")
    match = re.search(r'AUDIOBOOKS_FORUM_IDS: String =\s*"([\d,]+)"', text)
    if not match:
        sys.exit(f"AUDIOBOOKS_FORUM_IDS not found in {FORUM_IDS_SOURCE}")
    return match.group(1).split(",")


def forum_rows(forum_id):
    """[[topic_id, forum_id, seeders, leechers, reg_time, size, info_hash, None]] for live topics."""
    data = get_json(f"static/pvc/f/{forum_id}")
    fmt = data["format"]["topic_id"]
    col = {name: fmt.index(name) for name in ("tor_status", "seeders", "reg_time", "tor_size_bytes", "info_hash", "leechers")}
    rows = []
    for topic_id, values in (data.get("result") or {}).items():
        if values is None or values[col["tor_status"]] in DEAD_STATUSES:
            continue
        rows.append(
            [
                int(topic_id),
                int(forum_id),
                values[col["seeders"]],
                values[col["leechers"]],
                values[col["reg_time"]],
                values[col["tor_size_bytes"]],
                values[col["info_hash"]],
                None,
            ]
        )
    return rows


def fill_titles(rows):
    """Adds titles in place; returns False (leaving titles None) if the API method is disabled."""
    by_id = {row[0]: row for row in rows}
    ids = list(by_id)
    for start in range(0, len(ids), TITLE_BATCH):
        batch = ids[start : start + TITLE_BATCH]
        data = get_json("get_tor_topic_data?by=topic_id&val=" + ",".join(map(str, batch)))
        if "error" in data:
            print(f"  titles unavailable: {data['error']}", file=sys.stderr)
            return False
        for topic_id, info in (data.get("result") or {}).items():
            if info and int(topic_id) in by_id:
                by_id[int(topic_id)][7] = info.get("topic_title")
        time.sleep(0.5)
    return True


FEED = "https://feed.rutracker.cc/atom/f/{}.atom"
_ENTRY = re.compile(r"<entry>(.*?)</entry>", re.S)
_ENTRY_TITLE = re.compile(r"<title>(.*?)</title>", re.S)
_ENTRY_TOPIC = re.compile(r"viewtopic\.php\?t=(\d+)")
_SIZE_SUFFIX = re.compile(r"\s*\[[\d.,]+\s*[KMGT]?B\]$")


def parse_feed(text):
    """{topic_id: title} from a RuTracker forum Atom feed; the feed appends the size ("[553.2 MB]"), dropped here."""
    titles = {}
    for entry in _ENTRY.findall(text):
        title, topic = _ENTRY_TITLE.search(entry), _ENTRY_TOPIC.search(entry)
        if title and topic:
            titles[topic.group(1)] = _SIZE_SUFFIX.sub("", html.unescape(title.group(1)).strip())
    return titles


def feed_titles(forum_ids):
    """Titles of each forum's 50 newest releases from the public Atom feeds. get_tor_topic_data returns no titles now
    and the XML dump is weeks apart, so without this every release newer than the dump shipped untitled: guests could
    not find it and the app could not add it."""
    titles = {}
    for forum_id in forum_ids:
        try:
            titles.update(parse_feed(fetch(FEED.format(forum_id), retries=2).decode("utf-8", "replace")))
        except (urllib.error.URLError, OSError, http.client.HTTPException) as exc:
            print(f"  feed {forum_id}: {exc!r}", file=sys.stderr)
            if isinstance(exc, urllib.error.HTTPError) and exc.code in (429, 503):
                break  # throttled: the remaining feeds wait for the next run, titles carry over meanwhile
        time.sleep(1)
    return titles


def forum_names(forum_ids):
    tree = get_json("static/cat_forum_tree")["result"]["f"]
    # Same as the app's withoutSectionTag(): "[Аудио] Ислам" -> "Ислам".
    return {fid: re.sub(r"^\[[^\]]*\]\s*", "", tree.get(fid, f"Forum {fid}")) for fid in forum_ids}


PAGES = "https://atlet99.github.io/quiet-moss-ledger/"
_UNSAFE = re.compile(r"[\t\r\n]+")


def tsv(rows):
    """One record per line, tab-separated, gzip with a fixed mtime: unchanged data keeps its sha256."""
    lines = "".join("\t".join("" if v is None else _UNSAFE.sub(" ", str(v)) for v in row) + "\n" for row in rows)
    return gzip.compress(lines.encode(), mtime=0)


def fetch_bytes(url):
    return fetch(url)


def previous_unreachable(exc):
    """True when the last snapshot exists but could not be read: publishing then would drop its cached covers and
    details, so the run stops instead (yesterday's snapshot stays). A 404 means a first run: start from scratch."""
    return not (isinstance(exc, urllib.error.HTTPError) and exc.code == 404)


def previous_shards(pages, kind, width):
    """{topic_id: columns[1:]} from the last published snapshot's `kind` shards, or {} when there are none."""
    try:
        manifest = json.loads(fetch_bytes(pages + "manifest2.json"))
        rows = {}
        for shard in manifest["shards"]:
            if kind not in shard:
                continue
            for line in gzip.decompress(fetch_bytes(pages + shard[kind]["file"])).decode().splitlines():
                cols = line.split("\t")
                if len(cols) == width:
                    rows[cols[0]] = cols[1:]
        return manifest, rows
    except (urllib.error.URLError, KeyError, ValueError, OSError, http.client.HTTPException) as exc:
        if previous_unreachable(exc):
            sys.exit(f"previous snapshot unreachable ({exc!r}), refusing to publish without its {kind}")
        print(f"  no previous {kind}: {exc!r}", file=sys.stderr)
        return {}, {}


# Fields parsed from the dump; bump DUMP_META_VERSION when parsing changes so the dump is re-read.
DUMP_META_FIELDS = ["topic_id", "title", "poster_url", "description", "narrator", "year", "genre", "duration"]
DUMP_META_VERSION = 2
DETAILS_FIELDS = ["topic_id", "description", "narrator", "duration", "year", "genre", "catalog_url", "cover_url", "checked"]


def previous_meta(pages):
    """(dump_hash, {topic_id: (title, poster, description, narrator, year, genre, duration)}) parsed from the last
    dump, kept in the snapshot as dm.tsv.gz; (None, {}) when absent or parsed by an older version."""
    try:
        manifest = json.loads(fetch_bytes(pages + "manifest2.json"))
        dump = manifest.get("dump") or {}
        if dump.get("meta_version") != DUMP_META_VERSION:
            # Older parser: keep its titles and posters as a fallback, but report no hash so the dump is re-read.
            _, rows = previous_shards(pages, "meta", 4)
            return None, {tid: (cols[0], cols[1] or None, "", "", "", "", "") for tid, cols in rows.items()}
        meta = {}
        for line in gzip.decompress(fetch_bytes(pages + "dm.tsv.gz")).decode().splitlines():
            cols = line.split("\t")
            if len(cols) == len(DUMP_META_FIELDS):
                meta[cols[0]] = (cols[1], cols[2] or None, *cols[3:])
        return dump.get("hash"), meta
    except (urllib.error.URLError, KeyError, ValueError, OSError, http.client.HTTPException) as exc:
        if previous_unreachable(exc):
            sys.exit(f"previous snapshot unreachable ({exc!r}), refusing to re-download the dump blindly")
        print(f"  no previous dump metadata: {exc!r}", file=sys.stderr)
        return None, {}


COVER_RETRY_SEC = 30 * 86400


def enrich(rows, meta, args, finder, catalogs_future):
    """(details, covers) for the snapshot, with one pipeline per release instead of two sequential passes.

    details: {topic_id: (description, narrator, duration, year, genre, catalog_url, cover_url, checked)} — RuTracker's
    validated fields completed from open catalogs for releases that lack a description.
    covers: {topic_id: (url, source, checked)} — the first live cover in priority order.
    Each worker takes one release (most seeded first): catalog lookup, then the cover search with the catalog's cover
    as a candidate. All hosts are queried at once, each politely (one request per second per host, CoverFinder), so the
    run takes as long as its busiest host instead of the sum of both passes. Results are cached in the published
    snapshot: hits are never looked up again, misses are retried after COVER_RETRY_SEC.
    """
    _, cached_details = previous_shards(args.pages, "details", len(DETAILS_FIELDS))
    _, cached_covers = previous_shards(args.pages, "covers", 4)
    details_prev = dict(cached_details)
    covers = {tid: (cols[0], cols[1], int(cols[2] or 0)) for tid, cols in cached_covers.items()}
    now = int(time.time())

    def own(tid):
        _title, _poster, description, narrator, year, genre, duration = meta.get(tid) or ("", None, "", "", "", "", "")
        return {"description": description, "narrator": narrator, "duration": duration, "year": year, "genre": genre}

    def details_due(tid):
        cols = details_prev.get(tid)
        return not own(tid)["description"] and (cols is None or (not cols[5] and now - int(cols[7] or 0) > COVER_RETRY_SEC))

    def cover_due(tid):
        return tid not in covers or (not covers[tid][0] and now - covers[tid][2] > COVER_RETRY_SEC)

    ranked = [row for row in sorted(rows, key=lambda r: -int(r[2] or 0)) if row[7]]
    want_details = set([str(row[0]) for row in ranked if details_due(str(row[0]))][: args.details_budget])
    want_cover = set([str(row[0]) for row in ranked if cover_due(str(row[0]))][: args.cover_budget])
    todo = [row for row in ranked if str(row[0]) in want_details or str(row[0]) in want_cover]

    catalogs = catalogs_future.result() if want_details else []
    print(
        f"enrich: {len(want_details)} catalog + {len(want_cover)} cover lookups over {len(todo)} releases, "
        f"sources {[(c.name, len({u for e in c.by_word.values() for u, _ in e})) if hasattr(c, 'by_word') else c.name for c in catalogs]}",
        file=sys.stderr,
    )
    deadline = time.monotonic() + args.enrich_minutes * 60

    def work(row):
        if time.monotonic() > deadline:
            return None
        tid = str(row[0])
        record = None
        if tid in want_details:
            record = catalogs_mod.lookup_all(catalogs, row[7], finder._text) or {}
        cover = None
        if tid in want_cover:
            catalog_cover = (record or {}).get("cover") or (details_prev.get(tid) or ("",) * 8)[6]
            extra = [("catalog", catalog_cover)] if catalog_cover else []
            url, source = finder.find(row[7], (meta.get(tid) or (None, None))[1], extra)
            cover = (url or "", source or "", now)
        return tid, record, cover

    found_details, found_covers = {}, {}
    with concurrent.futures.ThreadPoolExecutor(args.workers) as pool:
        for result in pool.map(work, todo):
            if result:
                tid, record, cover = result
                if record is not None:
                    found_details[tid] = record
                if cover is not None:
                    found_covers[tid] = cover
    covers.update(found_covers)
    print(
        f"enrich: catalogs {sum(1 for r in found_details.values() if r)}/{len(found_details)}, "
        f"covers {sum(1 for u, _s, _c in found_covers.values() if u)}/{len(found_covers)} found this run, "
        f"{sum(1 for u, _s, _c in covers.values() if u)} covers total",
        file=sys.stderr,
    )

    details = {}
    for row in rows:
        tid = str(row[0])
        prev = details_prev.get(tid)
        if tid in found_details:
            record = found_details[tid]
            url, cover, checked = record.get("url", ""), record.get("cover", ""), now
        elif prev:
            record = dict(zip(DETAILS_FIELDS[1:6], prev[:5]))
            url, cover, checked = prev[5], prev[6], int(prev[7] or 0)
        else:
            record, url, cover, checked = {}, "", "", 0
        merged = catalogs_mod.merge(own(tid), record)
        if any(merged.values()) or checked:
            details[tid] = (merged["description"], merged["narrator"], merged["duration"], merged["year"], merged["genre"], url, cover, checked)
    return details, covers


def load_meta(forum_ids, args):
    """Dump metadata: reused while the dump is unchanged, re-read from a fresh download otherwise."""
    dump_hash, dump_time = dump_meta.find_dump_hash(get_json)
    prev_hash, prev = previous_meta(args.pages)
    if dump_hash and dump_hash == prev_hash and prev:
        print(f"dump {dump_hash} unchanged, reusing {len(prev)} records", file=sys.stderr)
        return {"hash": dump_hash, "reg_time": dump_time}, prev
    if dump_hash and not args.no_dump:
        try:
            meta = dump_meta.read_dump(dump_meta.download_dump(dump_hash, args.dump_dir), forum_ids)
            print(f"dump {dump_hash}: {len(meta)} records", file=sys.stderr)
            return {"hash": dump_hash, "reg_time": dump_time}, meta
        except (OSError, subprocess.SubprocessError, ET.ParseError, lzma.LZMAError, SystemExit) as exc:
            print(f"  dump unavailable ({exc!r}), keeping previous metadata", file=sys.stderr)
    return {"hash": prev_hash, "reg_time": 0}, prev


def shrunk_too_much(count, previous_count):
    """An API hiccup can return a forum half-empty; the app deletes what a snapshot lacks, so a big drop is refused."""
    return previous_count > 0 and count < previous_count * MIN_KEEP_RATIO


MIN_KEEP_RATIO = 0.8


def previous_count(pages):
    try:
        return int(json.loads(fetch_bytes(pages + "manifest2.json")).get("count") or 0)
    except (urllib.error.URLError, ValueError, OSError, http.client.HTTPException) as exc:
        print(f"  previous count unknown: {exc!r}", file=sys.stderr)
        return 0


def crawl_rutor(pages):
    """(rows, cursor, page_count) of rutor audiobooks, continuing from the last published state; never raises.
    A 404 means a first run (full crawl); any other error reading the old state skips rutor this run."""
    previous, cursor = {}, 0
    try:
        previous = rutor.load_state(fetch_bytes(pages + "rutor.tsv.gz"))
        cursor = int((json.loads(fetch_bytes(pages + "manifest2.json")).get("rutor") or {}).get("cursor") or 0)
    except Exception as exc:  # noqa: BLE001 - rutor must never break the RuTracker snapshot
        if previous_unreachable(exc):
            print(f"  rutor state unreachable ({exc!r}), skipping rutor", file=sys.stderr)
            return None
    return rutor.crawl(lambda url: fetch(url, retries=3).decode("utf-8", "replace"), previous, cursor, int(time.time()))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out_dir", type=pathlib.Path)
    parser.add_argument("--forums", help="comma-separated forum ids")
    parser.add_argument("--pages", default=PAGES, help="published snapshot to reuse dump metadata from")
    parser.add_argument("--dump-dir", default="/tmp/rutracker-dump", help="where the XML dump torrent is fetched")
    parser.add_argument("--no-dump", action="store_true", help="never download the dump (local runs)")
    parser.add_argument("--cover-budget", type=int, default=3000, help="max new cover lookups per run")
    parser.add_argument("--workers", type=int, default=16, help="releases enriched at once (each host stays at 1 req/s)")
    parser.add_argument("--details-budget", type=int, default=3000, help="max catalog lookups per run (releases without a description)")
    parser.add_argument("--enrich-minutes", type=int, default=60, help="time cap for catalog and cover lookups together")
    args = parser.parse_args()

    forum_ids = args.forums.split(",") if args.forums else default_forum_ids()
    # Catalog sitemaps (~1 min of polite requests) load in the background while the API and the dump are read.
    finder = CoverFinder()
    background = concurrent.futures.ThreadPoolExecutor(1)
    catalogs_future = background.submit(catalogs_mod.load_catalogs, finder._text, finder._json)
    # Rutor (another host, its own 3 s delay) is crawled alongside everything else.
    rutor_pool = concurrent.futures.ThreadPoolExecutor(1)
    rutor_future = rutor_pool.submit(crawl_rutor, args.pages)
    rows = []
    for forum_id in forum_ids:
        forum = forum_rows(forum_id)
        print(f"forum {forum_id}: {len(forum)} topics", file=sys.stderr)
        rows.extend(forum)
        time.sleep(1)
    # Safety net: an API outage must not publish an empty index (the app would delete everything).
    if not rows:
        sys.exit("no topics fetched, refusing to publish")
    before = previous_count(args.pages)
    if shrunk_too_much(len(rows), before):
        sys.exit(f"{len(rows)} topics vs {before} in the last snapshot, refusing to publish a partial index")
    fill_titles(rows)
    dump, meta = load_meta(forum_ids, args)
    for row in rows:
        if not row[7] and str(row[0]) in meta:
            row[7] = meta[str(row[0])][0]
    # Releases newer than the dump: the forum feeds name the newest ones, and a title found once is carried over from
    # the last snapshot, so it stays after the release leaves the feed (until the next dump names it).
    feed = feed_titles(forum_ids)
    _, last_stats = previous_shards(args.pages, "stats", len(FIELDS))
    for row in rows:
        tid = str(row[0])
        if not row[7]:
            row[7] = feed.get(tid) or (last_stats.get(tid) or [""] * 7)[6] or None
    print(f"titles: {len(feed)} from feeds, {sum(1 for r in rows if not r[7])} still untitled", file=sys.stderr)
    has_titles = any(row[7] for row in rows)
    details, covers = enrich(rows, meta, args, finder, catalogs_future)
    background.shutdown(wait=False)

    rows.sort(key=lambda row: row[0])
    generated = int(time.time())
    names = forum_names(forum_ids)
    out = args.out_dir
    (out / "s").mkdir(parents=True, exist_ok=True)
    (out / "m").mkdir(parents=True, exist_ok=True)
    (out / "c").mkdir(parents=True, exist_ok=True)
    (out / "d").mkdir(parents=True, exist_ok=True)
    # Parsed dump fields, reused by the next run while the dump is unchanged (the app does not read this file).
    (out / "dm.tsv.gz").write_bytes(tsv(sorted((tid, *values) for tid, values in meta.items())))
    dump = {**dump, "meta_version": DUMP_META_VERSION}

    # v1: one file, kept for installed app versions (now with titles from the dump).
    payload = tsv(rows)
    (out / "index.tsv.gz").write_bytes(payload)
    manifest = {
        "v": 1,
        "generated": generated,
        "count": len(rows),
        "titles": has_titles,
        "fields": FIELDS,
        "forums": names,
        "sha256": hashlib.sha256(payload).hexdigest(),
        "file": "index.tsv.gz",
    }
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False), encoding="utf-8")

    # v2: per-forum shards; stats change daily, metadata only with a new dump, so clients fetch just what changed.
    shards = []
    for forum_id in forum_ids:
        forum_rows_ = [row for row in rows if str(row[1]) == str(forum_id)]
        tids = [str(row[0]) for row in forum_rows_]
        # The app reads 4 columns; the description is the merged one (RuTracker annotation, else a catalog's).
        forum_meta = sorted(
            (tid, meta[tid][0], meta[tid][1], details[tid][0] if tid in details else meta[tid][2]) for tid in tids if tid in meta
        )
        forum_details = sorted((tid, *details[tid]) for tid in tids if tid in details)
        forum_covers = sorted((tid, *covers[tid]) for tid in (str(row[0]) for row in forum_rows_) if tid in covers)
        entry = {"forum": str(forum_id)}
        files = (
            ("stats", "s", tsv(forum_rows_), len(forum_rows_)),
            ("meta", "m", tsv(forum_meta), len(forum_meta)),
            ("covers", "c", tsv(forum_covers), sum(1 for c in forum_covers if c[1])),
            ("details", "d", tsv(forum_details), sum(1 for d in forum_details if any(d[1:6]))),
        )
        for kind, folder, data, count in files:
            path = f"{folder}/{forum_id}.tsv.gz"
            (out / path).write_bytes(data)
            entry[kind] = {"file": path, "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "count": count}
        shards.append(entry)

    rutor_result = rutor_future.result()
    rutor_pool.shutdown()
    rutor_state = None
    if rutor_result and rutor_result[0]:
        rutor_rows, rutor_cursor, rutor_pages = rutor_result
        names = {**names, rutor.FORUM: rutor.FORUM_NAME}
        # Builder-only state (last time each row was seen); the app reads the s/ shard, rutor has no meta of its own.
        (out / "rutor.tsv.gz").write_bytes(tsv(rutor.state_rows(rutor_rows)))
        entry = {"forum": rutor.FORUM}
        for kind, folder, data, count in (
            ("stats", "s", tsv(rutor.snapshot_rows(rutor_rows)), len(rutor_rows)),
            ("meta", "m", tsv([]), 0),
        ):
            path = f"{folder}/{rutor.FORUM}.tsv.gz"
            (out / path).write_bytes(data)
            entry[kind] = {"file": path, "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "count": count}
        shards.append(entry)
        rutor_state = {"cursor": rutor_cursor, "pages": rutor_pages, "count": len(rutor_rows)}
    manifest2 = {
        "v": 2,
        "generated": generated,
        "count": len(rows),
        "forums": names,
        "dump": dump,
        "stats_fields": FIELDS,
        "meta_fields": ["topic_id", "title", "poster_url", "description"],
        # Verified live image per topic in priority order rutracker > fantlab > itunes > openlibrary; empty url = none yet.
        "covers_fields": ["topic_id", "cover_url", "source", "checked"],
        # Validated RuTracker post fields completed from open catalogs (baza-knig.info, audiokniga.pro); '' = unknown.
        "details_fields": DETAILS_FIELDS,
        "shards": shards,
        # rutor.info audiobooks: shard "r11", topic ids "r<rutor id>"; "count" above stays RuTracker's only.
        "rutor": rutor_state,
    }
    (out / "manifest2.json").write_text(json.dumps(manifest2, indent=1, ensure_ascii=False), encoding="utf-8")
    # The Pages repo is replaced by each snapshot, so the landing page is rebuilt with it.
    (out / "index.html").write_text(render_page(manifest, rows, len(payload), covers), encoding="utf-8")
    print(f"{len(rows)} topics, {len(payload) / 1e6:.1f} MB gz, titles={has_titles}, meta={len(meta)}", file=sys.stderr)


if __name__ == "__main__":
    main()
