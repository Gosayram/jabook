"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import email.message
import unittest
import urllib.error
from unittest import mock

from covers import CoverFinder, akniga_items, author_matches, knigavsluh_items, knigavuhe_items, narrator_of, pick_edition, raw_variants, split_title, titles_match


class SplitTitleTest(unittest.TestCase):
    def test_rutracker_audiobook_title(self):
        raw = "Булгаков Михаил - Мастер и Маргарита [Литвинов Иван, 2005, 128 kbps, MP3]"
        self.assertEqual(("Булгаков Михаил", "Мастер и Маргарита"), split_title(raw))

    def test_translated_title_and_parentheses(self):
        raw = "Кинг Стивен - Оно / It (Иванов) [2019, MP3]"
        self.assertEqual(("Кинг Стивен", "Оно"), split_title(raw))

    def test_no_author_part(self):
        self.assertEqual(("", "Сборник рассказов"), split_title("Сборник рассказов [Разные, 2010, MP3]"))


KNIGAVUHE = """<div id="books_list"> <div class="bookitem"> <a class="bookitem_cover" href="/book/metro-2033/">
<img class="bookitem_cover_img" src="https://s5.knigavuhe.org/1/covers/1/1-1.jpg?v=2" alt="Метро 2033" /> </a>
<div class="bookitem_right"> <div class="bookitem_name"> <a href="/book/metro-2033/" class="bookitem_name">
<span class="highlight_keyword">Метро</span> 2033</a> <span class="bookitem_author"> <span class="bookitem_author_label">автор</span>
<a href="/author/dmitrijj-glukhovskijj/">Дмитрий <span class="highlight_keyword">Глуховский</span></a> </span> </div>
<div class="bookitem_meta"> <span class="bookitem_meta_label">Читает</span> <a href="/reader/gerasimov/">Вячеслав Герасимов</a> </div> </div> </div>
<div class="bookitem"> <a class="bookitem_cover" href="/book/metro-2033-2/">
<img class="bookitem_cover_img" src="https://s5.knigavuhe.org/1/covers/2/1-1.jpg?v=2" alt="Метро 2033" /> </a>
<div class="bookitem_right"> <span class="bookitem_author"> <a href="/author/dmitrijj-glukhovskijj/">Дмитрий Глуховский</a> </span>
<div class="bookitem_meta"> <a href="/reader/kuznecov-sergejj/">Сергей Кузнецов</a> </div> </div> </div>
<div class="pagination"></div>"""


class KnigavuheTest(unittest.TestCase):
    def test_items_parsed_from_search_markup(self):
        self.assertEqual(
            [
                ("https://s5.knigavuhe.org/1/covers/1/1-1.jpg?v=2", "Метро 2033", "Дмитрий Глуховский", "Вячеслав Герасимов"),
                ("https://s5.knigavuhe.org/1/covers/2/1-1.jpg?v=2", "Метро 2033", "Дмитрий Глуховский", "Сергей Кузнецов"),
            ],
            knigavuhe_items(KNIGAVUHE),
        )
        self.assertEqual([], knigavuhe_items("<html>ничего не найдено</html>"))

    def test_same_narrator_picks_that_reading(self):
        finder = CoverFinder()
        finder._text = lambda url: KNIGAVUHE
        self.assertEqual("https://s5.knigavuhe.org/1/covers/2/1-1.jpg?v=2", finder.knigavuhe("Глуховский Дмитрий", "Метро 2033", "Кузнецов Сергей"))
        self.assertEqual("https://s5.knigavuhe.org/1/covers/1/1-1.jpg?v=2", finder.knigavuhe("Глуховский Дмитрий", "Метро 2033", ""))
        self.assertIsNone(finder.knigavuhe("Лукьяненко Сергей", "Метро 2033", ""))

    def test_narrator_from_rutracker_title(self):
        self.assertEqual("Кузнецов Сергей", narrator_of("Глуховский - Метро 2033 [Кузнецов Сергей, 2015, MP3]"))
        self.assertEqual("", narrator_of("Глуховский - Метро 2033 [2015, MP3]"))
        self.assertEqual("", narrator_of("Без скобок"))


AKNIGA = """<div class="content__main__articles--item content__main__articles--pageBooks " data-id="33848">
<a href="https://akniga.org/bulgakov-mihail-master-i-margarita"><picture>
<img src="https://akniga.org/uploads/media/topic/a/preview/1_252x350crop.jpg" class=" topic js-topic" alt="Булгаков Михаил – Мастер и Маргарита"></picture></a>
<a href="https://akniga.org/author/Булгаков Михаил/" title="Автор">Булгаков Михаил</a> <a href="https://akniga.org/performer/Смехов Вениамин/">Смехов Вениамин</a></div>
<div class="content__main__articles--item content__main__articles--pageBooks " data-id="2">
<img src="https://akniga.org/uploads/media/topic/b/preview/2_252x350crop.jpg" class=" topic js-topic" alt="Булгаков Михаил – Мастер и Маргарита">
<a href="https://akniga.org/author/x/">Булгаков Михаил</a> <a href="https://akniga.org/performer/y/">Серова Кира</a></div>"""

