"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import unittest

from catalogs import Catalog, audioknigapro_page, bazaknig_page, fold, merge, sitemap_urls, slug_words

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


class MergeTest(unittest.TestCase):
    def test_rutracker_value_wins_catalog_fills_gaps(self):
        merged = merge({"description": "", "narrator": "Чтец РТ", "duration": "", "year": "2010", "genre": ""},
                       {"description": "Аннотация каталога", "narrator": "Другой", "duration": "1:00:00", "year": "1999", "genre": "Проза"})
        self.assertEqual({"description": "Аннотация каталога", "narrator": "Чтец РТ", "duration": "1:00:00", "year": "2010", "genre": "Проза"}, merged)


if __name__ == "__main__":
    unittest.main()
