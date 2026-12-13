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

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.jabook.app.jabook.compose.data.local.entity.CoverCatalogEntity

/** The public cover catalog: replaced per dump, read by [com.jabook.app.jabook.compose.data.remote.cover.CoverCatalog]. */
@Dao
public interface CoverCatalogDao {
    /**
     * Swaps one dump from a lazily read [rows] in one transaction, 500 rows at a time; returns the rows stored. An
     * empty dump throws [EmptyCatalogException], which rolls the delete back so the previous catalog stays.
     */
    @Transaction
    public suspend fun replaceKindFrom(
        kind: String,
        rows: Sequence<CoverCatalogEntity>,
    ): Int {
        deleteKind(kind)
        var count = 0
        rows.chunked(500).forEach {
            insertAll(it)
            count += it.size
        }
        if (count == 0) throw EmptyCatalogException()
        return count
    }

    @Insert
    public suspend fun insertAll(rows: List<CoverCatalogEntity>)

    @Query("DELETE FROM cover_catalog WHERE kind = :kind")
    public suspend fun deleteKind(kind: String)

    @Query("SELECT * FROM cover_catalog WHERE author_key LIKE '%' || :token || '%' LIMIT 300")
    public suspend fun findByAuthorToken(token: String): List<CoverCatalogEntity>

    @Query("SELECT * FROM cover_catalog WHERE title_key = :titleKey LIMIT 50")
    public suspend fun findByTitleKey(titleKey: String): List<CoverCatalogEntity>

    @Query("SELECT COUNT(*) FROM cover_catalog")
    public suspend fun count(): Int

    /** Stops at the first row (a COUNT scanned all ~50k). */
    @Query("SELECT EXISTS(SELECT 1 FROM cover_catalog WHERE kind = :kind)")
    public suspend fun hasKind(kind: String): Boolean
}

/** Thrown inside [CoverCatalogDao.replaceKindFrom] to roll back the swap of a dump with no readable rows. */
public class EmptyCatalogException : IllegalStateException("cover catalog dump has no readable rows")