KNIGAVSLUH = """<div data-object-type="Audiobook" data-object-id="22966" class="object_container audiobook">
<a href="https://knigavsluh.ru/audiobooks/22966"><div class="object_pic" style="background-image: url('https://data.knigavsluh.ru/covers/audiobooks/22966/f1.png?width=400&height=400'); background-color: #927455;"></div></a>
<div class="audiobook_title"> <a href="https://knigavsluh.ru/audiobooks/22966">Мастер и Маргарита (Аудиоспектакль)</a> </div>
<div class="audiobook_authors"> <a href="https://knigavsluh.ru/authors/11244">Михаил Булгаков</a> </div></div>"""


class AudiobookSitesTest(unittest.TestCase):
    def test_akniga_items_and_reading_pick(self):
        items = akniga_items(AKNIGA)
        self.assertEqual(("Мастер и Маргарита", "Булгаков Михаил", "Смехов Вениамин"), items[0][1:])
        self.assertEqual("https://akniga.org/uploads/media/topic/b/preview/2_252x350crop.jpg", pick_edition(items, "Булгаков Михаил", "Мастер и Маргарита", "Серова Кира"))
        self.assertEqual("https://akniga.org/uploads/media/topic/a/preview/1_252x350crop.jpg", pick_edition(items, "Булгаков Михаил", "Мастер и Маргарита"))

    def test_knigavsluh_items(self):
        self.assertEqual(
            [("https://data.knigavsluh.ru/covers/audiobooks/22966/f1.png?width=400&height=400", "Мастер и Маргарита (Аудиоспектакль)", "Михаил Булгаков", "")],
            knigavsluh_items(KNIGAVSLUH),
        )
        self.assertEqual([], knigavsluh_items(""))


class LibraudioTest(unittest.TestCase):
    def test_audio_cover_first_then_book_cover(self):
        finder = CoverFinder()
        search = {"items": [{"bookId": "b1"}]}
        batch = [{"title": "Мастер и Маргарита", "author": "Михаил Булгаков", "audioCoverUrl": "books/audio-covers/b1", "coverUrl": "books/covers/b1"}]
        finder._json = lambda url: search if "/search?" in url else batch
        live = {"https://s3-eu.libraudio.com/libraudio-media/books/covers/b1/full.jpg"}
        finder.is_image = lambda url: url in live
        self.assertEqual("https://s3-eu.libraudio.com/libraudio-media/books/covers/b1/full.jpg", finder.libraudio("Булгаков Михаил", "Мастер и Маргарита"))
        live.add("https://s3-eu.libraudio.com/libraudio-media/books/audio-covers/b1/full.jpg")
        self.assertEqual("https://s3-eu.libraudio.com/libraudio-media/books/audio-covers/b1/full.jpg", finder.libraudio("Булгаков Михаил", "Мастер и Маргарита"))
        self.assertIsNone(finder.libraudio("Лукьяненко Сергей", "Мастер и Маргарита"))


class MatchTest(unittest.TestCase):
    def test_title_words_and_yo(self):
        self.assertTrue(titles_match("Пикник на обочине", "Пикник на обочине (роман)"))
        self.assertTrue(titles_match("Ёлка", "елка"))
        self.assertFalse(titles_match("Пикник на обочине", "Трудно быть богом"))
        self.assertFalse(titles_match("", "что угодно"))

    def test_another_book_of_the_series_is_not_a_match(self):
        self.assertFalse(titles_match("Метро 2033", "Метро 2033: Последнее убежище"))
        self.assertFalse(titles_match("Ревизор: Возвращение в СССР 64", "Ревизор: возвращение в СССР"))
        self.assertFalse(titles_match("Ревизор: возвращение в СССР 66", "Ревизор: возвращение в СССР 6"))
        self.assertTrue(titles_match("Ревизор: возвращение в СССР 6", "Ревизор. Возвращение в СССР 6"))
        self.assertTrue(titles_match("Стратег из ниоткуда 1", "Стратег из ниоткуда"))
        self.assertTrue(titles_match("Небесное воинство 2", "Небесное воинство 02"))
        self.assertFalse(titles_match("Стратег из ниоткуда 2", "Стратег из ниоткуда"))

    def test_series_title_variants(self):
        raw = "Лукьяненко Сергей - Небесное воинство 02, Девятый [Радциг Кирилл, 2026, 128 kbps, MP3]"
        self.assertEqual(
            [raw,
             "Лукьяненко Сергей - Девятый [Радциг Кирилл, 2026, 128 kbps, MP3]",
             "Лукьяненко Сергей - Небесное воинство 2 [Радциг Кирилл, 2026, 128 kbps, MP3]"],
            raw_variants(raw),
        )
        self.assertEqual(["Булгаков - Мастер и Маргарита [X, MP3]"], raw_variants("Булгаков - Мастер и Маргарита [X, MP3]"))
        self.assertIn("Первухин Андрей - Чужак 1 [Андрианов, 2026, MP3]", raw_variants("Первухин Андрей - Чужак 1, Книга 1. Чужак [Андрианов, 2026, MP3]"))
        self.assertTrue(titles_match("Мастер и Маргарита", "Мастер и Маргарита (Аудиоспектакль)"))
        self.assertTrue(titles_match("Мастер и Маргарита", "Михаил Булгаков. Мастер и Маргарита", "Булгаков Михаил"))

    def test_author_surname(self):
        self.assertTrue(author_matches("Глуховский Дмитрий", "Дмитрий Глуховский"))
        self.assertFalse(author_matches("Глуховский Дмитрий", "Сергей Лукьяненко"))
        self.assertTrue(author_matches("", "кто угодно"))


