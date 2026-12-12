"""Book pages of open audiobook catalogs: cover, clean annotation, narrator, duration, year, genre.

Their search pages are closed to robots (or absent), so books are found through the sitemaps the sites publish for
crawlers: the URL slug is the transliterated "title author", which pre-selects a handful of pages. A page is used
only when its own title and author match the RuTracker release (covers.titles_match / author_matches), so a slug
collision never leaks another book's data. Sites behind a bot gate (booksaudio-online.com, audio-biblioteka.com,
lis10book.com answer robots with a challenge page) are not used.

  baza-knig.info  robots allow all; sitemap_books.xml; page: author, reader, genre, duration, annotation, cover
  audiokniga.pro  robots disallow /search only; sitemap/sitemap.xml -> /ab/<slug>; page: author, reader, genres,
                  year, cover. Its annotations are SEO rewrites (even the book title is paraphrased): not used.
  knigavuhe.org   robots allow /search/ and /book/; page: og:description annotation, reader, running time, genre
  akniga.org      robots allow search and book pages; page: annotation, reader, running time, genre (JSON-LD)
  ru.wikipedia    REST API (search + page summary); only articles about a literary work by this author
DuckDuckGo is not used: api.duckduckgo.com disallows all robots and its result pages are behind an anti-bot check.
"""

import html
import re
import urllib.parse

from covers import author_matches, narrator_of, normalize, raw_variants, split_title, titles_match
from dump_meta import clean_description, clean_duration, clean_genre, clean_narrator, clean_year

_LETTERS = str.maketrans({
    "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "е": "e", "ё": "e", "ж": "zh", "з": "z", "и": "i", "й": "y",
    "к": "k", "л": "l", "м": "m", "н": "n", "о": "o", "п": "p", "р": "r", "с": "s", "т": "t", "у": "u", "ф": "f",
    "х": "kh", "ц": "ts", "ч": "ch", "ш": "sh", "щ": "shch", "ъ": "", "ы": "y", "ь": "", "э": "e", "ю": "yu", "я": "ya",
})
_TAGS = re.compile(r"<[^>]+>")


def fold(word):
    """One spelling for the many transliteration schemes sites use (ju/yu, kh/h, shch/shh, ij/iy, ...)."""
    word = word.lower().translate(_LETTERS)
    for a, b in (("shch", "sh"), ("shh", "sh"), ("sch", "sh"), ("x", "ks"), ("w", "v"), ("ts", "c")):
        word = word.replace(a, b)
    word = re.sub(r"[jyh']", "", word)
    return re.sub(r"(.)\1+", r"\1", word)


def words(text):
    return [fold(w) for w in re.findall(r"[0-9a-zа-яё]+", (text or "").lower())]


def slug_words(url):
    """'https://baza-knig.info/audio-50724-julenka-pavel-surozhskij' -> ['ulenka', 'pavel', 'surozski']."""
    slug = urllib.parse.urlsplit(url).path.rstrip("/").rsplit("/", 1)[-1].removesuffix(".html")
    parts = [p for p in slug.split("-") if p]
    while parts and (parts[0] == "audio" or parts[0].isdigit()):
        parts.pop(0)
    return [fold(p) for p in parts]


class Catalog:
    """Slug index of one site's book pages, looked up by an author word."""

    def __init__(self, name, page_parser, urls):
        self.name = name
        self.parse = page_parser
        self.by_word = {}
        for url in urls:
            tokens = slug_words(url)
            entry = (url, frozenset(tokens))
            for token in set(tokens):
                if len(token) >= 4:
                    self.by_word.setdefault(token, []).append(entry)

    def candidates(self, author, title, limit=3):
        """Pages whose slug holds the author's surname and (almost) every title word, fewest extra words first."""
        title_words = set(words(title))
        author_words = {w for w in words(author) if len(w) >= 4}
        if not title_words or not author_words:
            return []
        seen, found = set(), []
        for word in author_words:
            for url, tokens in self.by_word.get(word, ()):
                if url in seen:
                    continue
                seen.add(url)
                hits = len(title_words & tokens)
                extra = len(tokens - title_words - set(words(author)))
                if hits / len(title_words) >= 0.8 and extra <= 3:
                    found.append((extra, url))
        return [url for _, url in sorted(found)[:limit]]

    def lookup(self, raw_title, fetch):
        author, title = split_title(raw_title)
        return choose(raw_title, self.candidates(author, title), fetch, self.parse)


