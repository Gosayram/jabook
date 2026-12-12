"""Renders index.html for the snapshot's GitHub Pages site: a self-contained, responsive status page."""

import datetime
import html

PAGE = """<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>JaBook · индекс аудиокниг</title>
<style>
:root {{
  --bg: #f6f7fb; --surface: #ffffff; --text: #171a22; --muted: #5d6475; --line: #e3e6ee;
  --accent: #4f5fd6; --accent2: #9b5de5; --bar: #e9ebf5;
}}
@media (prefers-color-scheme: dark) {{
  :root {{ --bg: #0f1117; --surface: #181b24; --text: #eceef4; --muted: #9aa1b2; --line: #262a36;
          --accent: #8c9bff; --accent2: #c79bff; --bar: #232736; }}
}}
* {{ box-sizing: border-box; }}
body {{ margin: 0; font: 16px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
       background: var(--bg); color: var(--text); }}
.wrap {{ max-width: 960px; margin: 0 auto; padding: 0 20px 48px; }}
header {{ padding: 56px 0 32px; }}
.badge {{ display: inline-flex; align-items: center; gap: 8px; padding: 6px 12px; border-radius: 999px;
         background: var(--surface); border: 1px solid var(--line); color: var(--muted); font-size: 14px; }}
.dot {{ width: 8px; height: 8px; border-radius: 50%; background: #2fb36d; box-shadow: 0 0 0 4px #2fb36d33; }}
h1 {{ font-size: clamp(32px, 6vw, 52px); line-height: 1.1; margin: 20px 0 12px; letter-spacing: -0.02em;
     background: linear-gradient(120deg, var(--accent), var(--accent2)); -webkit-background-clip: text;
     background-clip: text; color: transparent; }}
.lead {{ color: var(--muted); max-width: 640px; margin: 0; font-size: 18px; }}
.stats {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: 14px; margin: 8px 0 36px; }}
.card {{ background: var(--surface); border: 1px solid var(--line); border-radius: 20px; padding: 20px; }}
.stat b {{ display: block; font-size: 30px; letter-spacing: -0.01em; }}
.stat span {{ color: var(--muted); font-size: 14px; }}
h2 {{ font-size: 22px; margin: 0 0 14px; }}
.forums {{ list-style: none; margin: 0; padding: 0; display: grid; gap: 10px; }}
.forum {{ display: grid; grid-template-columns: 1fr auto; gap: 4px 12px; align-items: center; }}
.forum .name {{ overflow-wrap: anywhere; }}
.forum .n {{ color: var(--muted); font-variant-numeric: tabular-nums; }}
.bar {{ grid-column: 1 / -1; height: 6px; border-radius: 99px; background: var(--bar); overflow: hidden; }}
.bar i {{ display: block; height: 100%; border-radius: 99px; background: linear-gradient(90deg, var(--accent), var(--accent2)); }}
section {{ margin-bottom: 28px; }}
.files a {{ display: flex; justify-content: space-between; gap: 12px; padding: 14px 0; color: var(--text);
           text-decoration: none; border-top: 1px solid var(--line); }}
.files a:first-of-type {{ border-top: 0; }}
.files a:hover {{ color: var(--accent); }}
code {{ font: 13px/1.4 ui-monospace, SFMono-Regular, Menlo, monospace; color: var(--muted); overflow-wrap: anywhere; }}
footer {{ color: var(--muted); font-size: 14px; }}
@media (max-width: 520px) {{ header {{ padding-top: 36px; }} .card {{ padding: 16px; border-radius: 16px; }}
  .stats {{ grid-template-columns: repeat(2, 1fr); gap: 10px; }}
  .stat b {{ font-size: 26px; }} }}
</style>
</head>
<body>
<div class="wrap">
<header>
  <span class="badge"><span class="dot"></span>Обновлено <time datetime="{iso}" title="{utc}">{utc}</time></span>
  <h1>Индекс аудиокниг JaBook</h1>
  <p class="lead">Ежедневный снимок раздач аудиокниг из публичного API RuTracker. Приложение скачивает один
  компактный файл вместо обхода сотен страниц форума и сразу знает, какие раздачи живы и сколько у них сидов.</p>
</header>
<div class="stats">
  <div class="card stat"><b>{count}</b><span>раздач</span></div>
  <div class="card stat"><b>{forum_total}</b><span>разделов</span></div>
  <div class="card stat"><b>{size}</b><span>общий объём</span></div>
  <div class="card stat"><b>{fresh}</b><span>новых за 7 дней</span></div>
</div>
<section class="card">
  <h2>Разделы</h2>
  <ul class="forums">{forums}</ul>
</section>
<section class="card files">
  <h2>Файлы</h2>
  <a href="manifest.json"><span>manifest.json</span><code>описание снимка</code></a>
  <a href="{file}"><span>{file}</span><code>{file_size} · sha256 {sha_short}…</code></a>
</section>
<footer>Формат v{version} · {titles_note} · Собирается GitHub Actions каждый день.</footer>
</div>
<script>
// Relative "updated" time in the reader's locale; the UTC timestamp stays as the fallback/tooltip.
const t = document.querySelector("time"), d = new Date(t.dateTime), mins = Math.round((Date.now() - d) / 60000);
const rtf = new Intl.RelativeTimeFormat("ru", {{ numeric: "auto" }});
t.textContent = mins < 60 ? rtf.format(-mins, "minute") : mins < 1440 ? rtf.format(-Math.round(mins / 60), "hour")
  : rtf.format(-Math.round(mins / 1440), "day");
</script>
</body>
</html>
"""