class FindTest(unittest.TestCase):
    def finder(self, live, fantlab=None, itunes=None, openlibrary=None, deezer=None, knigavuhe=None):
        finder = CoverFinder()
        finder.is_image = lambda url: url in live
        finder.knigavuhe = lambda author, title, narrator="": knigavuhe
        finder.akniga = lambda author, title, narrator="": None
        finder.knigavsluh = lambda author, title, narrator="": None
        finder.libraudio = lambda author, title, narrator="": None
        finder.fantlab = lambda author, title: fantlab
        finder.itunes = lambda author, title: itunes
        finder.deezer = lambda author, title: deezer
        finder.openlibrary = lambda author, title: openlibrary
        return finder

    def test_live_poster_wins(self):
        finder = self.finder({"https://p/1.jpg"}, fantlab="https://f/1")
        self.assertEqual(("https://p/1.jpg", "rutracker"), finder.find("А - Б", "https://p/1.jpg"))

    def test_dead_poster_falls_through_in_priority_order(self):
        finder = self.finder({"https://f/1.jpg", "https://o/1.jpg"}, itunes="https://i/dead", fantlab="https://f/1.jpg", openlibrary="https://o/1.jpg")
        self.assertEqual(("https://f/1.jpg", "fantlab"), finder.find("А - Б", "https://p/dead.jpg"))

    def test_audiobook_sources_come_before_print_editions(self):
        finder = self.finder({"https://d/1.jpg", "https://f/1.jpg"}, deezer="https://d/1.jpg", fantlab="https://f/1.jpg")
        self.assertEqual(("https://d/1.jpg", "deezer"), finder.find("А - Б", None))

    def test_knigavuhe_reading_comes_right_after_the_poster(self):
        finder = self.finder({"https://k/1.jpg", "https://i/1.jpg"}, knigavuhe="https://k/1.jpg", itunes="https://i/1.jpg")
        self.assertEqual(("https://k/1.jpg", "knigavuhe"), finder.find("А - Б [Чтец, 2020]", "https://p/dead.jpg"))

    def test_nothing_found(self):
        self.assertEqual((None, None), self.finder(set()).find("А - Б", None))


if __name__ == "__main__":
    unittest.main()


class ThrottleTest(unittest.TestCase):
    def _error(self, code, **headers):
        msg = email.message.Message()
        for k, v in headers.items():
            msg[k.replace("_", "-")] = v
        return urllib.error.HTTPError("https://h.example/x", code, "x", msg, None)

    def test_throttled_host_is_not_contacted_again(self):
        finder = CoverFinder(min_interval=0)
        with mock.patch("urllib.request.urlopen", side_effect=self._error(429)) as urlopen:
            self.assertIsNone(finder._json("https://h.example/a"))
            self.assertIsNone(finder._json("https://h.example/b"))
            self.assertEqual(1, urlopen.call_count)
            self.assertEqual("", finder._text("https://other.example/a"))
            self.assertEqual(2, urlopen.call_count)

    def test_plain_not_found_does_not_pause(self):
        finder = CoverFinder(min_interval=0)
        with mock.patch("urllib.request.urlopen", side_effect=self._error(404)) as urlopen:
            finder._json("https://h.example/a")
            finder._json("https://h.example/b")
            self.assertEqual(2, urlopen.call_count)

    def test_cloudflare_challenge_pauses(self):
        finder = CoverFinder(min_interval=0)
        with mock.patch("urllib.request.urlopen", side_effect=self._error(403, cf_mitigated="challenge")) as urlopen:
            finder._json("https://h.example/a")
            finder._json("https://h.example/b")
            self.assertEqual(1, urlopen.call_count)
