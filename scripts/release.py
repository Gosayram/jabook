#!/usr/bin/env python3
"""Prod release helper behind `make release*` and `make check-changelog`.

CHANGELOG.md is the only source of release texts: Keep a Changelog sections whose lines are written ready for the
4PDA post (Russian, "- lowercase start;"). The GitHub release body and the 4PDA post are both made from it.

  check [VERSION]    without VERSION: structure only; with it: its section is ready to publish
  prepare [VERSION]  [Unreleased] -> [VERSION] with today's date, .release-version, compare links
  notes [VERSION]    GitHub release text
  4pda [VERSION]     4PDA post
  tag [VERSION]      checks origin/main and pushes the tag, which starts prod-release.yml
"""

import datetime
import json
import re
import subprocess
import sys

REPO = "Gosayram/jabook"
URL = f"https://github.com/{REPO}"
MIN_BUILD = 5000  # 1.2.x had versionCode up to 4xxx; Android refuses a lower one
# Keep a Changelog headings (plus "Known issues") and what they are called in the 4PDA post.
HEADINGS = {
    "Added": "фичи",
    "Changed": "изменено",
    "Deprecated": "скоро уберём",
    "Removed": "удалено",
    "Fixed": "исправлено",
    "Security": "безопасность",
    "Known issues": "баги",
}
ABIS = ("arm64-v8a", "armeabi-v7a", "universal", "x86", "x86_64")
SECTION = re.compile(r"^## \[([^\]]+)\](?: - (\S+))?[ \t]*$", re.M)
LINKS = re.compile(r"^\[[^\]]+\]: http", re.M)
COMMIT_NOISE = re.compile(r"^(\[[A-Z]+\]|Bump |Merge (pull|branch)|Run fmt)")


def fail(*problems):
    for p in problems:
        print(f"❌ {p}", file=sys.stderr)
    sys.exit(1)


def git(*args):
    r = subprocess.run(["git", *args], capture_output=True, text=True)
    if r.returncode:
        fail(f"git {' '.join(args)}: {r.stderr.strip()}")
    return r.stdout.strip()


def read(path, rev=None):
    if rev:
        return git("show", f"{rev}:{path}") + "\n"
    with open(path, encoding="utf-8") as f:
        return f.read()


def key(version):
    return tuple(int(x) for x in version.split("."))


def is_version(text):
    return re.fullmatch(r"\d+\.\d+\.\d+", text) is not None


def latest_tag():
    """Newest X.Y.Z tag on origin (beta tags have a suffix and do not count)."""
    refs = re.findall(r"refs/tags/(\S+)", git("ls-remote", "--tags", "--refs", "origin"))
    return max(filter(is_version, refs), key=key, default="0.0.0")


def next_version(current, latest):
    """The version already being worked on, or the next patch when that one is released."""
    if key(current) > key(latest):
        return current
    major, minor, patch = key(latest)
    return f"{major}.{minor}.{patch + 1}"


def sections(text):
    """[(version, date, body)] in file order; the link list at the end is not part of a body."""
    links = LINKS.search(text)
    text = text[: links.start()] if links else text
    found = list(SECTION.finditer(text))
    ends = [m.start() for m in found[1:]] + [len(text)]
    return [(m[1], m[2], text[m.end() : end].strip()) for m, end in zip(found, ends)]


def section(text, version):
    return next((s for s in sections(text) if s[0] == version), None)


def groups(body):
    """[(heading, [line without "- "])]"""
    parts = re.split(r"^### (.+?)[ \t]*$", body, flags=re.M)
    return [(h, re.findall(r"^- (.*)$", b, re.M)) for h, b in zip(parts[1::2], parts[2::2])]


