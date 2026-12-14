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

package com.jabook.app.jabook.compose.core.util

import com.jabook.app.jabook.compose.domain.model.Chapter

// "Chapter 1", "Ch. 1", "Track 01", "Глава 1", "Гл.3 Начало": group 1 = number, group 2 = remainder.
private val GENERIC_CHAPTER_TITLE_PATTERN =
    Regex("""^(?:Chapter|Глава|Ch|Гл|Track|Трек|File|Audio)[ ._-]*(\d+)(.*)$""", RegexOption.IGNORE_CASE)

private val SCANNER_PLACEHOLDER = Regex("""Chapter (\d+)""")

private val AUDIO_EXTENSION = Regex("""\.(mp3|m4a|m4b|aac|ogg|opus|flac|wav|wma)$""", RegexOption.IGNORE_CASE)

// "01 - ", "001. ", "3) " in front of a real title.
private val LEADING_NUMBER = Regex("""^\d+\s*[-.):]*\s*""")

private val WORD = Regex("""\p{L}{3,}""")

// File-naming codes that are not a title on their own ("Track 05", "CD1 03", "disc2").
private val TECHNICAL_WORDS =
    setOf("track", "trk", "file", "audio", "disc", "disk", "side", "mp3", "трек", "диск", "cd")

public object ChapterUtils {
    // Regex patterns for extracting chapter numbers
    private val CHAPTER_NUMBER_PATTERNS =
        listOf(
            // Matches: "001", "01", "1" at start or after common separators
            Regex("""(?:^|[_\-\s.])(\d{1,4})(?:[_\-\s.]|$)"""),
            // Matches: "Chapter 01", "Глава 001", "Ch 1"
            Regex("""(?:chapter|глава|ch|гл)[_\-\s.]*(\d{1,4})""", RegexOption.IGNORE_CASE),
        )

    /**
     * Extract chapter number from filename.
     * Tries multiple patterns to find numbers in various formats.
     *
     * @param filename The chapter filename
     * @param fallbackIndex Fallback index if no number found
     * @return Extracted chapter number or fallbackIndex + 1
     */
    public fun extractChapterNumber(
        filename: String,
        fallbackIndex: Int,
    ): Int {
        for (pattern in CHAPTER_NUMBER_PATTERNS) {
            val match = pattern.find(filename)
            if (match != null) {
                val numberStr = match.groupValues.getOrNull(1)
                numberStr?.toIntOrNull()?.let { return it }
            }
        }
        return fallbackIndex + 1
    }

    /**
     * Human chapter title for every surface (player, lists, notification, Android Auto).
     * Real titles ("Пролог", "Глава 1. Начало", "Epilogue") are kept; numbering noise around them
     * ("01 - Пролог", "03_Epilogue.mp3") is dropped; file-name codes with no words
     * ("gl01-01", "Track 05", "CD1_03", "01") become "<prefix> <index + 1>".
     */
    public fun displayTitle(
        rawTitle: String?,
        index: Int,
        localizedPrefix: String,
        normalizeEnabled: Boolean = true,
    ): String {
        val raw = rawTitle?.trim().orEmpty()
        // The setting only controls rewriting of titles that carry words; a bare file code
        // ("gl01-01") is never useful, so it becomes "<prefix> N" either way.
        // "Chapter 7" alone is the scanner's own stand-in for an untitled file, not a title: always in the UI language
        // (with normalization off it showed as English "Chapter 1" in a Russian player).
        SCANNER_PLACEHOLDER.matchEntire(raw)?.let { return "$localizedPrefix ${it.groupValues[1].toInt()}" }
        if (!normalizeEnabled && raw.hasWords()) return raw
        val cleaned = raw.replace(AUDIO_EXTENSION, "").replace('_', ' ').trim()
        GENERIC_CHAPTER_TITLE_PATTERN.find(cleaned)?.let { match ->
            val suffix = match.groupValues[2].trim().trimStart('.', '-', ':', ' ')
            val numbered = "$localizedPrefix ${match.groupValues[1].toInt()}"
            return if (suffix.hasWords()) "$numbered. $suffix" else numbered
        }
        val withoutNumber = cleaned.replace(LEADING_NUMBER, "").trim()
        return if (withoutNumber.hasWords()) withoutNumber else "$localizedPrefix ${index + 1}"
    }

    // A "word": 3+ letters in a row that isn't a file-naming code (track, cd, disc, part…).
    private fun String.hasWords(): Boolean = WORD.findAll(this).any { it.value.lowercase() !in TECHNICAL_WORDS }

    public fun formatChapterName(
        chapter: Chapter,
        index: Int,
        localizedPrefix: String,
        normalizeEnabled: Boolean = true,
    ): String = displayTitle(chapter.title, index, localizedPrefix, normalizeEnabled)

    /**
     * Format chapter name with duration.
     *
     * @param chapter The chapter object
     * @param index Chapter index (0-based)
     * @param localizedPrefix Localized chapter prefix
     * @param normalizeEnabled Whether to normalize chapter names (default: true)
     * @return Formatted "Chapter N • HH:MM:SS" or "Original Title • HH:MM:SS"
     */
    public fun formatChapterWithDuration(
        chapter: Chapter,
        index: Int,
        localizedPrefix: String,
        normalizeEnabled: Boolean = true,
    ): String {
        val name = formatChapterName(chapter, index, localizedPrefix, normalizeEnabled)
        val duration = UiFormatters.formatDuration(chapter.duration.inWholeMilliseconds)
        return "$name • $duration"
    }
}
