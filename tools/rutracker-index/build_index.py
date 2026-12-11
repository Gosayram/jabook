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
import sys
import time
import urllib.error
import urllib.request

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


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out_dir", type=pathlib.Path)
    parser.add_argument("--forums", help="comma-separated forum ids")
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
    has_titles = fill_titles(rows)

    rows.sort(key=lambda row: row[0])
    generated = int(time.time())
    # One topic per line, tab-separated: the phone streams it without building a JSON tree.
    lines = "".join(
        "\t".join("" if value is None else re.sub(r"[\t\r\n]+", " ", str(value)) for value in row) + "\n"
        for row in rows
    )
    args.out_dir.mkdir(parents=True, exist_ok=True)
    payload = gzip.compress(lines.encode(), mtime=0)
    (args.out_dir / "index.tsv.gz").write_bytes(payload)
    manifest = {
        "v": 1,
        "generated": generated,
        "count": len(rows),
        "titles": has_titles,
        "fields": FIELDS,
        "forums": forum_names(forum_ids),
        "sha256": hashlib.sha256(payload).hexdigest(),
        "file": "index.tsv.gz",
    }
    (args.out_dir / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False), encoding="utf-8")
    # The Pages repo is replaced by each snapshot, so the landing page is rebuilt with it.
    (args.out_dir / "index.html").write_text(render_page(manifest, rows, len(payload)), encoding="utf-8")
    print(f"{len(rows)} topics, {len(payload) / 1e6:.1f} MB gz, titles={has_titles}", file=sys.stderr)


if __name__ == "__main__":
    main()
