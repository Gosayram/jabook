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

package com.jabook.app.jabook.compose.data.local.entity

import androidx.annotation.Keep
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.jabook.app.jabook.compose.data.remote.model.SearchResult

/**
 * Normalized entity for storing topic (audiobook) information.
 * Acts as the single source of truth for topic details.
 *
 * torrentUrl and coverUrl are NOT stored during indexing to reduce index size.
 * magnetUrl IS stored — it's short and enables offline "found → download" without site visit.
 * These fields are retrieved in real-time when opening a topic via getTopicDetails().
 *
 * Fields stored in index (for search):
 * - topicId, title, author, category (required for search)
 * - size, seeders, leechers (for filtering and sorting)
 * - magnetUrl (short hash+trackers string, enables offline flow)
 *
 * Fields NOT stored (retrieved on-demand):
 * - torrentUrl, coverUrl (retrieved via getTopicDetails())
 */
@Keep
@Entity(
    tableName = "cached_topics",
    indices = [
        androidx.room.Index(value = ["title"]), // For fast title search
        androidx.room.Index(value = ["author"]), // For fast author search
        androidx.room.Index(value = ["timestamp"]), // For sorting by date
        androidx.room.Index(value = ["seeders"]), // For sorting by popularity
        androidx.room.Index(value = ["last_updated"]), // For getTopicsNeedingUpdate()
    ],
)
public data class CachedTopicEntity(
    @PrimaryKey
    @ColumnInfo(name = "topic_id")
    val topicId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "author")
    val author: String,
    @ColumnInfo(name = "category")
    val category: String,
    @ColumnInfo(name = "size")
    val size: String,
    @ColumnInfo(name = "seeders")
    val seeders: Int,
    @ColumnInfo(name = "leechers")
    val leechers: Int,
    // These fields are kept for backward compatibility but NOT filled during indexing
    // They are retrieved on-demand via getTopicDetails() when needed
    @ColumnInfo(name = "magnet_url")
    val magnetUrl: String? = null,
    @ColumnInfo(name = "torrent_url")
    val torrentUrl: String? = null,
    @ColumnInfo(name = "cover_url")
    val coverUrl: String? = null,
    @ColumnInfo(name = "timestamp")
    val timestamp: Long = System.currentTimeMillis(),
    /**
     * Topic release/registration date in epoch millis, parsed from the tracker
     * listing at index time. Null for rows indexed before v38 — readers fall
     * back to [timestamp] via COALESCE.
     */
    @ColumnInfo(name = "topic_date")
    val topicDate: Long? = null,
    @ColumnInfo(name = "last_updated")
    val lastUpdated: Long = System.currentTimeMillis(), // When this record was last updated
    @ColumnInfo(name = "index_version")
    val indexVersion: Int = 1, // Version of index when this was indexed
    /** Short plain-text release description from the index snapshot (RuTracker XML dump); null when unknown. */
    @ColumnInfo(name = "description")
    val description: String? = null,
    /** Narrator of this reading, validated by the index builder (post field or a catalog page of the same reading). */
    @ColumnInfo(name = "narrator")
    val narrator: String? = null,
    /** Running time "H:MM:SS" from the index; null when unknown. */
    @ColumnInfo(name = "duration")
    val duration: String? = null,
    /** Release year from the index; null when unknown. */
    @ColumnInfo(name = "release_year")
    val releaseYear: String? = null,
    /** Genres from the index, comma-separated; null when unknown. */
    @ColumnInfo(name = "genre")
    val genre: String? = null,
)

/**
 * Maps SearchResult to CachedTopicEntity for index persistence.
 *
 * Note: torrentUrl and coverUrl are NOT saved during indexing
 * to minimize DB size. Retrieve these on-demand via getTopicDetails().
 * magnetUrl IS saved — it's short (hash + trackers) and enables
 * fully offline "found → started download" without visiting the site.
 *
 * @param indexVersion Schema version of this indexed record
 * @param registeredAtEpochSec Topic registration date in epoch seconds (from
 *   the listing row); stored as millis in [CachedTopicEntity.topicDate]
 */
public fun SearchResult.toCachedTopicEntity(
    indexVersion: Int = 1,
    registeredAtEpochSec: Long? = null,
): CachedTopicEntity {
    val now = System.currentTimeMillis()
    return CachedTopicEntity(
        topicId = topicId,
        title = title,
        author = author,
        category = category.ifBlank { "Аудиокниги" }, // Fallback for blank category during indexing
        size = size,
        seeders = seeders,
        leechers = leechers,
        magnetUrl = magnetUrl,
        torrentUrl = null,
        coverUrl = null,
        timestamp = now,
        topicDate = registeredAtEpochSec?.times(1000),
        lastUpdated = now,
        indexVersion = indexVersion,
    )
}

/**
 * Maps CachedTopicEntity back to domain SearchResult.
 *
 * Note: magnetUrl is available from index. torrentUrl and coverUrl will be null.
 * These should be retrieved on-demand via getTopicDetails() when needed.
 */
public fun CachedTopicEntity.toSearchResult(): SearchResult =
    SearchResult(
        topicId = topicId,
        title = title,
        author = author,
        category = category,
        size = size,
        seeders = seeders,
        leechers = leechers,
        // These fields are null from index - retrieve via getTopicDetails() when needed
        magnetUrl = magnetUrl,
        torrentUrl = torrentUrl ?: "", // SearchResult requires non-null, use empty string if null
        coverUrl = coverUrl,
        registeredAtEpochSec = topicDate?.div(1000),
    )
