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
import gzip
import hashlib
import json
import pathlib
import re
import lzma
import subprocess
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

import dump_meta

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


def get_json(path, retries=4):
    for attempt in range(retries):
        try:
            # Honest client id: the API rejects urllib's default "Python-urllib/x.y" agent.
            request = urllib.request.Request(f"{API}/{path}", headers={"User-Agent": "jabook-index/1.0"})
            with urllib.request.urlopen(request, timeout=120) as resp:
                return json.load(resp)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
            if attempt == retries - 1:
                raise
            wait = 5 * 2**attempt
            print(f"  {path}: {exc!r}, retry in {wait}s", file=sys.stderr)
            time.sleep(wait)
    raise AssertionError("unreachable")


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
    request = urllib.request.Request(url, headers={"User-Agent": "jabook-index/1.0"})
    with urllib.request.urlopen(request, timeout=120) as resp:
        return resp.read()


def previous_meta(pages):
    """(dump_hash, {topic_id: (title, poster, description)}) from the last published snapshot, or (None, {})."""
    try:
        manifest = json.loads(fetch_bytes(pages + "manifest2.json"))
        meta = {}
        for shard in manifest["shards"]:
            for line in gzip.decompress(fetch_bytes(pages + shard["meta"]["file"])).decode().splitlines():
                cols = line.split("\t")
                if len(cols) == 4:
                    meta[cols[0]] = (cols[1], cols[2] or None, cols[3])
        return manifest.get("dump", {}).get("hash"), meta
    except (urllib.error.URLError, KeyError, ValueError, OSError) as exc:
        print(f"  no previous metadata: {exc!r}", file=sys.stderr)
        return None, {}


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
        except (OSError, subprocess.CalledProcessError, ET.ParseError, lzma.LZMAError, SystemExit) as exc:
            print(f"  dump unavailable ({exc!r}), keeping previous metadata", file=sys.stderr)
    return {"hash": prev_hash, "reg_time": 0}, prev


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out_dir", type=pathlib.Path)
    parser.add_argument("--forums", help="comma-separated forum ids")
    parser.add_argument("--pages", default=PAGES, help="published snapshot to reuse dump metadata from")
    parser.add_argument("--dump-dir", default="/tmp/rutracker-dump", help="where the XML dump torrent is fetched")
    parser.add_argument("--no-dump", action="store_true", help="never download the dump (local runs)")
    args = parser.parse_args()

    forum_ids = args.forums.split(",") if args.forums else default_forum_ids()
    rows = []
    for forum_id in forum_ids:
        forum = forum_rows(forum_id)
        print(f"forum {forum_id}: {len(forum)} topics", file=sys.stderr)
        rows.extend(forum)
        time.sleep(1)
    # Safety net: an API outage must not publish an empty index (the app would delete everything).
    if not rows:
        sys.exit("no topics fetched, refusing to publish")
    fill_titles(rows)
    dump, meta = load_meta(forum_ids, args)
    for row in rows:
        if not row[7] and str(row[0]) in meta:
            row[7] = meta[str(row[0])][0]
    has_titles = any(row[7] for row in rows)

    rows.sort(key=lambda row: row[0])
    generated = int(time.time())
    names = forum_names(forum_ids)
    out = args.out_dir
    (out / "s").mkdir(parents=True, exist_ok=True)
    (out / "m").mkdir(parents=True, exist_ok=True)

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
        forum_meta = sorted((tid, *meta[tid]) for tid in (str(row[0]) for row in forum_rows_) if tid in meta)
        entry = {"forum": str(forum_id)}
        for kind, folder, data, count in (("stats", "s", tsv(forum_rows_), len(forum_rows_)), ("meta", "m", tsv(forum_meta), len(forum_meta))):
            path = f"{folder}/{forum_id}.tsv.gz"
            (out / path).write_bytes(data)
            entry[kind] = {"file": path, "sha256": hashlib.sha256(data).hexdigest(), "size": len(data), "count": count}
        shards.append(entry)
    manifest2 = {
        "v": 2,
        "generated": generated,
        "count": len(rows),
        "forums": names,
        "dump": dump,
        "stats_fields": FIELDS,
        "meta_fields": ["topic_id", "title", "poster_url", "description"],
        "shards": shards,
    }
    (out / "manifest2.json").write_text(json.dumps(manifest2, indent=1, ensure_ascii=False), encoding="utf-8")
    # The Pages repo is replaced by each snapshot, so the landing page is rebuilt with it.
    (out / "index.html").write_text(render_page(manifest, rows, len(payload), meta), encoding="utf-8")
    print(f"{len(rows)} topics, {len(payload) / 1e6:.1f} MB gz, titles={has_titles}, meta={len(meta)}", file=sys.stderr)


if __name__ == "__main__":
    main()