def choose(raw_title, urls, fetch, parse):
    """Validated details of a page that is really this book, or None. fetch(url) -> html or None.

    Description, genre and cover belong to the book; narrator and duration belong to one reading, so they are
    kept only when the page's narrator is the release's (from the RuTracker title), and that reading wins.
    """
    author, title = split_title(raw_title)
    narrator = narrator_of(raw_title)
    matches = []
    for url in urls:
        page = fetch(url)
        record = parse(page, url) if page else None
        if record and titles_match(title, record["title"], author) and author_matches(author, record["author"]):
            same_reading = bool(narrator and record["narrator"] and author_matches(narrator, record["narrator"]))
            if not same_reading:
                record = {**record, "narrator": "", "duration": ""}
            matches.append((not same_reading, {**record, "url": url}))
    return min(matches, key=lambda m: m[0])[1] if matches else None


class SearchSite:
    """An audiobook site whose search robots may use: its result list pre-selects book pages, then choose() decides."""

    def __init__(self, name, search_url, items, parse):
        self.name = name
        self.search_url = search_url
        self.items = items
        self.parse = parse

    def lookup(self, raw_title, fetch):
        author, title = split_title(raw_title)
        if not title:
            return None
        url = self.search_url + urllib.parse.quote(f"{title} {author}".strip())
        listing = fetch(url) or ""
        urls = [link for link, found_title, found_author in self.items(listing, url)
                if titles_match(title, found_title, author) and author_matches(author, found_author)]
        return choose(raw_title, list(dict.fromkeys(urls))[:3], fetch, self.parse)


def _text(fragment):
    return re.sub(r"\s+", " ", html.unescape(_TAGS.sub(" ", fragment or ""))).strip()


def _first(pattern, page):
    match = re.search(pattern, page, re.DOTALL)
    return match.group(1) if match else ""


def bazaknig_page(page, url):
    raw_title = _text(_first(r'class="book_title_elem book_title_name">(.*?)</span>', page))
    author = _text(_first(r'href="/avtor-[^"]*">(.*?)</a>', page))
    # The page title is "Книга - Автор": keep the book part.
    title = raw_title.rsplit(" - ", 1)[0] if author and raw_title.endswith(author) else raw_title
    if not title:
        return None
    readers = [_text(r) for r in re.findall(r'href="/ispolnitel-[^"]*">(.*?)</a>', page)]
    cover = _first(r'<div class="book_cover">\s*<img[^>]*src="([^"]+)"', page)
    return {
        "title": title,
        "author": author,
        "description": clean_description(_text(_first(r'<div class="book_description">(.*?)<script', page))),
        "narrator": clean_narrator(", ".join(dict.fromkeys(r for r in readers if r))),
        "duration": clean_duration(_first(r"Время звучания:</span>\s*([^<]+)", page)),
        "year": "",
        "genre": clean_genre(_text(_first(r'class="book_genre_pretitle">\s*<a[^>]*>(.*?)</a>', page))),
        "cover": urllib.parse.urljoin(url, html.unescape(cover)) if cover else "",
    }


def _meta_row(label, page):
    return _first(r'book-meta__key[^>]*>\s*' + label + r':\s*</td>\s*<td>(.*?)</td>', page)


def audioknigapro_page(page, url):
    title = _text(_first(r"<h1[^>]*>(.*?)</h1>", page)).removeprefix("Аудиокнига ").strip()
    if not title:
        return None
    cover = _first(r'single-book__img-wrap">\s*<img[^>]*?src="([^"]+)"', page)
    genres = [_text(g) for g in re.findall(r"<a[^>]*>(.*?)</a>", _meta_row("Жанры", page), re.DOTALL)]
    return {
        "title": title,
        "author": _text(_meta_row("Автор", page)),
        "description": "",
        "narrator": clean_narrator(_text(_meta_row("Читает", page))),
        "duration": "",
        "year": clean_year(_text(_meta_row("Год", page))),
        "genre": clean_genre(", ".join(g for g in genres if g)),
        "cover": urllib.parse.urljoin(url, html.unescape(cover)) if cover else "",
    }


