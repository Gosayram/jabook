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

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import androidx.room.Upsert
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import com.jabook.app.jabook.compose.data.local.entity.SearchQueryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

@Dao
public interface OfflineSearchDao {
    /**
     * Insert or update cached topics, keeping the cover URL and magnet a row already has when the incoming one
     * lacks them: forum-page rows carry neither, and replacing a snapshot row with one used to drop its magnet
     * (the release card then had no Download button until the next snapshot).
     */
    @Transaction
    public suspend fun upsertTopics(topics: List<CachedTopicEntity>) {
        if (topics.isEmpty()) return
        val existing = getExistingLinks(topics.map { it.topicId }).associateBy { it.topicId }
        upsertTopicsInternal(
            topics.map { topic ->
                val old = existing[topic.topicId] ?: return@map topic
                topic.copy(coverUrl = topic.coverUrl ?: old.coverUrl, magnetUrl = topic.magnetUrl ?: old.magnetUrl)
            },
        )
    }

    @Upsert
    public suspend fun upsertTopicsInternal(topics: List<CachedTopicEntity>)

    /** Topic ids indexed under the given forum names (cached_topics.category holds the forum name). */
    @Query("SELECT topic_id FROM cached_topics WHERE category IN (:categories)")
    public suspend fun getTopicIdsInCategories(categories: List<String>): List<String>

    @Query("DELETE FROM cached_topics WHERE topic_id IN (:topicIds)")
    public suspend fun deleteTopicsByIds(topicIds: List<String>)

    /** Drops every topic of the given forums (cached_topics.category holds the forum name); returns the count. */
    @Query("DELETE FROM cached_topics WHERE category IN (:categories)")
    public suspend fun deleteTopicsInCategories(categories: List<String>): Int

    @Query(
        """
        UPDATE cached_topics SET seeders = :seeders, leechers = :leechers,
            magnet_url = COALESCE(magnet_url, :magnetUrl), topic_date = COALESCE(:topicDate, topic_date)
        WHERE topic_id = :topicId
    """,
    )
    public suspend fun updateTopicStats(
        topicId: String,
        seeders: Int,
        leechers: Int,
        magnetUrl: String,
        topicDate: Long?,
    )

    /** Applies remote-snapshot seeders/leechers (and a magnet where none is stored) in one transaction. */
    @Transaction
    public suspend fun updateTopicStats(stats: List<RemoteTopicStats>) {
        stats.forEach { updateTopicStats(it.topicId, it.seeders, it.leechers, it.magnetUrl, it.topicDate) }
    }

    /** Fills a missing cover and refreshes the description from the index snapshot; a cover from the live page wins. */
    @Query(
        """
        UPDATE cached_topics
        SET cover_url = COALESCE(cover_url, :coverUrl), description = COALESCE(:description, description)
        WHERE topic_id = :topicId
    """,
    )
    public suspend fun updateTopicMeta(
        topicId: String,
        coverUrl: String?,
        description: String?,
    )

    /** Applies snapshot metadata in one transaction. */
    @Transaction
    public suspend fun updateTopicMeta(meta: List<RemoteTopicMeta>) {
        meta.forEach { updateTopicMeta(it.topicId, it.coverUrl, it.description) }
    }

    /** Release details from the snapshot's details shard; a null value keeps what is stored. */
    @Query(
        """
        UPDATE cached_topics
        SET description = COALESCE(:description, description), narrator = COALESCE(:narrator, narrator),
            duration = COALESCE(:duration, duration), release_year = COALESCE(:year, release_year), genre = COALESCE(:genre, genre)
        WHERE topic_id = :topicId
    """,
    )
    public suspend fun updateTopicDetails(
        topicId: String,
        description: String?,
        narrator: String?,
        duration: String?,
        year: String?,
        genre: String?,
    )

    @Transaction
    public suspend fun updateTopicDetails(details: List<RemoteTopicDetails>) {
        details.forEach { updateTopicDetails(it.topicId, it.description, it.narrator, it.duration, it.year, it.genre) }
    }

    /**
     * Cover URLs already stored for the given topics (nulls excluded).
     */
    @Query(
        """
        SELECT topic_id AS topicId, cover_url AS coverUrl, magnet_url AS magnetUrl FROM cached_topics
        WHERE topic_id IN (:topicIds) AND (cover_url IS NOT NULL OR magnet_url IS NOT NULL)
    """,
    )
    public suspend fun getExistingLinks(topicIds: List<String>): List<TopicLinks>

    /**
     * Insert search query mappings.
     * Should be called inside a transaction after clearing old mappings for the query.
     */
    @Upsert
    public suspend fun insertQueryMappings(mappings: List<SearchQueryEntity>)

    /**
     * Delete all mappings for a specific query.
     */
    @Query("DELETE FROM search_query_map WHERE `query` = :query")
    public suspend fun deleteMappingsForQuery(query: String)

