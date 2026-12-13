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
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One book from the public cover catalog (audiobook_covers_parser dumps): title, author and a cover URL.
 * The keys are [com.jabook.app.jabook.compose.data.remote.cover.CoverMatchPolicy.normalize]d for lookups.
 */
@Keep
@Entity(
    tableName = "cover_catalog",
    indices = [Index(value = ["title_key"])],
)
public data class CoverCatalogEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    /** "audiobook" or "book": audiobook art wins a tie. */
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "title")
    val title: String,
    /** As published: may list narrators and the publisher after the author. */
    @ColumnInfo(name = "author")
    val author: String,
    @ColumnInfo(name = "title_key")
    val titleKey: String,
    @ColumnInfo(name = "author_key")
    val authorKey: String,
    @ColumnInfo(name = "cover_url")
    val coverUrl: String,
    /** Normalized narrator when the dump names one: tells apart editions of one book read by different people. */
    @ColumnInfo(name = "narrator_key", defaultValue = "")
    val narratorKey: String = "",
    /** Short annotation when the source has one (akniga): fills a release or library book that has none. */
    @ColumnInfo(name = "description", defaultValue = "")
    val description: String = "",
    /** The source's category ("Детективы, триллеры"), a fallback genre. */
    @ColumnInfo(name = "genre", defaultValue = "")
    val genre: String = "",
)
