"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import unittest

from catalogs import (
    Catalog,
    SearchSite,
    Wikipedia,
    akniga_page,
    audioknigapro_page,
    bazaknig_page,
    fold,
    knigavuhe_page,
    lookup_all,
    merge,
    sitemap_urls,
    slug_words,
)

BAZA = """<article class="abook-page"><div class="book_genre_pretitle"><a href="/genre-56-russkaya-klassika">Русская классика</a></div>
<h1><span class="book_title_elem book_title_name">Юленька - Павел Сурожский</span>
<span class="book_title_elem"><span class="page_title_gray">автор</span><a href="/avtor-14475-pavel-surozhskii">Павел Сурожский</a></span>
<span class="book_title_elem"><span class="page_title_gray">читает</span><a href="/ispolnitel-1923-malenkii-fonarshchik">Маленький Фонарщик</a></span></h1>
<div class="book_cover"><img title="x" src="https://cdn.example/s01/julenka.jpg" alt="x"></div>
<div class="book_blue_block"><span class="book_info_label">Время звучания:</span> 00:44:11 </div>
<div class="book_description">
«Юленька уже в летах, — в тёмных волосах её мелькают седые нити… но глаза молодые, добрые, с золотыми искорками.» Рассказ был опубликован в 1912 году.
<script src="//yastatic.net/share2/share.js"></script></div>"""

PRO = """<h1 class="first-heading">Аудиокнига Госпожа Бовари</h1>
<div class="col-12 col-md-4 mb-3 mb-md-0 single-book__img-wrap">
<img class="img img-fluid" width="255" height="255" src="/uploads/books/images/56/gospozha-bovari.jpg" alt="Госпожа Бовари"></div>
<table class="table table-striped book-meta"><tr><td class="book-meta__key col-xs-3">
Автор:
</td><td><span><a href="/a/gyustav-flober"><span>Гюстав Флобер</span></a></span></td></tr>
<tr><td class="book-meta__key col-xs-3">
Читает:
</td><td><span><span><a href="/r/stepan-starchikov">Степан Старчиков</a></span></span></td></tr>
<tr><td class="book-meta__key col-xs-3">
Жанры:
</td><td><a href="/c/zarubezhnaya-klassika">Зарубежная классика</a>, <a href="/c/klassicheskaya-proza">Классическая проза</a></td></tr>
<tr><td class="book-meta__key col-xs-3">
Год:
</td><td><span>1956</span></td></tr></table>
<div class="single-book__annotation">Аудиокнига "По следам мечты" погружает вас в историю...</div>"""


class SlugTest(unittest.TestCase):
    def test_transliteration_schemes_fold_together(self):
        self.assertEqual(["ulenka", "pavel", "surozski"], slug_words("https://baza-knig.info/audio-50724-julenka-pavel-surozhskij"))
        self.assertEqual(fold("Юленька"), fold("julenka"))
        self.assertEqual(fold("Сурожский"), fold("surozhskij"))
        self.assertEqual(fold("Гюстав"), fold("gyustav"))
        self.assertEqual(["zveri", "kotore"], slug_words("https://x.com/detektivy/103386-zveri-kotorye.html"))


class PageTest(unittest.TestCase):
    def test_bazaknig_page(self):
        record = bazaknig_page(BAZA, "https://baza-knig.info/audio-50724-julenka-pavel-surozhskij")
        self.assertEqual(("Юленька", "Павел Сурожский", "Маленький Фонарщик", "0:44:11", "Русская классика"),
                         (record["title"], record["author"], record["narrator"], record["duration"], record["genre"]))
        self.assertTrue(record["description"].startswith("«Юленька уже в летах"))
        self.assertEqual("https://cdn.example/s01/julenka.jpg", record["cover"])

    def test_audioknigapro_page_skips_its_seo_annotation(self):
        record = audioknigapro_page(PRO, "https://audiokniga.pro/ab/gospozha-bovari-gyustav-flober")
        self.assertEqual(("Госпожа Бовари", "Гюстав Флобер", "Степан Старчиков", "1956", "Зарубежная классика, Классическая проза"),
                         (record["title"], record["author"], record["narrator"], record["year"], record["genre"]))
        self.assertEqual("", record["description"])
        self.assertEqual("https://audiokniga.pro/uploads/books/images/56/gospozha-bovari.jpg", record["cover"])


