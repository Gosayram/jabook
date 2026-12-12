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
 * Migration from database version 39 to 40.
 *
 * Adds nullable release details from the index snapshot's details shards to `cached_topics`:
 * `narrator`, `duration`, `release_year`, `genre`. No backfill: the next snapshot sync fills them.
 */
public val MIGRATION_39_40: Migration =
    Migration(39, 40) { db: SupportSQLiteDatabase ->
        db.execSQL("ALTER TABLE `cached_topics` ADD COLUMN `narrator` TEXT")
        db.execSQL("ALTER TABLE `cached_topics` ADD COLUMN `duration` TEXT")
        db.execSQL("ALTER TABLE `cached_topics` ADD COLUMN `release_year` TEXT")
        db.execSQL("ALTER TABLE `cached_topics` ADD COLUMN `genre` TEXT")
    }
