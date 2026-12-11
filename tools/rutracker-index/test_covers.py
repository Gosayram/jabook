"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import unittest

from covers import CoverFinder, author_matches, knigavuhe_items, narrator_of, split_title, titles_match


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


class MatchTest(unittest.TestCase):
    def test_title_words_and_yo(self):
        self.assertTrue(titles_match("Пикник на обочине", "Пикник на обочине. Роман"))
        self.assertTrue(titles_match("Ёлка", "елка"))
        self.assertFalse(titles_match("Пикник на обочине", "Трудно быть богом"))
        self.assertFalse(titles_match("", "что угодно"))

    def test_author_surname(self):
        self.assertTrue(author_matches("Глуховский Дмитрий", "Дмитрий Глуховский"))
        self.assertFalse(author_matches("Глуховский Дмитрий", "Сергей Лукьяненко"))
        self.assertTrue(author_matches("", "кто угодно"))


class FindTest(unittest.TestCase):
    def finder(self, live, fantlab=None, itunes=None, openlibrary=None, deezer=None, knigavuhe=None):
        finder = CoverFinder()
        finder.is_image = lambda url: url in live
        finder.knigavuhe = lambda author, title, narrator="": knigavuhe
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
