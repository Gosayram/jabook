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

package com.jabook.app.jabook.compose.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.jabook.app.jabook.compose.data.local.dao.BookmarkDao
import com.jabook.app.jabook.compose.data.local.dao.BooksDao
import com.jabook.app.jabook.compose.data.local.dao.ChaptersDao
import com.jabook.app.jabook.compose.data.local.dao.DownloadHistoryDao
import com.jabook.app.jabook.compose.data.local.dao.DownloadQueueDao
import com.jabook.app.jabook.compose.data.local.dao.FavoriteDao
import com.jabook.app.jabook.compose.data.local.dao.ForumsDao
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.local.dao.ScanPathDao
import com.jabook.app.jabook.compose.data.local.dao.SearchHistoryDao
import com.jabook.app.jabook.compose.data.local.dao.UserEqPresetDao
import com.jabook.app.jabook.compose.data.local.entity.BookEntity
import com.jabook.app.jabook.compose.data.local.entity.BookmarkEntity
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import com.jabook.app.jabook.compose.data.local.entity.ChapterEntity
import com.jabook.app.jabook.compose.data.local.entity.DownloadHistoryEntity
import com.jabook.app.jabook.compose.data.local.entity.DownloadQueueEntity
import com.jabook.app.jabook.compose.data.local.entity.FavoriteEntity
import com.jabook.app.jabook.compose.data.local.entity.ForumEntity
import com.jabook.app.jabook.compose.data.local.entity.ScanPathEntity
import com.jabook.app.jabook.compose.data.local.entity.SearchHistoryEntity
import com.jabook.app.jabook.compose.data.local.entity.SearchQueryEntity
import com.jabook.app.jabook.compose.data.local.entity.UserEqPresetEntity
import com.jabook.app.jabook.compose.data.torrent.TorrentDownloadDao
import com.jabook.app.jabook.compose.data.torrent.TorrentDownloadEntity
import com.jabook.app.jabook.compose.data.torrent.TorrentResumeEntity

/**
 * Current Jabook database schema version. Single source of truth for [Database]'s `version`
 * and crash-diagnostics reporting. Bump together with a new [MIGRATION] and a changelog line.
 */
public const val JABOOK_DB_VERSION: Int = 43

/**
 * The Room database for this app.
 *
 * Database version 2: Added new fields to BookEntity and ChapterEntity for
 * enhanced library and playback features.
 * Database version 3: Added SearchHistoryEntity for search history persistence.
 * Database version 4: (cookies table removed — replaced by PersistentCookieJar).
 * Database version 5: Added download_queue table for download queue management.
 * Database version 6: Added download_history table for tracking completed/failed downloads.
 * Database version 7: Added favorites table for favorite audiobooks management.
 * Database version 8: Fix some issues with database migration.
 * Database version 9: Added scan_paths table for custom scan directory configuration.
 * Database version 10: Added index on chapter_index for faster chapter sorting.
 * Database version 11: Added torrent_downloads table for torrent download persistence.
 * Database version 12: Added cached_topics and search_query_map tables for offline search.
 * Database version 13: Added last_updated and index_version fields to cached_topics, plus search indices.
 * Database version 14: Added search indices on title, author, timestamp, and seeders for faster queries.
 * Database version 15: Update cached_topics with fallback category for RuTracker search fix.
 * Database version 16: Added books_fts (FTS virtual index) for fast local library search.
 * Database version 17: Added last_scan_timestamp to scan_paths for incremental scanning.
 * Database version 18: Added hot-path indices for books/chapters query performance.
 * Database version 19: Added lufs_value and preferred_speed columns for per-book loudness analysis and speed preference.
 * Database version 20: Added bookmarks table for timeline bookmarks and voice-note metadata.
 * Database version 21: Upgraded books_fts from FTS4 to FTS5 for bm25 ranking and better Unicode support.
 * Database version 22: Added resumeData BLOB column to torrent_downloads for crash-safe download resumption.
 * Database version 23: Added topics_fts FTS5 virtual table with triggers for instant offline search (MATCH + bm25).
 * Database version 24: Added narrator column to books table for audiobook narrator information.
 * Database version 25: Rebuilt topics_fts as contentless FTS5 to reduce index size.
 * Database version 26: Added lufs_value column to chapters table for per-chapter loudness normalization.
 * Database version 27: Added eq_preset_override column to books table for per-book EQ preset override.
 * Database version 28: Added user_eq_presets table for saved custom EQ presets.
 * Database version 29: Added normalized_position column to bookmarks for re-scan-safe restore.
 * Database version 30: Added start_position_ms/end_position_ms columns to chapters for embedded M4B/MP4 chapters.
 * Database version 31: Added index on last_updated column for faster getTopicsNeedingUpdate() queries.
 * Database version 32: Added indices on download_history (status, completedAt) and download_queue (status) for faster queries.
 * Database version 33: Scoped books_fts UPDATE trigger to title/author/description so playback-progress saves stop rewriting the FTS row.
 * Database version 34: Moved torrent resume data BLOB into a separate torrent_resume table so list reads never pull BLOBs.
 * Database version 35: Added normalized_query column with unique index to search_history for deduplication.
 * Database version 36: Rebuilt search_history to heal the broken v35 shape (DEFAULT + wrong index name).
 * Database version 37: Added forums table for RuTracker forum display-name cache.
 * Database version 38: Added topic_date column to cached_topics for release-date ordering of recent topics.
 * Database version 41: Added cover_catalog (public audiobook/book cover catalog for cover lookups).
 * Database version 42: Added cover_catalog.narrator_key (narrator from the catalog dumps).
 * Database version 43: Added cover_catalog.description and genre (annotation and category from the dumps).
 */
@Database(
    entities = [
        BookEntity::class,
        BookmarkEntity::class,
        ChapterEntity::class,
        SearchHistoryEntity::class,
        DownloadQueueEntity::class,
        DownloadHistoryEntity::class,
        FavoriteEntity::class,
        ForumEntity::class,
        ScanPathEntity::class,
        TorrentDownloadEntity::class,
        TorrentResumeEntity::class,
        CachedTopicEntity::class,
        SearchQueryEntity::class,
        UserEqPresetEntity::class,
        com.jabook.app.jabook.compose.data.local.entity.CoverCatalogEntity::class,
    ],
    version = JABOOK_DB_VERSION,
    exportSchema = true, // Enable schema export for migration validation and debugging
)
public abstract class JabookDatabase : RoomDatabase() {
    public abstract fun booksDao(): BooksDao

    public abstract fun bookmarkDao(): BookmarkDao

    public abstract fun chaptersDao(): ChaptersDao

    public abstract fun searchHistoryDao(): SearchHistoryDao

    public abstract fun downloadQueueDao(): DownloadQueueDao

    public abstract fun downloadHistoryDao(): DownloadHistoryDao

    public abstract fun favoriteDao(): FavoriteDao

    public abstract fun forumsDao(): ForumsDao

    public abstract fun scanPathDao(): ScanPathDao

    public abstract fun torrentDownloadDao(): TorrentDownloadDao

    public abstract fun torrentResumeDao(): com.jabook.app.jabook.compose.data.torrent.TorrentResumeDao

    public abstract fun offlineSearchDao(): OfflineSearchDao

    public abstract fun userEqPresetDao(): UserEqPresetDao

    public abstract fun coverCatalogDao(): com.jabook.app.jabook.compose.data.local.dao.CoverCatalogDao
}
