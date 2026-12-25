"""Cover links for the index: the first candidate that is a live image, in priority order.

Order: RuTracker poster (from the XML dump) -> knigavuhe.org -> akniga.org (both matched by narrator, so it is
the cover of that very reading) -> knigavsluh.ru -> libraudio.com (its public JSON API; robots allow all)
-> iTunes audiobooks -> Deezer (audiobooks published as albums
by Russian labels) -> FantLab -> Open Library: audiobook artwork first, print editions after. The audiobook sites
are used only where their robots.txt allows search, without any bot challenge.
Only documented public endpoints are used, one polite request at a time per host, with an honest
User-Agent. A candidate is kept only if the title (and the author, when known) match, and the URL
answers 200 with an image content type, so the app gets a link that actually loads.
"""

import html
import json
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

LIBRAUDIO_MEDIA = "https://s3-eu.libraudio.com/libraudio-media"
# A host that throttles (429/503, or a Cloudflare challenge) is left alone for at least this long, or longer when its
# Retry-After asks; requests to it fail locally meanwhile, so 16 workers never keep knocking on a host that said stop.
THROTTLE_PAUSE_SEC = 900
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


_SERIES_HEAD = re.compile(r"^(.+?)\s+0*(\d{1,3})$")


def raw_variants(raw):
    """The release title as RuTracker writes it, then its parts when it is 'Цикл N, Название'.

    'Лукьяненко Сергей - Небесное воинство 02, Девятый [Радциг, 2026, MP3]' also yields '... - Девятый [...]' and
    '... - Небесное воинство 2 [...]': sites list a book under its own name or as the numbered series volume.
    """
    author, title = split_title(raw)
    bracket = raw[raw.find("[") :] if "[" in (raw or "") else ""
    variants = [raw]
    head, sep, tail = title.partition(", ")
    series = _SERIES_HEAD.match(head)
    if sep and series:
        book = re.sub(r"^(?:книга|том)\s+\d+\.?\s*", "", tail.strip(" ."), flags=re.IGNORECASE)
        for part in (book, f"{series.group(1)} {int(series.group(2))}"):
            if part and normalize(part) != normalize(title):
                variants.append(f"{author} - {part} {bracket}".strip())
    return list(dict.fromkeys(variants))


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


_AK_ITEM = re.compile(r'<div class="content__main__articles--item(.*?)(?=<div class="content__main__articles--item|$)', re.DOTALL)
_AK_COVER = re.compile(r'<img src="([^"]+)" class=" topic js-topic" alt="([^"]*)"')
_AK_PERSON = re.compile(r'href="https://akniga\.org/(author|performer)/[^"]*"[^>]*>([^<]+)<')
_KS_ITEM = re.compile(r'<div data-object-type="Audiobook"(.*?)(?=<div data-object-type=|$)', re.DOTALL)
_KS_COVER = re.compile(r"background-image: url\('([^']+)'\)")
_KS_TITLE = re.compile(r'class="audiobook_title">\s*<a [^>]*>([^<]+)</a>')
_KS_AUTHORS = re.compile(r'class="audiobook_authors">(.*?)</div>', re.DOTALL)


def akniga_items(page):
    """[(cover, title, author, reader)] from an akniga.org search page; alt is 'Автор – Название'."""
    items = []
    for block in _AK_ITEM.findall(page or ""):
        cover = _AK_COVER.search(block)
        if not cover:
            continue
        people = {}
        for role, name in _AK_PERSON.findall(block):
            people.setdefault(role, html.unescape(name).strip())
        alt = html.unescape(cover.group(2))
        title = alt.split(" – ", 1)[-1].strip()
        items.append((html.unescape(cover.group(1)), title, people.get("author", alt.split(" – ", 1)[0]), people.get("performer", "")))
    return items


