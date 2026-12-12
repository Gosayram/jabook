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

package com.jabook.app.jabook.compose.data.remote.cover

/**
 * Accuracy guard for remote cover lookup: decides whether a search-result
 * candidate is close enough to the queried book to take its cover.
 *
 * Pure logic — no I/O — so false positives must be impossible here.
 */
public object CoverMatchPolicy {
    private val COMMON_TITLE_SUFFIXES = listOf("аудиокнига", "audiobook", "книга", "book")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s]")
    private val SPACES = Regex("\\s+")
    private val NUMBER = Regex("\\d+")

    private const val TITLE_WEIGHT = 0.5f
    private const val AUTHOR_WEIGHT = 0.5f
    private const val PARTIAL_SURNAME_MATCH = 0.5f

    /**
     * @param candidateTitle title from the search result (may be null)
     * @param candidateAuthors authors from the search result (may be empty)
     * @param queryTitle local book title
     * @param queryAuthor local book author
     * @return match strength in 0..1, where 0 means "reject outright".
     */
    public fun score(
        candidateTitle: String?,
        candidateAuthors: List<String>,
        queryTitle: String,
        queryAuthor: String,
    ): Float {
        val query = normalize(queryTitle)
        val candidate = normalize(candidateTitle)
        if (query.length <= 3 || candidate.length <= 3) return 0f
        if (!candidate.contains(query) && !query.contains(candidate)) return 0f
        // Volume numbers must agree: "Ревизор 64" is neither "Ревизор" (book 1) nor "Ревизор 6".
        if (NUMBER.findAll(query).map { it.value }.toSet() != NUMBER.findAll(candidate).map { it.value }.toSet()) return 0f
        val titleSimilarity =
            minOf(query.length, candidate.length).toFloat() / maxOf(query.length, candidate.length)

        val queryAuthorNorm = normalize(queryAuthor)
        val candidateAuthorsNorm = candidateAuthors.map(::normalize).filter(String::isNotEmpty)
        if (queryAuthorNorm.isEmpty() || candidateAuthorsNorm.isEmpty()) {
            // No author to compare: title evidence alone, capped below confident.
            return TITLE_WEIGHT * titleSimilarity
        }

        val authorSimilarity = candidateAuthorsNorm.maxOf { surnameSimilarity(it, queryAuthorNorm) }
        // Both author sets are known and share no surname: a title hit alone is not
        // evidence — same title by a different author is a classic false positive.
        if (authorSimilarity == 0f) return 0f
        return TITLE_WEIGHT * titleSimilarity + AUTHOR_WEIGHT * authorSimilarity
    }

    /**
     * @return true when [score] clears the acceptance threshold.
     */
    public fun isAcceptable(
        candidateTitle: String?,
        candidateAuthors: List<String>,
        queryTitle: String,
        queryAuthor: String,
    ): Boolean = score(candidateTitle, candidateAuthors, queryTitle, queryAuthor) > REJECT_THRESHOLD

    /** 1.0 when the names agree word for word (any order), 0.5 on a partial surname overlap, 0 on none. */
    private fun surnameSimilarity(
        author: String,
        queryAuthor: String,
    ): Float {
        // Name words of 3+ letters, in any order: RuTracker writes "Surname Name" or "Шэн Л. Дж." (last word an
        // initial), catalogs often "Name Surname"; comparing only the last word missed both.
        val queryWords = queryAuthor.split(' ').filter { it.length > 2 }
        val authorWords = author.split(' ').filter { it.length > 2 }
        if (queryWords.isEmpty() || authorWords.isEmpty()) return 0f
        val shorter = if (queryWords.size <= authorWords.size) queryWords else authorWords
        val longer = if (shorter === queryWords) authorWords else queryWords
        val unmatched = shorter.filterNot { it in longer }
        if (unmatched.isEmpty()) return 1f
        // The rest only as spelling variants ("Дойль"/"Дойл"): a shared first name alone is two different people
        // ("Михаил Булгаков" / "Михаил Атаманов"), which the old substring check accepted.
        val variantsOnly = unmatched.all { word -> longer.any { other -> isSpellingVariant(word, other) } }
        return if (variantsOnly) PARTIAL_SURNAME_MATCH else 0f
    }

    private fun isSpellingVariant(
        a: String,
        b: String,
    ): Boolean {
        if (minOf(a.length, b.length) < MIN_VARIANT_LENGTH) return false
        if (a.contains(b) || b.contains(a)) return true
        val common = a.zip(b).takeWhile { (x, y) -> x == y }.size
        return common >= maxOf(a.length, b.length) - 2
    }

    /** Lowercase, punctuation to spaces, collapsed spaces, a trailing "аудиокнига"/"book" dropped. */
    internal fun normalize(raw: String?): String {
        var value = (raw ?: "").lowercase().trim()
        value = SPACES.replace(NON_WORD.replace(value, " "), " ").trim()
        for (suffix in COMMON_TITLE_SUFFIXES) {
            if (value.endsWith(" $suffix")) value = value.removeSuffix(" $suffix").trim()
        }
        return value
    }

    private const val REJECT_THRESHOLD = 0.35f
    private const val MIN_VARIANT_LENGTH = 4
}
