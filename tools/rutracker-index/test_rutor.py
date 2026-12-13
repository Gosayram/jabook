"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import calendar
import unittest

import rutor

# Two real rows of https://rutor.info/browse/0/11/0/0 (2026-12-13): an e-book and an audiobook, with and without the
# comments column.
PAGE = """
<tr class="gai"><td>13&nbsp;Дек&nbsp;26</td><td colspan = "2"><a class="downgif" href="//d.rutor.info/download/1118781"><img src="//cdnbunny.org/i/d.gif" alt="D" /></a><a href="magnet:?xt=urn:btih:dae8aa033dec5c5f19f7dc6878ddd237f0fd185f&dn=rutor.info&tr=udp://opentor.net:6969"><img src="//cdnbunny.org/i/m.png" alt="M" /></a>
<a href="/torrent/1118781/zdorove-12-dekabr-2026-pdf">Здоровье №12 (Декабрь) (2026) PDF </a></td>
<td align="right">52.69&nbsp;MB</td><td align="center"><span class="green"><img src="//cdnbunny.org/t/arrowup.gif" alt="S" />&nbsp;14</span>&nbsp;<img src="//cdnbunny.org/t/arrowdown.gif" alt="L" /><span class="red">&nbsp;3</span></td></tr>
<tr class="tum"><td>12&nbsp;Дек&nbsp;26</td><td ><a class="downgif" href="//d.rutor.info/download/1118700"><img src="//cdnbunny.org/i/d.gif" alt="D" /></a><a href="magnet:?xt=urn:btih:3d8105777f169095bf918bf63b1da28529752606&dn=rutor.info"><img src="//cdnbunny.org/i/m.png" alt="M" /></a>
<a href="/torrent/1118700/arsenev-dersu-uzala-2022-mp3">Владимир Арсеньев - Дерсу Узала &amp; другое (2022) MP3 </a></td> <td align="right">1<img src="//cdnbunny.org/i/com.gif" alt="C" /></td>
<td align="right">1.5&nbsp;GB</td><td align="center"><span class="green"><img src="//cdnbunny.org/t/arrowup.gif" alt="S" />&nbsp;65</span>&nbsp;<img src="//cdnbunny.org/t/arrowdown.gif" alt="L" /><span class="red">&nbsp;18</span></td></tr>
<a href="/browse/1/11/0/0">2</a> <a href="/browse/553/11/0/0">554</a>
"""


class ParseTest(unittest.TestCase):
    def test_rows_and_page_count(self):
        rows, pages = rutor.parse_page(PAGE)
        self.assertEqual(pages, 554)
        self.assertEqual([r["id"] for r in rows], ["1118781", "1118700"])
        book = rows[1]
        self.assertEqual(book["title"], "Владимир Арсеньев - Дерсу Узала & другое (2022) MP3")
        self.assertEqual(book["hash"], "3D8105777F169095BF918BF63B1DA28529752606")
        self.assertEqual(book["size"], int(1.5 * (1 << 30)))
        self.assertEqual((book["seeders"], book["leechers"]), (65, 18))
        self.assertEqual(book["reg_time"], calendar.timegm((2026, 12, 12, 0, 0, 0)))

    def test_only_audio_is_kept(self):
        self.assertTrue(rutor.AUDIO.search("Автор - Книга (2022) MP3"))
        self.assertTrue(rutor.AUDIO.search("Автор - Книга [Аудиокнига] (2020)"))
        self.assertFalse(rutor.AUDIO.search("Серия - Детективы [429 книг] (1991-2004) FB2"))


class CrawlTest(unittest.TestCase):
    def test_first_run_reads_everything_and_keeps_audio_only(self):
        pages = []

        def fetch(url):
            pages.append(url)
            return PAGE

        rows, cursor, count = rutor.crawl(fetch, {}, 0, now=1000, sleep=lambda _s: None)
        self.assertEqual(count, 554)
        self.assertEqual(len(pages), 554)
        self.assertEqual(list(rows), ["1118700"])
        self.assertEqual(rutor.snapshot_rows(rows)[0][:2], ["r1118700", "r11"])

    def test_later_runs_read_new_pages_and_a_rotating_block(self):
        self.assertEqual(rutor.pages_to_read(554, 100, full=False)[:6], [0, 1, 2, 3, 4, 100])
        self.assertEqual(len(rutor.pages_to_read(554, 100, full=False)), rutor.NEW_PAGES + rutor.ROTATE_PAGES)
        # A block near the end wraps to the first pages; the newest ones are then read once, not twice.
        wrapped = rutor.pages_to_read(554, 540, full=False)
        self.assertEqual(len(wrapped), len(set(wrapped)))
        self.assertIn(553, wrapped)
        self.assertIn(35, wrapped)

    def test_a_failed_crawl_keeps_old_rows_and_the_cursor(self):
        old = {"1": {"id": "1", "seen": 0}}

        def fetch(url):
            if url.endswith("/0/11/0/0"):
                return PAGE
            raise OSError("throttled")

        rows, cursor, _ = rutor.crawl(fetch, old, 7, now=10**9, sleep=lambda _s: None)
        self.assertIn("1", rows)  # not expired: the crawl did not finish
        self.assertEqual(cursor, 7)

    def test_unseen_rows_expire_after_a_complete_crawl(self):
        old = {"1": {"id": "1", "seen": 0}}
        rows, _, _ = rutor.crawl(lambda url: PAGE, old, 0, now=10**9, sleep=lambda _s: None)
        self.assertNotIn("1", rows)

    def test_state_round_trip(self):
        rows, _, _ = rutor.crawl(lambda url: PAGE, {}, 0, now=5, sleep=lambda _s: None)
        import gzip

        data = gzip.compress("".join("\t".join(map(str, r)) + "\n" for r in rutor.state_rows(rows)).encode())
        self.assertEqual(rutor.load_state(data), rows)


if __name__ == "__main__":
    unittest.main()
