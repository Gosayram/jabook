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

package com.jabook.app.jabook.compose.data.local.dao

import com.jabook.app.jabook.compose.domain.model.QualityFilter
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder

/** Shown title: the raw one is "Author - Title [...]", so without the cut "by title" would sort by author. */
private const val TITLE =
    "ltrim(CASE WHEN t.author != '' AND substr(t.title, 1, length(t.author)) = t.author " +
        "THEN substr(t.title, length(t.author) + 1) ELSE t.title END, ' -–—«\"([')"

/** Bytes of a stored size text ("1.5 GB", or "1,5 GB" when indexed under a decimal-comma locale). */
private const val SIZE =
    "CAST(replace(t.size, ',', '.') AS REAL) * CASE " +
        "WHEN t.size LIKE '%TB' THEN 1099511627776 WHEN t.size LIKE '%GB' THEN 1073741824 " +
        "WHEN t.size LIKE '%MB' THEN 1048576 WHEN t.size LIKE '%KB' THEN 1024 ELSE 1 END"

/** Lower-case title: "kb" of "128 kbps" is looked for in it. */
private const val LOWER_TITLE = "lower(t.title)"

/**
 * Bitrate from the title, like SearchViewModel.extractBitrate: up to 4 characters before "kbps"/"kbit"/"kb/s", lossless is
 * 320, unknown is 128.
 */
private const val BITRATE =
    "coalesce(nullif(CAST(ltrim(substr($LOWER_TITLE, max(instr($LOWER_TITLE, 'kb') - 4, 1), 4), ' ,.-–~([') AS INTEGER), 0), " +
        "CASE WHEN $LOWER_TITLE LIKE '%flac%' OR $LOWER_TITLE LIKE '%lossless%' OR $LOWER_TITLE LIKE '%alac%' " +
        "THEN 320 ELSE 128 END)"

/** Most seeded first: what "relevance" means where there is no query to match. */
internal const val POPULARITY_ORDER: String = "t.seeders DESC, t.timestamp DESC"

/**
 * ORDER BY terms for `cached_topics t`. Sorting in SQL covers the whole category, not only the pages loaded so far.
 * Topics without a publication date go last in both directions; topic_id keeps the pages stable.
 */
internal fun SearchSortOrder.toOrderBy(relevance: String = POPULARITY_ORDER): String =
    when (this) {
        SearchSortOrder.RELEVANCE -> relevance
        SearchSortOrder.DATE_DESC -> "t.topic_date IS NULL, t.topic_date DESC"
        SearchSortOrder.DATE_ASC -> "t.topic_date IS NULL, t.topic_date ASC"
        SearchSortOrder.SIZE_DESC -> "$SIZE DESC"
        SearchSortOrder.SIZE_ASC -> "$SIZE ASC"
        SearchSortOrder.SEEDERS_DESC -> "t.seeders DESC"
        SearchSortOrder.TITLE_ASC -> "$TITLE ASC"
        SearchSortOrder.TITLE_DESC -> "$TITLE DESC"
    } + ", t.topic_id"

/**
 * WHERE condition for `cached_topics t`, "1" without filters. Filtering in SQL finds matches in the whole index, not only
 * among the topics loaded so far. [SearchFilters.categories] is not covered: no screen sets it.
 */
internal fun SearchFilters.toWhere(): String =
    listOfNotNull(
        minSeeders?.let { "t.seeders >= $it" },
        minSize?.let { "$SIZE >= $it" },
        maxSize?.let { "$SIZE <= $it" },
        when (qualityFilter) {
            QualityFilter.ALL -> null
            QualityFilter.HIGH -> "$BITRATE >= 256"
            QualityFilter.STANDARD -> "$BITRATE >= 128"
            QualityFilter.LOW -> "$BITRATE < 128"
        },
    ).joinToString(" AND ").ifEmpty { "1" }
