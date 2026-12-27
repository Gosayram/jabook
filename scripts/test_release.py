import unittest

import release

DOC = """# Changelog

## [Unreleased]

### Added

- новый плеер;

### Known issues

- нет обложек;

### Fixed

- вылет при запуске;

## [1.3.0] - 2026-12-12

### Changed

- Bump something

[Unreleased]: https://github.com/Gosayram/jabook/compare/1.3.0...HEAD
[1.3.0]: https://github.com/Gosayram/jabook/compare/1.2.6...1.3.0
"""


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        self.ready = release.prepared(DOC, "1.4.0", "2026-12-27", "1.3.0")

    def test_next_version(self):
        self.assertEqual(release.next_version("1.4.0", "1.3.0"), "1.4.0")
        self.assertEqual(release.next_version("1.4.0", "1.4.0"), "1.4.1")
        self.assertEqual(release.next_version("1.9.0", "1.10.0"), "1.10.1")

    def test_prepare_moves_unreleased(self):
        self.assertEqual(release.problems(DOC), [])
        self.assertEqual(release.problems(self.ready, "1.4.0"), [])
        self.assertEqual(release.section(self.ready, "Unreleased")[2], "")
        self.assertIn("compare/1.4.0...HEAD", self.ready)
        self.assertIn("[1.4.0]: https://github.com/Gosayram/jabook/compare/1.3.0...1.4.0", self.ready)
        self.assertIn("- Bump something", self.ready)

    def test_prepare_again_adds_lines_and_changes_nothing_else(self):
        self.assertEqual(release.prepared(self.ready, "1.4.0", "2026-12-27", "1.3.0"), self.ready)
        more = self.ready.replace("## [Unreleased]\n", "## [Unreleased]\n\n### Fixed\n\n- ещё одно;\n")
        self.assertTrue(release.problems(more, "1.4.0"))
        body = release.section(release.prepared(more, "1.4.0", "2026-12-28", "1.3.0"), "1.4.0")[2]
        self.assertIn("- вылет при запуске;\n- ещё одно;", body)

    def test_not_ready(self):
        self.assertTrue(release.problems(DOC, "1.4.0"))
        for old, new in (
            ("- новый плеер;", "- новый плеер"),
            ("- новый плеер;", "- Bump media3 до 1.12;"),
            ("- новый плеер;", "- new player;"),
            ("- новый плеер;", "- новый плеер;\n  и ещё строка"),
            ("- новый плеер;", ""),
            ("### Added", "### Features"),
            ("2026-12-27", "27.12.2026"),
            ("[1.4.0]: http", "[1.4.x]: http"),
        ):
            self.assertTrue(release.problems(self.ready.replace(old, new), "1.4.0"), new)

    def test_4pda(self):
        post = release.post_4pda(self.ready, "1.4.0", "11")
        self.assertTrue(post.startswith("Тип: Release\nВерсия: 1.4.0\nКраткое описание: от 27.12.2026 (Android 11+)\n\nфичи:\n- новый плеер;"))
        self.assertLess(post.index("исправлено:"), post.index("баги:"))
        self.assertNotIn("#", post)


if __name__ == "__main__":
    unittest.main()
