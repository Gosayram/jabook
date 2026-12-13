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
 * Migration from database version 42 to 43.
 *
 * Adds `description` and `genre` to `cover_catalog` (the dumps gained them): filled on the next catalog refresh.
 */
public val MIGRATION_42_43: Migration =
    Migration(42, 43) { db: SupportSQLiteDatabase ->
        db.execSQL("ALTER TABLE `cover_catalog` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `cover_catalog` ADD COLUMN `genre` TEXT NOT NULL DEFAULT ''")
    }
