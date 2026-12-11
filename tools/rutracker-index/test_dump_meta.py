"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import io
import lzma
import tempfile
import unittest

from dump_meta import find_dump_hash, parse_dump, poster_url, read_dump, short_description

DUMP = """<?xml version="1.0" encoding="UTF-8"?>
<torrents>
<torrent id="16095" registred_at="2017.05.17 22:37:40" unixts="1495055860" size="371646286">
 <title>  Булгаков М. - Мастер и Маргарита [Литвинов И., 2005, 128 kbps, MP3]  </title>
 <torrent hash="007A2C2A0CBC0F406B2CE97E464227BE1FCF2727" tracker_id="3"/>
 <forum id="2387">Российская фантастика</forum>
 <content>[img=right]http://i.fastpic.org/big/2017/0517/aa/poster.jpg[/img]
[b]Автор[/b]: Булгаков М. &amp; Ко
[spoiler="Содержание"]Глава 1. Никогда не разговаривайте с неизвестными[/spoiler]
Роман о дьяволе, посетившем Москву.</content>
 <dir name="Master"><file size="1" name="01.mp3"/></dir>
</torrent>
<torrent id="200" registred_at="2020.01.01 10:00:00" unixts="1577872800" size="1">
 <title>Фильм</title>
 <torrent hash="BBBB1234567890ABCDEFABCDEFABCDEFABCDEF11" tracker_id="3"/>
 <forum id="99">Кино</forum>
 <content>[img]https://example.org/film.jpg[/img]</content>
</torrent>
<torrent id="300" registred_at="2021.01.01 10:00:00" unixts="1609495200" size="1">
 <title>Без постера</title>
 <torrent hash="CCCC1234567890ABCDEFABCDEFABCDEFABCDEF22" tracker_id="3"/>
 <forum id="2387">Российская фантастика</forum>
 <content></content>
</torrent>
</torrents>
"""


class PosterUrlTest(unittest.TestCase):
    def test_first_image_is_the_poster_and_upgraded_to_https(self):
        content = "[img=right]http://i.fastpic.org/big/p.jpg[/img] text [img]https://x.org/screen.png[/img]"
        self.assertEqual("https://i.fastpic.org/big/p.jpg", poster_url(content))

    def test_forum_chrome_is_skipped(self):
        content = "[img]https://static.t-ru.org/smiles/ok.gif[/img][img]https://h.org/userbar.png[/img][img]https://h.org/cover.jpg[/img]"
        self.assertEqual("https://h.org/cover.jpg", poster_url(content))

    def test_no_image_or_bad_markup(self):
        self.assertIsNone(poster_url(""))
        self.assertIsNone(poster_url("[img]javascript:alert(1)[/img]"))
        self.assertIsNone(poster_url("[img]not a url[/img]"))

    def test_entities_in_url_are_decoded(self):
        self.assertEqual("https://h.org/c.jpg?a=1&b=2", poster_url("[img]https://h.org/c.jpg?a=1&amp;b=2[/img]"))


class DescriptionTest(unittest.TestCase):
    def test_bbcode_images_and_spoilers_are_dropped(self):
        text = short_description("[img]https://h.org/c.jpg[/img][b]Автор[/b]: X [spoiler]секрет[/spoiler] Сюжет.")
        self.assertEqual("Автор: X Сюжет.", text)

    def test_long_text_is_cut_at_a_word(self):
        text = short_description("слово " * 200, limit=50)
        self.assertLessEqual(len(text), 51)
        self.assertTrue(text.endswith("слово…"))


class ParseDumpTest(unittest.TestCase):
    def test_only_wanted_forums_with_titles(self):
        meta = parse_dump(io.BytesIO(DUMP.encode()), ["2387"])
        self.assertEqual({"16095", "300"}, set(meta))
        title, poster, description = meta["16095"]
        self.assertEqual("Булгаков М. - Мастер и Маргарита [Литвинов И., 2005, 128 kbps, MP3]", title)
        self.assertEqual("https://i.fastpic.org/big/2017/0517/aa/poster.jpg", poster)
        self.assertIn("Булгаков М. & Ко", description)
        self.assertNotIn("Глава 1", description)
        self.assertEqual(("Без постера", None, ""), meta["300"])

    def test_reads_xz(self):
        with tempfile.NamedTemporaryFile(suffix=".xml.xz") as f:
            f.write(lzma.compress(DUMP.encode()))
            f.flush()
            self.assertEqual({"200"}, set(read_dump(f.name, ["99"])))


class DumpHashTest(unittest.TestCase):
    def test_hash_of_the_dump_topic(self):
        data = {"format": {"topic_id": ["tor_status", "reg_time", "info_hash"]}, "result": {"5591249": [2, 1795866000, "65F3"]}}
        self.assertEqual(("65F3", 1795866000), find_dump_hash(lambda path: data))
        self.assertEqual((None, 0), find_dump_hash(lambda path: {"format": data["format"], "result": {}}))


if __name__ == "__main__":
    unittest.main()