def problems(text, version=None):
    out = []
    all_sections = sections(text)
    names = [s[0] for s in all_sections]
    if not text.startswith("# Changelog\n"):
        out.append("CHANGELOG.md must start with '# Changelog'")
    if names[:1] != ["Unreleased"]:
        out.append("the first section must be '## [Unreleased]'")
    if len(names) != len(set(names)):
        out.append("a version has two sections")
    released = [n for n in names if is_version(n)]
    if released != sorted(released, key=key, reverse=True):
        out.append("versions must go from the newest to the oldest")
    for name, date, body in all_sections:
        if f"\n[{name}]: http" not in text:
            out.append(f"[{name}] has no compare link at the end of the file")
        if name != "Unreleased":
            try:
                datetime.date.fromisoformat(date or "")
            except ValueError:
                out.append(f"[{name}]: the date must be YYYY-MM-DD, got {date}")
        for heading, _ in groups(body):
            if heading not in HEADINGS:
                out.append(f"[{name}]: unknown heading '{heading}', allowed: {', '.join(HEADINGS)}")
    if version is None:
        return out

    if released[:1] != [version]:
        return out + [f"the newest section must be [{version}]: run make release-prepare VERSION={version}"]
    _, _, body = section(text, version)
    if section(text, "Unreleased")[2]:
        out.append(f"[Unreleased] is not empty: move its lines to [{version}] (make release-prepare)")
    if not groups(body):
        out.append(f"[{version}] is empty")
    for heading, items in groups(body):
        if not items:
            out.append(f"[{version}] {heading}: no lines")
        for item in items:
            if COMMIT_NOISE.match(item):
                out.append(f"[{version}] {heading}: a commit title, not a line for users: {item}")
            elif not re.search("[а-яё]", item, re.I) or not item.endswith(";"):
                out.append(f"[{version}] {heading}: lines are in Russian and end with ';': {item}")
    # Anything the 4PDA post would silently lose.
    for line in body.splitlines():
        if line.strip() and not line.startswith(("- ", "### ")):
            out.append(f"[{version}]: only '### Heading' and one-line '- item;' are allowed: {line}")
    return out


def prepared(text, version, today, previous):
    """CHANGELOG text with [Unreleased] moved into [version]; an existing unreleased [version] is completed."""
    unreleased = section(text, "Unreleased")
    if unreleased is None:
        fail("CHANGELOG.md has no [Unreleased] section")
    merged = {}
    old = section(text, version)
    for heading, items in groups(old[2] if old else "") + groups(unreleased[2]):
        merged.setdefault(heading, []).extend(items)
    if not merged:
        fail("[Unreleased] is empty: write what changed for users there first")
    ordered = sorted(merged, key=lambda h: h == "Known issues")  # stable: only Known issues moves, to the end
    body = "\n\n".join(f"### {h}\n\n" + "\n".join(f"- {i}" for i in merged[h]) for h in ordered)

    matches = list(SECTION.finditer(text))
    start = matches[0].start()
    skip = 2 if old else 1
    if old and matches[1][1] != version:
        fail(f"[{version}] is not the newest section")
    links = LINKS.search(text)
    end = matches[skip].start() if len(matches) > skip else (links.start() if links else len(text))
    text = f"{text[:start]}## [Unreleased]\n\n## [{version}] - {today}\n\n{body}\n\n{text[end:]}"

    text = re.sub(r"^\[Unreleased\]: .*\n", f"[Unreleased]: {URL}/compare/{version}...HEAD\n", text, flags=re.M)
    if f"\n[{version}]: " not in text:
        link = f"[{version}]: {URL}/compare/{previous}...{version}\n"
        text = re.sub(r"^(\[Unreleased\]: .*\n)", lambda m: m[1] + link, text, flags=re.M)
    return text


def notes(text, version):
    return section(text, version)[2] + "\n"


def post_4pda(text, version, android):
    _, date, body = section(text, version)
    day = datetime.date.fromisoformat(date).strftime("%d.%m.%Y")
    blocks = [f"{HEADINGS[h]}:\n" + "\n".join(f"- {i}" for i in items) for h, items in groups(body)]
    files = "\n".join(f"Jabook_{version}_{abi}.apk" for abi in ABIS)
    return (
        f"Тип: Release\nВерсия: {version}\nКраткое описание: от {day} (Android {android}+)\n\n"
        + "\n\n".join(blocks)
        + f"\n\n--- не в пост: файлы для прикрепления ({URL}/releases/tag/{version}) ---\n{files}\n"
    )


