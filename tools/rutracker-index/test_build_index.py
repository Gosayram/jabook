"""Run: python3 -m unittest discover -s tools/rutracker-index"""

import io
import unittest
import urllib.error

from build_index import parse_feed, previous_unreachable, retry_wait, shrunk_too_much


def http_error(code, headers=None):
    # A body stream of its own: with fp=None, HTTPError opens a temp file and the test leaks it (ResourceWarning).
    return urllib.error.HTTPError("https://x", code, "msg", headers or {}, io.BytesIO())


class SafetyTest(unittest.TestCase):
    def test_partial_index_is_refused(self):
        self.assertTrue(shrunk_too_much(70_000, 104_000))
        self.assertFalse(shrunk_too_much(100_000, 104_000))
        self.assertFalse(shrunk_too_much(5, 0))  # first run: nothing to compare with

    def test_missing_previous_snapshot_is_a_first_run_but_errors_stop_the_run(self):
        self.assertFalse(previous_unreachable(http_error(404)))
        self.assertTrue(previous_unreachable(http_error(503)))
        self.assertTrue(previous_unreachable(TimeoutError()))

    def test_throttling_honours_retry_after(self):
        self.assertEqual(retry_wait(http_error(429, {"Retry-After": "42"}), 0), 42)
        self.assertEqual(retry_wait(http_error(429, {"Retry-After": "9999"}), 0), 300)
        self.assertGreaterEqual(retry_wait(TimeoutError(), 2), 20)


FEED = """<feed><entry>
  <title>Герко Гизум - Звезданутый Технарь: Начало (аудио) 8, Мальчик из Ямы 8: Отвал [Владимир Фомин, 2026, 128 kbps, MP3] [553.2 MB]</title>
  <link href="https://rutracker.org/forum/viewtopic.php?t=6950791"/>
  <link rel="enclosure" href="magnet:?xt=urn:btih:DCF3A944292800FD950245257FCC1E40792388A3&amp;tr=x"/>
</entry><entry><title>Автор - Книга &quot;Том 2&quot; [Чтец, 2026] [1,2 GB]</title>
  <link href="https://rutracker.org/forum/viewtopic.php?t=6950800"/></entry></feed>"""


class FeedTest(unittest.TestCase):
    def test_feed_titles_without_the_size_suffix(self):
        self.assertEqual(
            parse_feed(FEED),
            {
                "6950791": "Герко Гизум - Звезданутый Технарь: Начало (аудио) 8, Мальчик из Ямы 8: Отвал [Владимир Фомин, 2026, 128 kbps, MP3]",
                "6950800": 'Автор - Книга "Том 2" [Чтец, 2026]',
            },
        )


if __name__ == "__main__":
    unittest.main()