    /**
     * Transaction to save search results:
     * 1. Upsert topics (update cache)
     * 2. Clear old results for this query
     * 3. Insert new mappings
     */
    @Transaction
    public suspend fun saveSearchResults(
        query: String,
        topics: List<CachedTopicEntity>,
    ) {
        upsertTopics(topics)
        deleteMappingsForQuery(query)

        val mappings =
            topics.mapIndexed { index, topic ->
                SearchQueryEntity(
                    query = query,
                    topicId = topic.topicId,
                    rank = index,
                )
            }
        insertQueryMappings(mappings)
    }

    /**
     * Get search results for a specific query.
     * Joins CachedTopicEntity with SearchQueryEntity to return ordered topics.
     */
    @Query(
        """
        SELECT T.* FROM cached_topics T
        INNER JOIN search_query_map S ON T.topic_id = S.topic_id
        WHERE S.`query` = :query
        ORDER BY S.rank ASC
    """,
    )
    public suspend fun getResultsForQuery(query: String): List<CachedTopicEntity>

    /**
     * Get a single topic by ID.
     * Useful for quick lookup from other screens.
     */
    @Query("SELECT * FROM cached_topics WHERE topic_id = :topicId")
    public suspend fun getTopicById(topicId: String): CachedTopicEntity?

    /**
     * Delete all cached topics.
     */
    @Query("DELETE FROM cached_topics")
    public suspend fun deleteAllTopics()

    /**
     * Get count of cached topics.
     */
    @Query("SELECT COUNT(*) FROM cached_topics")
    public suspend fun getTopicCount(): Int

    /** Index categories (RuTracker subforums) with their release counts, largest first. */
    @Query(
        "SELECT category AS name, COUNT(*) AS count FROM cached_topics " +
            "WHERE category != '' GROUP BY category ORDER BY count DESC",
    )
    public suspend fun getCategoryCounts(): List<IndexCategoryCount>

    /** One page of a category: most seeded first, then newest. */
    @Query(
        "SELECT * FROM cached_topics WHERE category = :category " +
            "ORDER BY seeders DESC, timestamp DESC LIMIT :limit OFFSET :offset",
    )
    public suspend fun browseCategory(
        category: String,
        limit: Int,
        offset: Int,
    ): List<CachedTopicEntity>

    /**
     * Fast search in indexed topics by title and author.
     * Uses LIKE for pattern matching (case-insensitive on most SQLite versions).
     *
     * @param query Search query (will search in title and author)
     * @param limit Maximum number of results
     * @return List of matching topics
     */
    @Query(
        """
        SELECT * FROM cached_topics
        WHERE (title LIKE '%' || :query || '%' OR author LIKE '%' || :query || '%')
          AND category IS NOT NULL AND category != ''
        ORDER BY 
          CASE WHEN title LIKE :query || '%' THEN 1 ELSE 2 END,
          seeders DESC, 
          timestamp DESC
        LIMIT :limit
    """,
    )
    public suspend fun searchIndexedTopics(
        query: String,
        limit: Int = 100,
    ): List<CachedTopicEntity>

    /**
     * FTS5-powered search with bm25 ranking for instant offline search.
     * Uses MATCH + bm25() for relevance sorting instead of LIKE full-scan.
     *
     * @param ftsQuery Pre-sanitized FTS5 query with bind args (e.g. "гарри поттер*")
     * @param limit Maximum number of results
     * @return List of matching topics ranked by relevance and seeders
     */
    @RewriteQueriesToDropUnusedColumns
    @RawQuery(observedEntities = [CachedTopicEntity::class])
    public suspend fun searchIndexedTopicsFtsRaw(query: androidx.sqlite.db.SupportSQLiteQuery): List<CachedTopicEntity>

    /**
     * Raw query string search for dynamic token-based matching.
     * Allows constructs like: (title LIKE %t1% OR author LIKE %t1%) AND (title LIKE %t2% OR author LIKE %t2%)
     */
    @androidx.room.RawQuery(observedEntities = [CachedTopicEntity::class])
    public fun searchIndexedTopicsRawInternal(query: androidx.sqlite.db.SupportSQLiteQuery): Flow<List<CachedTopicEntity>>

    public fun searchIndexedTopicsRaw(query: androidx.sqlite.db.SupportSQLiteQuery): Flow<List<CachedTopicEntity>> =
        searchIndexedTopicsRawInternal(query).distinctUntilChanged()

    /**
     * Update cover URL for a specific topic.
     */
    @Query("UPDATE cached_topics SET cover_url = :coverUrl WHERE topic_id = :topicId")
    public suspend fun updateCoverUrl(
        topicId: String,
        coverUrl: String,
    )

    /**
     * Get count of topics with non-empty category (for diagnostics).
     */
    @Query("SELECT COUNT(*) FROM cached_topics WHERE category IS NOT NULL AND category != ''")
    public suspend fun getTopicsWithNonEmptyCategory(): Int