def knigavuhe_links(listing, base):
    """[(book url, title, author)] from a knigavuhe.org search page (desktop markup)."""
    items = []
    for block in re.findall(r'<div class="bookitem">(.*?)(?=<div class="bookitem">|<div class="pagination|$)', listing, re.DOTALL):
        href = _first(r'<a class="bookitem_cover" href="([^"]+)"', block)
        title = _first(r'<img class="bookitem_cover_img" [^>]*alt="([^"]*)"', block)
        author = _text(_first(r'class="bookitem_author".*?<a href="/author/[^"]*">(.*?)</a>', block))
        if href and title:
            items.append((urllib.parse.urljoin(base, href), html.unescape(title), author))
    return items


def knigavuhe_page(page, url):
    title = _text(_first(r'itemprop="name">(.*?)</span>', page))
    if not title:
        return None
    readers = re.findall(r'href="/reader/[^"]*">(.*?)</a>', _first(r'<h1>(.*?)</h1>', page), re.DOTALL)
    # og:description is the clean annotation; the visible block may open with a legal disclaimer in capitals.
    description = html.unescape(_first(r'<meta property="og:description" content="([^"]*)"', page)) or _text(
        _first(r'<div class="book_description"[^>]*>(.*?)</div>', page)
    )
    return {
        "title": title,
        "author": _text(_first(r'itemprop="author">\s*<a[^>]*>(.*?)</a>', page)),
        "description": clean_description(description),
        "narrator": clean_narrator(", ".join(_text(r) for r in readers)),
        "duration": clean_duration(_first(r"Время звучания:</span>\s*([^<]+)", page)),
        "year": "",
        "genre": clean_genre(_text(_first(r'class="book_genre_pretitle">\s*<a[^>]*>(.*?)</a>', page))),
        "cover": "",
    }


def akniga_links(listing, base):
    """[(book url, title, author)] from an akniga.org search page; the cover alt is 'Автор – Название'."""
    items = []
    for block in re.findall(
        r'<div class="content__main__articles--item(.*?)(?=<div class="content__main__articles--item|$)', listing, re.DOTALL
    ):
        href = _first(r'<a href="(https://akniga\.org/[^"/]+)"', block)
        alt = html.unescape(_first(r'class=" topic js-topic" alt="([^"]*)"', block))
        author, _, title = alt.partition(" – ")
        if href and title:
            items.append((href, title.strip(), author.strip()))
    return items


def akniga_page(page, url):
    title = _first(r'"@type":"Book","@id":"[^"]*","name":"([^"]+)"', page)
    if not title:
        return None
    return {
        "title": html.unescape(title),
        "author": _text(_first(r'rel="author"[^>]*>(.*?)</a>', page)),
        "description": clean_description(
            _text(_first(r'content__main__book--item--caption">Описание</div>(.*?)</div>', page))
        ),
        "narrator": clean_narrator(_text(_first(r'rel="performer"[^>]*>(.*?)</a>', page))),
        "duration": clean_duration(_text(_first(r'book-duration-\d+">(.*?)</span>', page))),
        "year": "",
        "genre": clean_genre(html.unescape(_first(r'"genre":"([^"]+)"', page))),
        "cover": "",
    }


_WORK = re.compile(r"\b(роман|повесть|рассказ|сказка|пьеса|поэма|новелла|книга|цикл|трилогия|антология|сборник)", re.IGNORECASE)


