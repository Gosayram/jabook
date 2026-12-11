"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import unittest

from covers import CoverFinder, author_matches, split_title, titles_match


class SplitTitleTest(unittest.TestCase):
    def test_rutracker_audiobook_title(self):
        raw = "Булгаков Михаил - Мастер и Маргарита [Литвинов Иван, 2005, 128 kbps, MP3]"
        self.assertEqual(("Булгаков Михаил", "Мастер и Маргарита"), split_title(raw))

    def test_translated_title_and_parentheses(self):
        raw = "Кинг Стивен - Оно / It (Иванов) [2019, MP3]"
        self.assertEqual(("Кинг Стивен", "Оно"), split_title(raw))

    def test_no_author_part(self):
        self.assertEqual(("", "Сборник рассказов"), split_title("Сборник рассказов [Разные, 2010, MP3]"))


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
    def finder(self, live, fantlab=None, itunes=None, openlibrary=None, deezer=None):
        finder = CoverFinder()
        finder.is_image = lambda url: url in live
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

    def test_nothing_found(self):
        self.assertEqual((None, None), self.finder(set()).find("А - Б", None))


if __name__ == "__main__":
    unittest.main()
