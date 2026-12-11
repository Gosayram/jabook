"""Cover links for the index: the first candidate that is a live image, in priority order.

Order: RuTracker poster (from the XML dump) -> knigavuhe.org (search allowed by its robots.txt; matched by
narrator, so it is the cover of that very reading) -> iTunes audiobooks -> Deezer (audiobooks published as
albums by Russian labels) -> FantLab -> Open Library: audiobook artwork first, print editions after.
Only documented public endpoints are used, one polite request at a time per host, with an honest
User-Agent. A candidate is kept only if the title (and the author, when known) match, and the URL
answers 200 with an image content type, so the app gets a link that actually loads.
"""

import html
import json
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

UA = "jabook-index/1.0 (+https://github.com/Gosayram/jabook; audiobook cover lookup)"
_SPACE = re.compile(r"\s+")
_BRACKETS = re.compile(r"[\[(][^\])]*[\])]")
_WORD = re.compile(r"[0-9a-zа-я]+")


def normalize(text):
    return " ".join(_WORD.findall((text or "").lower().replace("ё", "е")))


def split_title(raw):
    """'Булгаков Михаил - Мастер и Маргарита [Литвинов, 2005, MP3]' -> ('Булгаков Михаил', 'Мастер и Маргарита')."""
    text = _SPACE.sub(" ", _BRACKETS.sub(" ", raw or "")).strip()
    author, sep, title = text.partition(" - ")
    if not sep:
        return "", text.strip(" .")
    # "Серия. Книга" or "Книга / Book": the first part is the work title.
    title = re.split(r"\s+/\s+", title)[0]
    return author.strip(" ,."), title.strip(" .")


def narrator_of(raw):
    """'... [Кузнецов Сергей, 2015, 128 kbps, MP3]' -> 'Кузнецов Сергей' (empty when the bracket starts with data)."""
    match = re.search(r"\[([^\],]+)", raw or "")
    first = match.group(1).strip() if match else ""
    return "" if re.search(r"\d", first) else first


_KV_ITEM = re.compile(r'<div class="bookitem">(.*?)(?=<div class="bookitem">|<div class="pagination|$)', re.DOTALL)
_KV_COVER = re.compile(r'<img class="bookitem_cover_img" src="([^"]+)" alt="([^"]*)"')
_KV_AUTHOR = re.compile(r'class="bookitem_author".*?<a href="/author/[^"]*">(.*?)</a>', re.DOTALL)
_KV_READER = re.compile(r'href="/reader/[^"]*">(.*?)</a>', re.DOTALL)
_TAGS = re.compile(r"<[^>]+>")


def knigavuhe_items(page):
    """[(cover, title, author, reader)] from a knigavuhe.org search page."""
    items = []
    for block in _KV_ITEM.findall(page or ""):
        cover = _KV_COVER.search(block)
        if not cover:
            continue
        author = _KV_AUTHOR.search(block)
        reader = _KV_READER.search(block)
        text = lambda m: html.unescape(_TAGS.sub("", m.group(1))).strip() if m else ""  # noqa: E731
        items.append((html.unescape(cover.group(1)), html.unescape(cover.group(2)), text(author), text(reader)))
    return items


def titles_match(wanted, found):
    """Most of the wanted title's words must appear in the found one (handles subtitles and series suffixes)."""
    want, got = set(normalize(wanted).split()), set(normalize(found).split())
    return bool(want) and len(want & got) / len(want) >= 0.75


def author_matches(author, found_authors):
    """No author known -> trust the title; otherwise some surname-like word (4+ letters) must appear."""
    words = [w for w in normalize(author).split() if len(w) >= 4]
    found = normalize(found_authors)
    return not words or any(w in found for w in words)