class LookupTest(unittest.TestCase):
    def catalog(self):
        return Catalog("baza-knig", bazaknig_page, [
            "https://baza-knig.info/audio-1-julenka-pavel-surozhskij",
            "https://baza-knig.info/audio-2-julenka-vozvrashchenie-pavel-surozhskij",
            "https://baza-knig.info/audio-3-metro-2033-dmitrij-gluhovskij",
        ])

    def test_slug_preselects_and_the_page_confirms(self):
        pages = {"https://baza-knig.info/audio-1-julenka-pavel-surozhskij": BAZA}
        record = self.catalog().lookup("Сурожский Павел - Юленька [Маленький Фонарщик, 2023, MP3]", pages.get)
        self.assertEqual("https://baza-knig.info/audio-1-julenka-pavel-surozhskij", record["url"])
        self.assertEqual(("Маленький Фонарщик", "0:44:11"), (record["narrator"], record["duration"]))

    def test_another_reading_keeps_book_fields_but_not_narrator_or_duration(self):
        pages = {"https://baza-knig.info/audio-1-julenka-pavel-surozhskij": BAZA}
        record = self.catalog().lookup("Сурожский Павел - Юленька [Иванов Пётр, 2010, MP3]", pages.get)
        self.assertEqual(("", ""), (record["narrator"], record["duration"]))
        self.assertTrue(record["description"])

    def test_page_of_another_book_is_rejected(self):
        # The slug looks right but the page is a different book: nothing leaks into the index.
        pages = {"https://baza-knig.info/audio-3-metro-2033-dmitrij-gluhovskij": BAZA}
        self.assertIsNone(self.catalog().lookup("Глуховский Дмитрий - Метро 2033 [Кузнецов, 2015, MP3]", pages.get))
        self.assertEqual([], self.catalog().candidates("Лукьяненко Сергей", "Юленька"))

    def test_sitemap_index_is_followed(self):
        docs = {
            "root": "<sitemapindex><sitemap><loc>https://s/b1.xml</loc></sitemap></sitemapindex>",
            "https://s/b1.xml": "<urlset><url><loc>https://s/ab/kniga</loc></url><url><loc>https://s/a/author</loc></url></urlset>",
        }
        self.assertEqual(["https://s/ab/kniga"], sitemap_urls(docs.get, "root", "/ab/"))


KV_BOOK = """<meta property="og:description" content="Действие нового романа «Метро 2034» разворачивается во вселенной, описанной в первой части дилогии. Весь мир разрушен ядерной войной.">
<div class="page_title"><h1><span class="book_title_elem book_title_name" itemprop="name">
Метро 2034
</span><span class="book_title_elem"><span class="page_title_gray">автор</span><span itemprop="author">
<a href="/author/dmitrijj-glukhovskijj/">
Дмитрий Глуховский</a></span></span>
<span class="book_title_elem"><span class="page_title_gray">читает</span><a href="/reader/gerasimov-vjacheslav/">
Вячеслав Герасимов</a></span></h1></div>
<span class="book_info_label -not_last">Время звучания:</span> 12:33:09
<div class="book_description" itemprop="description">НАСТОЯЩИЙ МАТЕРИАЛ ПРОИЗВЕДЕН ИНОСТРАННЫМ АГЕНТОМ. Текст.</div>"""

AK_BOOK = """<script type="application/ld+json">{"@graph":[{"@type":"Book","@id":"https://akniga.org/x#audiobook","name":"Мастер и Маргарита","genre":"Классика"}]}</script>
<a rel="author" class="link__author" href="https://akniga.org/author/x/">Булгаков Михаил</a>
<a rel="performer" class="link__reader" href="https://akniga.org/performer/y/">Смехов Вениамин</a>
<span class="content__article--about-content book-duration-61631"> 7 часов </span>
<div class="description__article-main"><div class="content__main__book--item--caption">Описание</div>
Хаос и беспорядки царят в Москве в те дни, когда в ней властвует сатана и его свита, а Мастер пишет свой роман о Понтии Пилате.
</div>"""