    /**
     * Get a sample of topics for diagnostic logging.
     */
    @Query("SELECT * FROM cached_topics LIMIT :limit")
    public suspend fun getSampleTopics(limit: Int = 5): List<CachedTopicEntity>

    /**
     * Get all indexed topics (for browsing).
     *
     * @param limit Maximum number of results
     * @param offset Pagination offset
     * @return List of topics ordered by seeders and timestamp
     */
    @Query(
        """
        SELECT * FROM cached_topics
        ORDER BY seeders DESC, timestamp DESC
        LIMIT :limit OFFSET :offset
    """,
    )
    public suspend fun getAllIndexedTopics(
        limit: Int = 100,
        offset: Int = 0,
    ): List<CachedTopicEntity>

    /**
     * Most recently indexed topics ("Новые поступления").
     *
     * Orders by the topic's own release date ([CachedTopicEntity.topicDate],
     * epoch millis, parsed at index time); legacy rows without it fall back
     * to the index timestamp via COALESCE.
     *
     * @param limit Maximum number of results
     * @param offset Pagination offset
     */
    @Query(
        """
        SELECT * FROM cached_topics
        ORDER BY COALESCE(topic_date, timestamp) DESC
        LIMIT :limit OFFSET :offset
    """,
    )
    public suspend fun getRecentTopics(
        limit: Int = 20,
        offset: Int = 0,
    ): List<CachedTopicEntity>

    /**
     * Get topics that need updating (older than threshold or different index version).
     *
     * @param maxAgeMs Maximum age in milliseconds (topics older than this need update)
     * @param currentIndexVersion Current index version (topics with different version need update)
     * @param limit Maximum number of topics to return
     * @return List of topics that need updating
     */
    @Query(
        """
        SELECT * FROM cached_topics
        WHERE last_updated < :cutoffMs OR index_version != :currentIndexVersion
        ORDER BY last_updated ASC
        LIMIT :limit
    """,
    )
    public suspend fun getTopicsNeedingUpdate(
        cutoffMs: Long,
        currentIndexVersion: Int,
        limit: Int = 1000,
    ): List<CachedTopicEntity>

    /**
     * Get topic IDs that exist in database (for incremental update check).
     *
     * @param topicIds List of topic IDs to check
     * @return Set of topic IDs that exist in database
     */
    @Query(
        """
        SELECT topic_id FROM cached_topics
        WHERE topic_id IN (:topicIds)
    """,
    )
    public suspend fun getExistingTopicIds(topicIds: List<String>): List<String>

    /**
     * Get index metadata (oldest and newest timestamps, total count).
     */
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT 
            COUNT(*) as count,
            MIN(timestamp) as oldest,
            MAX(timestamp) as newest,
            MIN(last_updated) as oldest_updated,
            MAX(last_updated) as newest_updated
        FROM cached_topics
    """,
    )
    public suspend fun getIndexMetadata(): IndexMetadata?

    /**
     * Get the maximum index_version across all cached topics.
     * Returns 0 if no topics exist.
     */
    @Query("SELECT COALESCE(MAX(index_version), 0) FROM cached_topics")
    public suspend fun getMaxIndexVersion(): Int
}

/** Cover URL and magnet projection for [OfflineSearchDao.getExistingLinks]. */
public data class TopicLinks(
    val topicId: String,
    val coverUrl: String?,
    val magnetUrl: String?,
)

/** Live per-topic numbers from the daily remote snapshot. */
public data class RemoteTopicStats(
    val topicId: String,
    val seeders: Int,
    val leechers: Int,
    val magnetUrl: String,
    /** RuTracker registration time of the release in epoch millis (API reg_time); null keeps the stored one. */
    val topicDate: Long? = null,
)

/**
 * Index metadata for monitoring.
 */
public data class IndexMetadata(
    @ColumnInfo(name = "count")
    val count: Int,
    @ColumnInfo(name = "oldest")
    val oldest: Long?,
    @ColumnInfo(name = "newest")
    val newest: Long?,
    @ColumnInfo(name = "oldest_updated")
    val oldestUpdated: Long?,
    @ColumnInfo(name = "newest_updated")
    val newestUpdated: Long?,
)

/** Snapshot metadata of one topic: poster link and short description (either may be absent). */
public data class RemoteTopicMeta(
    val topicId: String,
    val coverUrl: String?,
    val description: String?,
)

/** Validated release details of one topic from the snapshot (any field may be absent). */
public data class RemoteTopicDetails(
    val topicId: String,
    val description: String?,
    val narrator: String?,
    val duration: String?,
    val year: String?,
    val genre: String?,
)

/** A category of the offline index and how many releases it holds. */
public data class IndexCategoryCount(
    val name: String,
    val count: Int,
)
