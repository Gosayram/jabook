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

package com.jabook.app.jabook.compose.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from database version 40 to 41.
 *
 * Adds `cover_catalog`: the public audiobook/book cover catalog (title, author, cover URL), filled by
 * CoverCatalogWorker from the audiobook_covers_parser dumps. New table, nothing to backfill.
 */
public val MIGRATION_40_41: Migration =
    Migration(40, 41) { db: SupportSQLiteDatabase ->
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `cover_catalog` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`kind` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `title_key` TEXT NOT NULL, " +
                "`author_key` TEXT NOT NULL, `cover_url` TEXT NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_cover_catalog_title_key` ON `cover_catalog` (`title_key`)")
    }