def pr_check(sha):
    r = subprocess.run(
        ["curl", "-sSf", f"https://api.github.com/repos/{REPO}/actions/workflows/pr-check.yml/runs?head_sha={sha}&event=push"],
        capture_output=True, text=True,
    )
    if r.returncode:
        fail(f"GitHub did not answer about PR Check: {r.stderr.strip()}")
    runs = json.loads(r.stdout)["workflow_runs"]
    return (runs[0]["conclusion"] or runs[0]["status"]) if runs else "not started"


def tag(version):
    git("fetch", "--quiet", "origin", "main")
    sha = git("rev-parse", "origin/main")
    current, _, build = read(".release-version", sha).strip().partition("+")
    version = version or current
    text = read("CHANGELOG.md", sha)
    latest = latest_tag()
    found = []
    if current != version:
        found.append(f".release-version on main is {current}, not {version}: run make release-prepare VERSION={version} and merge it")
    if key(version) <= key(latest):
        found.append(f"{version} is not newer than the latest tag {latest}: run make release-prepare and merge it")
    if int(build or 0) < MIN_BUILD:
        found.append(f"build {build} is below {MIN_BUILD}: users of 1.2.x could not update")
    found += problems(text, version)
    state = pr_check(sha)
    if state != "success":
        found.append(f"PR Check on main ({sha[:8]}) is '{state}', not success: {URL}/actions/workflows/pr-check.yml")
    if found:
        fail(*found)

    print(notes(text, version))
    print(f"{latest} -> {version} (build {build}), commit {git('log', '-1', '--format=%h %s', sha)}")
    if input(f"Push tag {version} and publish the release? [y/N] ").strip().lower() != "y":
        fail("cancelled, nothing was pushed")
    git("tag", "-a", version, "-m", f"Release {version}", sha)
    pushed = subprocess.run(["git", "push", "origin", f"refs/tags/{version}"])
    if pushed.returncode:
        git("tag", "-d", version)
        fail("the tag was not pushed, the local one is removed")
    print(f"✅ Tag {version} pushed. GitHub builds and publishes the APKs: {URL}/actions/workflows/prod-release.yml")


def main():
    command, version = sys.argv[1], (sys.argv[2:] or [""])[0]
    if version and not is_version(version):
        fail(f"version must look like 1.4.0, got '{version}'")
    if command == "tag":
        return tag(version)
    text = read("CHANGELOG.md")
    current, _, build = read(".release-version").strip().partition("+")
    if command == "prepare":
        latest = latest_tag()
        version = version or next_version(current, latest)
        if key(version) <= key(latest):
            fail(f"{version} is not newer than the latest tag {latest}")
        text = prepared(text, version, datetime.date.today().isoformat(), latest)
        with open("CHANGELOG.md", "w", encoding="utf-8") as f:
            f.write(text)
        if version != current:
            with open(".release-version", "w", encoding="utf-8") as f:
                f.write(f"{version}+{max(int(build or 0) + 1, MIN_BUILD)}\n")
        print(f"✅ [{version}] in CHANGELOG.md, .release-version {read('.release-version').strip()}")
    if command in ("check", "prepare"):
        found = problems(text, version or None)
        if found:
            fail(*found)
        print("✅ CHANGELOG.md is valid" + (f", [{version}] is ready to publish" if version else ""))
        return
    version = version or current
    found = problems(text, version)
    if found:
        fail(*found)
    if command == "notes":
        print(notes(text, version), end="")
    elif command == "4pda":
        android = re.search(r"minSdk = \d+ // Android (\d+)", read("android/app/build.gradle.kts"))
        print(post_4pda(text, version, android[1]), end="")
    else:
        fail(f"unknown command {command}")


if __name__ == "__main__":
    main()