def knigavsluh_items(page):
    """[(cover, title, author, reader)] from knigavsluh.ru quick search (no reader on the card)."""
    items = []
    for block in _KS_ITEM.findall(page or ""):
        cover, title = _KS_COVER.search(block), _KS_TITLE.search(block)
        if not cover or not title:
            continue
        authors = _KS_AUTHORS.search(block)
        author = html.unescape(_TAGS.sub(" ", authors.group(1))).strip() if authors else ""
        items.append((html.unescape(cover.group(1)), html.unescape(title.group(1)).strip(), author, ""))
    return items


def pick_edition(items, author, title, narrator=""):
    """Cover of the matching book; the same narrator's reading wins over other editions."""
    matches = [item for item in items if titles_match(title, item[1], author) and author_matches(author, item[2])]
    same_reading = [item for item in matches if narrator and normalize(item[3]) and author_matches(narrator, item[3])]
    best = (same_reading or matches or [None])[0]
    return best[0] if best else None


def titles_match(wanted, found, author=""):
    """Same book in both directions: most wanted words are found, and the found title adds few words of its own.

    Bracketed notes ("(Аудиоспектакль)") and the author's name inside the found title do not count as extra words,
    so "Михаил Булгаков. Мастер и Маргарита" matches while "Метро 2033: Последнее убежище" (another book) does not.
    """
    want = set(normalize(wanted).split())
    got = set(normalize(_BRACKETS.sub(" ", found or "")).split()) - set(normalize(author).split())
    if not want or not got:
        return False
    # Volume numbers must agree: "Ревизор 64" is not "Ревизор" (book 1) nor "Ревизор 6"; "02" is "2", and a lone
    # "1" may be missing on the other side (sites rarely number the first book).
    want_n, got_n = ({int(w) for w in words if w.isdigit()} for words in (want, got))
    first_book_unnumbered = want_n | got_n == {1} and not (want_n and got_n)
    if want_n != got_n and not first_book_unnumbered:
        return False
    want, got = ({str(int(w)) if w.isdigit() else w for w in words} - {"1"} for words in (want, got))
    if not want or not got:
        return False
    common = len(want & got)
    return common / len(want) >= 0.75 and common / len(got) >= 0.6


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
        self._paused = {}  # host -> monotonic time until which it is not contacted
        self._lock = threading.Lock()

    def _request(self, url, method="GET"):
        # Thread-safe politeness: each host gets at most one request per min_interval across all workers.
        host = urllib.parse.urlsplit(url).hostname
        with self._lock:
            now = time.monotonic()
            if self._paused.get(host, 0) > now:
                raise urllib.error.URLError(f"{host} paused after throttling")
            slot = max(now, self._next.get(host, 0))
            self._next[host] = slot + self.min_interval
        if slot > now:
            time.sleep(slot - now)
        request = urllib.request.Request(url, method=method, headers={"User-Agent": UA})
        try:
            return urllib.request.urlopen(request, timeout=self.timeout)
        except urllib.error.HTTPError as exc:
            self._note_throttle(host, exc)
            raise

    def _note_throttle(self, host, exc):
        headers = exc.headers or {}
        if exc.code not in (429, 503) and not (exc.code == 403 and headers.get("cf-mitigated")):
            return
        after = str(headers.get("Retry-After", "")).strip()
        pause = max(THROTTLE_PAUSE_SEC, int(after) if after.isdigit() else 0)
        with self._lock:
            first = self._paused.get(host, 0) <= time.monotonic()
            self._paused[host] = time.monotonic() + pause
        if first:
            print(f"  {host} throttled ({exc.code}), paused for {pause}s", file=sys.stderr)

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
            if pic and titles_match(title, names, author) and author_matches(author, work.get("all_autor_rusname", "")):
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
        return pick_edition(knigavuhe_items(page), author, title, narrator)

    def akniga(self, author, title, narrator=""):
        page = self._text("https://akniga.org/search/books?q=" + urllib.parse.quote(f"{title} {author}".strip()))
        return pick_edition(akniga_items(page), author, title, narrator)

    def knigavsluh(self, author, title, narrator=""):
        query = urllib.parse.urlencode({"query": f"{title} {author}".strip(), "limit": 10})
        return pick_edition(knigavsluh_items(self._text("https://knigavsluh.ru/elements/search?" + query)), author, title, narrator)

    def libraudio(self, author, title, narrator=""):
        found = self._json("https://api.libraudio.com/search?" + urllib.parse.urlencode({"q": f"{title} {author}".strip()}))
        ids = [item.get("bookId") for item in (found or {}).get("items", [])[:3] if item.get("bookId")]
        if not ids:
            return None
        books = self._json("https://api.libraudio.com/book/books/batch?" + urllib.parse.urlencode({"ids": ",".join(ids)}))
        items = []
        for book in books if isinstance(books, list) else (books or {}).get("items", []):
            # Media paths are relative; the site serves <path>/full.jpg from its S3 bucket. Audio artwork first.
            for path in (book.get("audioCoverUrl"), book.get("coverUrl")):
                if path:
                    items.append((f"{LIBRAUDIO_MEDIA}/{path.strip('/')}/full.jpg", book.get("title", ""), book.get("author", ""), ""))
        for cover, *_ in [item for item in items if titles_match(title, item[1], author) and author_matches(author, item[2])]:
            if self.is_image(cover):
                return cover
        return None

    def itunes(self, author, title):
        query = urllib.parse.urlencode({"term": f"{title} {author}".strip(), "media": "audiobook", "limit": 5, "country": "US"})
        data = self._json("https://itunes.apple.com/search?" + query)
        for item in (data or {}).get("results", []):
            art = item.get("artworkUrl100")
            if art and titles_match(title, item.get("collectionName", ""), author) and author_matches(author, item.get("artistName", "")):
                return re.sub(r"/\d+x\d+bb\.", "/600x600bb.", art)
        return None

    def deezer(self, author, title):
        # Audiobooks are albums here; the artist is often the narrator or label, the author sits in the album title.
        data = self._json("https://api.deezer.com/search/album?" + urllib.parse.urlencode({"q": f"{title} {author}".strip(), "limit": 5}))
        for album in (data or {}).get("data", []):
            name = album.get("title", "")
            cover = album.get("cover_xl")
            people = f"{album.get('artist', {}).get('name', '')} {name}"
            if cover and titles_match(title, name, author) and author_matches(author, people):
                return cover
        return None

    def openlibrary(self, author, title):
        params = {"title": title, "limit": 5, "fields": "title,author_name,cover_i"}
        if author:
            params["author"] = author
        data = self._json("https://openlibrary.org/search.json?" + urllib.parse.urlencode(params))
        for doc in (data or {}).get("docs", []):
            if doc.get("cover_i") and titles_match(title, doc.get("title", ""), author) and author_matches(author, " ".join(doc.get("author_name", []))):
                return f"https://covers.openlibrary.org/b/id/{doc['cover_i']}-L.jpg"
        return None

    def find(self, raw_title, poster=None, extra=()):
        """(url, source) of the first live cover, or (None, None). extra: already matched (source, url) pairs,
        such as a catalog page's cover, tried after the narrator-matched audiobook sites."""
        if self.is_image(poster):
            return poster, "rutracker"
        for variant in raw_variants(raw_title):
            found = self._find(variant, extra)
            if found[0]:
                return found
            extra = ()
        return None, None

    def _find(self, raw_title, extra):
        author, title = split_title(raw_title)
        if not title:
            return None, None
        narrator = narrator_of(raw_title)
        sources = (
            ("knigavuhe", lambda a, t: self.knigavuhe(a, t, narrator)),
            ("akniga", lambda a, t: self.akniga(a, t, narrator)),
            ("knigavsluh", lambda a, t: self.knigavsluh(a, t, narrator)),
            *((name, lambda a, t, url=url: url) for name, url in extra),
            ("libraudio", lambda a, t: self.libraudio(a, t, narrator)),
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