def human_size(n):
    for unit in ("Б", "КБ", "МБ", "ГБ", "ТБ"):
        if n < 1024 or unit == "ТБ":
            return f"{n:.1f} {unit}" if unit != "Б" else f"{n} {unit}"
        n /= 1024
    return str(n)


def group(n):
    return f"{n:,}".replace(",", " ")


def render_page(manifest, rows, payload_size, covers=None):
    """rows: [topic_id, forum_id, seeders, leechers, reg_time, size, info_hash, title]."""
    per_forum = {}
    for row in rows:
        per_forum[str(row[1])] = per_forum.get(str(row[1]), 0) + 1
    top = max(per_forum.values(), default=1)
    forums = "".join(
        f'<li class="forum"><span class="name">{html.escape(manifest["forums"].get(fid, fid))}</span>'
        f'<span class="n">{group(n)}</span><span class="bar"><i style="width:{max(2, round(100 * n / top))}%"></i></span></li>'
        for fid, n in sorted(per_forum.items(), key=lambda item: -item[1])
    )
    when = datetime.datetime.fromtimestamp(manifest["generated"], datetime.timezone.utc)
    return PAGE.format(
        iso=when.isoformat(),
        utc=when.strftime("%Y-%m-%d %H:%M UTC"),
        count=group(manifest["count"]),
        forum_total=len(per_forum),
        size=human_size(sum(int(row[5] or 0) for row in rows)),
        fresh=group(sum(1 for row in rows if int(row[4] or 0) >= manifest["generated"] - 7 * 86400)),
        forums=forums,
        file=html.escape(manifest["file"]),
        file_size=human_size(payload_size),
        sha_short=manifest["sha256"][:12],
        version=manifest["v"],
        titles_note=(
            f"с названиями {group(sum(1 for row in rows if row[7]))} · с обложками {group(sum(1 for c in (covers or {}).values() if c[0]))}"
            if manifest["titles"]
            else "названия дособирает приложение"
        ),
    )


if __name__ == "__main__":
    # Self-check: python3 render_page.py
    demo = {"v": 1, "generated": 1_700_000_000, "count": 2, "titles": False, "file": "index.tsv.gz",
            "sha256": "ab" * 32, "forums": {"1": "Фантастика <b>", "2": "Детективы"}}
    page = render_page(demo, [[1, 1, 3, 0, 1_699_999_000, 1024, "h", ""], [2, 2, 0, 0, 1, 2048, "h", ""]], 10)
    assert "Фантастика &lt;b&gt;" in page, "forum names must be escaped"
    assert "<b>1</b><span>новых за 7 дней" in page and "3.0 КБ" in page
    print("render_page ok")