class AudiobookSitePagesTest(unittest.TestCase):
    def test_knigavuhe_page_uses_the_clean_annotation(self):
        record = knigavuhe_page(KV_BOOK, "https://knigavuhe.org/book/metro-2034/")
        self.assertEqual(("Метро 2034", "Дмитрий Глуховский", "Вячеслав Герасимов", "12:33:09"),
                         (record["title"], record["author"], record["narrator"], record["duration"]))
        self.assertTrue(record["description"].startswith("Действие нового романа"))

    def test_akniga_page(self):
        record = akniga_page(AK_BOOK, "https://akniga.org/x")
        self.assertEqual(("Мастер и Маргарита", "Булгаков Михаил", "Смехов Вениамин", "7:00:00", "Классика"),
                         (record["title"], record["author"], record["narrator"], record["duration"], record["genre"]))
        self.assertTrue(record["description"].startswith("Хаос и беспорядки"))

    def test_search_site_follows_matching_links_only(self):
        listing = "<listing>"
        site = SearchSite("akniga", "https://akniga.org/search/books?q=",
                          lambda page, base: [("https://akniga.org/x", "Мастер и Маргарита", "Булгаков Михаил"),
                                              ("https://akniga.org/y", "Собачье сердце", "Булгаков Михаил")],
                          akniga_page)
        fetched = []

        def fetch(url):
            fetched.append(url)
            return listing if "search" in url else AK_BOOK

        record = site.lookup("Булгаков Михаил - Мастер и Маргарита [Смехов Вениамин, 2010, MP3]", fetch)
        self.assertEqual("https://akniga.org/x", record["url"])
        self.assertNotIn("https://akniga.org/y", fetched)


class WikipediaTest(unittest.TestCase):
    def source(self, pages, extract):
        def fetch_json(url):
            if "/search/" in url:
                return {"pages": pages}
            return {"type": "standard", "extract": extract}
        return Wikipedia(fetch_json)

    def test_article_about_this_work_is_used(self):
        extract = "«Метро 2033» — постапокалиптический роман Дмитрия Глуховского, описывающий жизнь людей в московском метро после ядерной войны."
        wiki = self.source([{"key": "Метро_2033", "title": "Метро 2033", "description": "роман Дмитрия Глуховского"}], extract)
        record = wiki.lookup("Глуховский Дмитрий - Метро 2033 [Данков, 2020, MP3]")
        self.assertTrue(record["description"].startswith("«Метро 2033»"))

    def test_film_or_other_author_is_rejected(self):
        extract = "Длинный текст статьи о чём-то другом, достаточно длинный, чтобы пройти проверку длины описания в индексе."
        film = self.source([{"key": "X", "title": "Метро 2033", "description": "компьютерная игра 2010 года"}], extract)
        other = self.source([{"key": "Y", "title": "Метро 2033", "description": "роман Сергея Лукьяненко"}], extract)
        self.assertIsNone(film.lookup("Глуховский Дмитрий - Метро 2033 [Данков, 2020, MP3]"))
        self.assertIsNone(other.lookup("Глуховский Дмитрий - Метро 2033 [Данков, 2020, MP3]"))


class LookupAllTest(unittest.TestCase):
    def test_sources_fill_each_other_until_a_description(self):
        class Source:
            def __init__(self, name, record):
                self.name, self.record = name, record

            def lookup(self, raw_title, fetch):
                return self.record

        base = {"title": "T", "author": "A", "description": "", "narrator": "", "duration": "", "year": "", "genre": "", "cover": ""}
        first = Source("audiokniga-pro", {**base, "year": "1956", "cover": "https://c/1.jpg", "url": "https://p/1"})
        second = Source("akniga", {**base, "description": "Аннотация", "genre": "Классика", "url": "https://a/1"})
        never = Source("wikipedia", {**base, "description": "Другая", "url": "https://w/1"})
        merged = lookup_all([first, second, never], "A - T", None)
        self.assertEqual(("Аннотация", "1956", "Классика", "https://c/1.jpg", "https://a/1", "akniga"),
                         (merged["description"], merged["year"], merged["genre"], merged["cover"], merged["url"], merged["source"]))
        self.assertIsNone(lookup_all([Source("x", None)], "A - T", None))


class MergeTest(unittest.TestCase):
    def test_rutracker_value_wins_catalog_fills_gaps(self):
        merged = merge({"description": "", "narrator": "Чтец РТ", "duration": "", "year": "2010", "genre": ""},
                       {"description": "Аннотация каталога", "narrator": "Другой", "duration": "1:00:00", "year": "1999", "genre": "Проза"})
        self.assertEqual({"description": "Аннотация каталога", "narrator": "Чтец РТ", "duration": "1:00:00", "year": "2010", "genre": "Проза"}, merged)


if __name__ == "__main__":
    unittest.main()
