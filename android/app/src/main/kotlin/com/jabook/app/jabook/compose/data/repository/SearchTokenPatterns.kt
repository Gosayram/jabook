// Copyright 2026 Jabook Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.jabook.app.jabook.compose.data.repository

/**
 * LIKE patterns for one search word in the offline index. SQLite's LIKE ignores case for Latin letters only, so a
 * Russian word is also tried lowercase and capitalized ("лукьяненко" finds "Лукьяненко"); a Latin word is also tried
 * transliterated into Russian, since index titles are in Russian ("Lukyanenko" finds "Лукьяненко").
 */
internal object SearchTokenPatterns {
    /** Escaped `%…%` patterns for [token] (use with `LIKE ? ESCAPE '\'`), distinct, the typed form first. */
    fun of(token: String): List<String> {
        val forms = caseForms(token).map { "%${escapeLike(it)}%" }
        val translit = if (LATIN_WORD.matches(token)) caseForms(transliterate(token.lowercase())).map { "%$it%" } else emptyList()
        return (forms + translit).distinct()
    }

    /** Escapes LIKE wildcards so a token like "100%" doesn't match everything. */
    fun escapeLike(token: String): String = token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun caseForms(word: String): List<String> {
        val lower = word.lowercase()
        return listOf(word, lower, lower.replaceFirstChar { it.uppercaseChar() })
    }

    /**
     * Latin → Cyrillic for author names and titles. Where Russian spelling has a letter the Latin one drops (the soft
     * sign in "Lukyanenko" → "Лукьяненко", "-ий" in "Dostoevsky") the result holds a `%`, so either spelling matches.
     * The output has only Cyrillic letters and `%`, so it needs no LIKE escaping.
     */
    internal fun transliterate(lower: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < lower.length) {
            val match = DIGRAPHS.firstOrNull { lower.startsWith(it.first, i) }
            if (match != null) {
                val (latin, cyrillic) = match
                // "kya", "mya": a consonant before ya/yu/ye usually has a soft sign in between.
                val softened = latin.startsWith("y") && i > 0 && lower[i - 1] in CONSONANTS
                out.append(if (softened) "%$cyrillic" else cyrillic)
                i += latin.length
                continue
            }
            val c = lower[i]
            val atEnd = i == lower.length - 1
            when {
                // Word-final y: "-ой/-ей" after a vowel (Tolstoy, Sergey), "-ий/-ый" after a consonant (Dostoevsky).
                c == 'y' && atEnd -> out.append(if (i > 0 && lower[i - 1] in VOWELS) "й" else "%й")
                else -> out.append(SINGLE[c] ?: c)
            }
            i++
        }
        return out.toString()
    }

    private val LATIN_WORD = Regex("[A-Za-z]{3,}")
    private const val VOWELS = "aeiouy"
    private const val CONSONANTS = "bcdfghjklmnpqrstvwxz"

    /** Longest first, so "shch" wins over "sh". */
    private val DIGRAPHS =
        listOf(
            "shch" to "щ",
            "sch" to "щ",
            "zh" to "ж",
            "kh" to "х",
            "ch" to "ч",
            "sh" to "ш",
            "ts" to "ц",
            "tz" to "ц",
            "yu" to "ю",
            "ya" to "я",
            "ye" to "е",
            // Titles write ё and е alike (Фёдор / Федор).
            "yo" to "%",
            "ju" to "ю",
            "ja" to "я",
        )

    private val SINGLE =
        mapOf(
            'a' to "а",
            'b' to "б",
            'c' to "к",
            'd' to "д",
            'e' to "е",
            'f' to "ф",
            'g' to "г",
            'h' to "х",
            'i' to "и",
            'j' to "й",
            'k' to "к",
            'l' to "л",
            'm' to "м",
            'n' to "н",
            'o' to "о",
            'p' to "п",
            'q' to "к",
            'r' to "р",
            's' to "с",
            't' to "т",
            'u' to "у",
            'v' to "в",
            'w' to "в",
            'x' to "кс",
            'y' to "ы",
            'z' to "з",
        )
}