class CoverFinder:
    def __init__(self, min_interval=1.0, timeout=20):
        self.min_interval = min_interval
        self.timeout = timeout
        self._next = {}
        self._lock = threading.Lock()

    def _request(self, url, method="GET"):
        # Thread-safe politeness: each host gets at most one request per min_interval across all workers.
        host = urllib.parse.urlsplit(url).hostname
        with self._lock:
            now = time.monotonic()
            slot = max(now, self._next.get(host, 0))
            self._next[host] = slot + self.min_interval
        if slot > now:
            time.sleep(slot - now)
        request = urllib.request.Request(url, method=method, headers={"User-Agent": UA})
        return urllib.request.urlopen(request, timeout=self.timeout)

    def _json(self, url):
        try:
            with self._request(url) as resp:
                return json.load(resp)
        except (urllib.error.URLError, TimeoutError, ValueError, OSError):
            return None

    def is_image(self, url):
        """True when the URL answers 200 with image/* (GET with a tiny read: many hosts reject HEAD)."""
        if not url or not url.startswith(("https://", "http://")):
            return False
        try:
            with self._request(url) as resp:
                ok = resp.status == 200 and resp.headers.get_content_type().startswith("image/")
                resp.read(512)
                return ok
        except (urllib.error.URLError, TimeoutError, ValueError, OSError):
            return False

    def fantlab(self, author, title):
        data = self._json("https://api.fantlab.ru/search-works?q=" + urllib.parse.quote(f"{title} {author}".strip()))
        for work in (data or {}).get("matches", [])[:5]:
            pic = work.get("pic_edition_id") or work.get("pic_edition_id_auto")
            names = f"{work.get('rusname', '')} {work.get('name', '')} {work.get('altname', '')}"
            if pic and titles_match(title, names) and author_matches(author, work.get("all_autor_rusname", "")):
                return f"https://fantlab.ru/images/editions/big/{pic}"
        return None

    def _text(self, url):
        try:
            with self._request(url) as resp:
                return resp.read().decode("utf-8", "replace")
        except (urllib.error.URLError, TimeoutError, ValueError, OSError):
            return ""

    def knigavuhe(self, author, title, narrator=""):
        page = self._text("https://knigavuhe.org/search/?q=" + urllib.parse.quote(f"{title} {author}".strip()))
        matches = [item for item in knigavuhe_items(page) if titles_match(title, item[1]) and author_matches(author, item[2])]
        # Same narrator = the cover of this exact reading; otherwise the first edition of the book.
        same_reading = [item for item in matches if narrator and author_matches(narrator, item[3]) and normalize(item[3])]
        best = (same_reading or matches or [None])[0]
        return best[0] if best else None

    def itunes(self, author, title):
        query = urllib.parse.urlencode({"term": f"{title} {author}".strip(), "media": "audiobook", "limit": 5, "country": "US"})
        data = self._json("https://itunes.apple.com/search?" + query)
        for item in (data or {}).get("results", []):
            art = item.get("artworkUrl100")
            if art and titles_match(title, item.get("collectionName", "")) and author_matches(author, item.get("artistName", "")):
                return re.sub(r"/\d+x\d+bb\.", "/600x600bb.", art)
        return None

    def deezer(self, author, title):
        # Audiobooks are albums here; the artist is often the narrator or label, the author sits in the album title.
        data = self._json("https://api.deezer.com/search/album?" + urllib.parse.urlencode({"q": f"{title} {author}".strip(), "limit": 5}))
        for album in (data or {}).get("data", []):
            name = album.get("title", "")
            cover = album.get("cover_xl")
            people = f"{album.get('artist', {}).get('name', '')} {name}"
            if cover and titles_match(title, name) and author_matches(author, people):
                return cover
        return None

    def openlibrary(self, author, title):
        params = {"title": title, "limit": 5, "fields": "title,author_name,cover_i"}
        if author:
            params["author"] = author
        data = self._json("https://openlibrary.org/search.json?" + urllib.parse.urlencode(params))
        for doc in (data or {}).get("docs", []):
            if doc.get("cover_i") and titles_match(title, doc.get("title", "")) and author_matches(author, " ".join(doc.get("author_name", []))):
                return f"https://covers.openlibrary.org/b/id/{doc['cover_i']}-L.jpg"
        return None

    def find(self, raw_title, poster=None):
        """(url, source) of the first live cover, or (None, None)."""
        if self.is_image(poster):
            return poster, "rutracker"
        author, title = split_title(raw_title)
        if not title:
            return None, None
        narrator = narrator_of(raw_title)
        sources = (
            ("knigavuhe", lambda a, t: self.knigavuhe(a, t, narrator)),
            ("itunes", self.itunes),
            ("deezer", self.deezer),
            ("fantlab", self.fantlab),
            ("openlibrary", self.openlibrary),
        )
        for source, lookup in sources:
            url = lookup(author, title)
            if url and self.is_image(url):
                return url, source
        return None, None
