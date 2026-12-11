"""Book pages of open audiobook catalogs: cover, clean annotation, narrator, duration, year, genre.

Their search pages are closed to robots (or absent), so books are found through the sitemaps the sites publish for
crawlers: the URL slug is the transliterated "title author", which pre-selects a handful of pages. A page is used
only when its own title and author match the RuTracker release (covers.titles_match / author_matches), so a slug
collision never leaks another book's data. Sites behind a bot gate (booksaudio-online.com, audio-biblioteka.com,
lis10book.com answer robots with a challenge page) are not used.

  baza-knig.info  robots allow all; sitemap_books.xml; page: author, reader, genre, duration, annotation, cover
  audiokniga.pro  robots disallow /search only; sitemap/sitemap.xml -> /ab/<slug>; page: author, reader, genres,
                  year, cover. Its annotations are SEO rewrites (even the book title is paraphrased): not used.
"""

import html
import re
import urllib.parse

from covers import author_matches, narrator_of, split_title, titles_match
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
        """Validated details of a page that is really this book, or None. fetch(url) -> html or None.

        Description, genre and cover belong to the book; narrator and duration belong to one reading, so they are
        kept only when the page's narrator is the release's (from the RuTracker title), and that reading wins.
        """
        author, title = split_title(raw_title)
        narrator = narrator_of(raw_title)
        matches = []
        for url in self.candidates(author, title):
            page = fetch(url)
            record = self.parse(page, url) if page else None
            if record and titles_match(title, record["title"], author) and author_matches(author, record["author"]):
                same_reading = bool(narrator and record["narrator"] and author_matches(narrator, record["narrator"]))
                if not same_reading:
                    record = {**record, "narrator": "", "duration": ""}
                matches.append((not same_reading, {**record, "url": url}))
        return min(matches, key=lambda m: m[0])[1] if matches else None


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


def load_catalogs(fetch_text):
    catalogs = []
    for name, root, contains, parser in SITES:
        urls = sitemap_urls(fetch_text, root, contains)
        catalogs.append(Catalog(name, parser, urls))
    return catalogs


def merge(rutracker, record):
    """Best value per field: the validated RuTracker value, else the catalog's, else ''."""
    fields = ("description", "narrator", "duration", "year", "genre")
    return {f: rutracker.get(f) or (record or {}).get(f, "") for f in fields}
