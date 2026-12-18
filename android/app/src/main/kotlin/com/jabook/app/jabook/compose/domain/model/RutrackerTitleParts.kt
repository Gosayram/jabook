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

package com.jabook.app.jabook.compose.domain.model

/**
 * A RuTracker audiobook topic title split for display. RuTracker titles follow
 * `Author - Title [Narrator, Year, Bitrate, Format]`.
 *
 * @property author Part before the first " - " / " – " / " — ", if any
 * @property title The book title alone
 * @property details Bracket block items without the container format (e.g. "Иван Литвинов", "2008", "160 kbps")
 */
public data class RutrackerTitleParts(
    val author: String?,
    val title: String,
    val details: List<String>,
) {
    public companion object {
        private val TRAILING_BLOCK = Regex("""\s*\[([^\[\]]*)]\s*$""")
        private val LEGACY_TAIL = Regex(""",\s*((?:19|20)\d{2}(?:\s*г\.?)?(?:\s*,[^\[\]]*)?)$""")
        private val AUTHOR_SEPARATOR = Regex("""\s+[-–—]\s+""")
        private val FORMAT_TOKEN = Regex("""^(mp3|m4b|m4a|aac|flac|ogg|opus|wma|wav)$""", RegexOption.IGNORE_CASE)

        /** "Series 66, Series 66" (series name equal to the book name on RuTracker) → "Series 66". */
        internal fun collapseRepeat(title: String): String {
            val halves = title.split(", ")
            return if (halves.size == 2 && halves[0].isNotBlank() && halves[0].equals(halves[1], ignoreCase = true)) halves[0] else title
        }

        /**
         * Splits [raw]; titles without the bracket block come back whole in [title].
         *
         * @param knownAuthor the topic's author when [raw] may already have it stripped (search results). The head is
         *   then split only if its first part IS that author: "Снайпер 1, Снайпер. Призрак Сталинграда – 1" has no
         *   author left, and splitting at its inner dash showed the book as "1".
         */
        public fun parse(
            raw: String,
            knownAuthor: String? = null,
        ): RutrackerTitleParts {
            val trimmed = raw.trim()
            // Index rows saved before brackets were kept: split at ", <year>" instead.
            val block = TRAILING_BLOCK.find(trimmed) ?: LEGACY_TAIL.find(trimmed)
            val head = if (block != null) trimmed.substring(0, block.range.first).trim() else trimmed
            val details =
                block
                    ?.groupValues
                    ?.get(1)
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() && !FORMAT_TOKEN.matches(it) }
                    .orEmpty()
            val separator =
                AUTHOR_SEPARATOR.find(head)?.takeIf { found ->
                    knownAuthor.isNullOrBlank() || head.substring(0, found.range.first).trim().equals(knownAuthor.trim(), ignoreCase = true)
                }
            return if (separator != null && separator.range.first > 0) {
                RutrackerTitleParts(
                    author = head.substring(0, separator.range.first).trim(),
                    title = collapseRepeat(head.substring(separator.range.last + 1).trim().ifEmpty { head }),
                    details = details,
                )
            } else {
                RutrackerTitleParts(author = null, title = collapseRepeat(head.ifEmpty { trimmed }), details = details)
            }
        }
    }
}