class Wikipedia:
    """Russian Wikipedia through its REST API (Wikimedia's API etiquette: identified client, one request at a time).
    Only articles about a literary work by this author are used: the short description must name a kind of work
    ('роман Дмитрия Глуховского…') and the author's surname."""

    name = "wikipedia"
    SEARCH = "https://ru.wikipedia.org/w/rest.php/v1/search/page?limit=3&q="
    SUMMARY = "https://ru.wikipedia.org/api/rest_v1/page/summary/"

    def __init__(self, fetch_json):
        self.fetch_json = fetch_json

    def lookup(self, raw_title, _fetch=None):
        author, title = split_title(raw_title)
        surnames = [w for w in normalize(author).split() if len(w) >= 4]
        if not title or not surnames:
            return None
        found = self.fetch_json(self.SEARCH + urllib.parse.quote(f"{title} {author}")) or {}
        for page in found.get("pages") or []:
            about = page.get("description") or ""
            # Russian declines surnames ("Глуховского"): compare the stem.
            by_author = any(s[: max(4, len(s) - 2)] in normalize(about) for s in surnames)
            if titles_match(title, page.get("title", ""), author) and _WORK.search(about) and by_author:
                summary = self.fetch_json(self.SUMMARY + urllib.parse.quote(page["key"])) or {}
                text = clean_description(summary.get("extract") if summary.get("type") == "standard" else "")
                if text:
                    return {"title": page["title"], "author": author, "description": text, "narrator": "",
                            "duration": "", "year": "", "genre": "", "cover": "",
                            "url": "https://ru.wikipedia.org/wiki/" + page["key"]}
        return None


SITES = (
    # (name, sitemap index or sitemap, book url filter, page parser); in priority order.
    ("baza-knig", "https://baza-knig.info/sitemap_books.xml", "/audio-", bazaknig_page),
    ("audiokniga-pro", "https://audiokniga.pro/sitemap/sitemap.xml", "/ab/", audioknigapro_page),
)


def sitemap_urls(fetch_text, root, contains):
    """Book page URLs from a sitemap or a sitemap index (one level deep)."""
    body = fetch_text(root) or ""
    locs = re.findall(r"<loc>\s*([^<\s]+)\s*</loc>", body)
    if "<sitemapindex" in body:
        children = [loc for loc in locs if loc.endswith(".xml")]
        locs = [loc for child in children for loc in re.findall(r"<loc>\s*([^<\s]+)\s*</loc>", fetch_text(child) or "")]
    return [html.unescape(loc) for loc in locs if contains in loc]


def load_catalogs(fetch_text, fetch_json=None):
    """Sources in priority order: sitemap catalogs, audiobook sites with open search, then Wikipedia."""
    catalogs = []
    for name, root, contains, parser in SITES:
        urls = sitemap_urls(fetch_text, root, contains)
        catalogs.append(Catalog(name, parser, urls))
    catalogs.append(SearchSite("knigavuhe", "https://knigavuhe.org/search/?q=", knigavuhe_links, knigavuhe_page))
    catalogs.append(SearchSite("akniga", "https://akniga.org/search/books?q=", akniga_links, akniga_page))
    if fetch_json:
        catalogs.append(Wikipedia(fetch_json))
    return catalogs


def lookup_all(catalogs, raw_title, fetch):
    """Fields from every source in priority order until the description is known; earlier sources win per field.
    The record's url/source are those of the source that gave the description (else the first hit)."""
    for variant in raw_variants(raw_title):
        merged = _lookup_all(catalogs, variant, fetch)
        if merged:
            return merged
    return None


def _lookup_all(catalogs, raw_title, fetch):
    merged, first = {}, None
    for catalog in catalogs:
        record = catalog.lookup(raw_title, fetch)
        if not record:
            continue
        record = {**record, "source": catalog.name}
        first = first or record
        for key, value in record.items():
            if value and not merged.get(key):
                merged[key] = value
        if record.get("description"):
            merged["url"], merged["source"] = record["url"], catalog.name
            break
    if first and not merged.get("description"):
        merged["url"], merged["source"] = first["url"], first["source"]
    return merged or None


def merge(rutracker, record):
    """Best value per field: the validated RuTracker value, else the catalog's, else ''."""
    fields = ("description", "narrator", "duration", "year", "genre")
    return {f: rutracker.get(f) or (record or {}).get(f, "") for f in fields}
