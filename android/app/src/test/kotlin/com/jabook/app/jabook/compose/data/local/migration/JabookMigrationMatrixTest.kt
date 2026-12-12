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

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.local.JabookDatabase
import com.jabook.app.jabook.compose.di.DatabaseModule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Exhaustive pairwise migration matrix (spotube-style): for every exported
 * schema version N (30..37), build a real DB at vN, run all migrations up to
 * v43, and validate the result against the exported 43.json schema.
 *
 * Coverage is bounded by exported schemas: android/app/schemas/ only contains
 * JabookDatabase 30-43.json. Add 29.json (and older) to extend the matrix.
 *
 * The v34→v35 and v35→v36 hops additionally run the data-integrity invariants
 * (dedup of duplicate normalized search queries, preservation of distinct
 * rows) from Migration34To35Test — folded into the matrix instead of
 * duplicated. The v35→v36 hop also runs against a BROKEN v35 shape
 * (`normalized_query DEFAULT ''` + wrong index name) to prove the heal.
 * The v37→v38 hop seeds legacy cached_topics rows and proves `topic_date`
 * stays NULL (no backfill — backfilling would fake release dates).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JabookMigrationMatrixTest {
    private val migrations: List<Pair<Int, Migration>> =
        listOf(
            30 to MIGRATION_30_31,
            31 to MIGRATION_31_32,
            32 to MIGRATION_32_33,
            33 to MIGRATION_33_34,
            34 to MIGRATION_34_35,
            35 to MIGRATION_35_36,
            36 to MIGRATION_36_37,
            37 to MIGRATION_37_38,
            38 to MIGRATION_38_39,
            39 to MIGRATION_39_40,
            40 to MIGRATION_40_41,
            41 to MIGRATION_41_42,
            42 to MIGRATION_42_43,
        )

    @Test
    fun `migrate from v30 to v43`() = matrix(30)

    @Test
    fun `migrate from v31 to v43`() = matrix(31)

    @Test
    fun `migrate from v32 to v43`() = matrix(32)

    @Test
    fun `migrate from v33 to v43`() = matrix(33)

    @Test
    fun `migrate from v34 to v40 preserves and dedupes search history`() = matrix(34, seedSearchHistory = true)

    @Test
    fun `migrate from v35 to v36 keeps healthy rows`() {
        // A healthy v35 already has the unique index, so only distinct
        // normalized keys can be seeded here.
        val db = createSchemaAt(35)
        try {
            insertHistory(db, "Foo", 1_000L)
            insertHistory(db, "bar", 5_000L)
            insertHistory(db, "A\tB\nC", 6_000L)
            MIGRATION_35_36.migrate(db)
            db.version = 36
            validateAgainst(db, version = 36)
            assertEquals(3, count(db, "SELECT COUNT(*) FROM search_history"))
            assertEquals(
                0,
                count(db, "SELECT COUNT(*) FROM search_history WHERE normalized_query = '' OR normalized_query IS NULL"),
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrate from broken v35 to v36 heals schema and dedupes`() {
        val db = createSchemaAt(35)
        try {
            reshapeToBrokenV35(db)
            seedSearchHistory(db)
            // The broken v35 backfilled every row with the DEFAULT '' key.
            db.execSQL("UPDATE search_history SET normalized_query = ''")
            MIGRATION_35_36.migrate(db)
            db.version = 36
            validateAgainst(db, version = 36)
            // The legacy wrong-named index must not survive the rebuild.
            assertFalse(indexExists(db, "idx_search_history_normalized_query"))
            assertSearchHistoryInvariants(db)
        } finally {
            db.close()
        }
    }

    /**
     * Recreates search_history exactly as the pre-fix v35 migration left it:
     * `normalized_query` with `DEFAULT ''` and an index named
     * `idx_search_history_normalized_query` instead of Room's expected name.
     */
    private fun reshapeToBrokenV35(db: SupportSQLiteDatabase) {
        db.execSQL("DROP INDEX IF EXISTS `index_search_history_normalized_query`")
        db.execSQL("ALTER TABLE `search_history` RENAME TO `search_history_old`")
        db.execSQL(
            "CREATE TABLE `search_history` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`query` TEXT NOT NULL, " +
                "`normalized_query` TEXT NOT NULL DEFAULT '', " +
                "`timestamp` INTEGER NOT NULL, " +
                "`result_count` INTEGER NOT NULL)",
        )
        db.execSQL("DROP TABLE `search_history_old`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_search_history_normalized_query` ON `search_history` (`normalized_query`)")
    }

    @Test
    fun `migrate from v37 to v38 adds nullable topic_date and leaves legacy rows untouched`() {
        val db = createSchemaAt(37)
        try {
            seedCachedTopic(db, topicId = "100", timestamp = 5_000L)
            seedCachedTopic(db, topicId = "200", timestamp = 6_000L)
            MIGRATION_37_38.migrate(db)
            db.version = 38
            validateAgainst(db, version = 38)

            // Column exists and is nullable (no NOT NULL constraint).
            val notNullFlag =
                db.query("PRAGMA table_info(cached_topics)").use { cursor ->
                    var notNull = -1
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == "topic_date") notNull = cursor.getInt(3)
                    }
                    notNull
                }
            assertEquals(0, notNullFlag)

            // No backfill: legacy rows must keep topic_date NULL...
            assertEquals(
                0,
                count(db, "SELECT COUNT(*) FROM cached_topics WHERE topic_date IS NOT NULL"),
            )
            // ...with all pre-existing data intact.
            assertEquals(
                2,
                count(db, "SELECT COUNT(*) FROM cached_topics WHERE topic_id IN ('100', '200')"),
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrate from v38 to v40 adds nullable description and keeps rows`() {
        val db = createSchemaAt(38)
        try {
            seedCachedTopic(db, topicId = "100", timestamp = 5_000L)
            MIGRATION_38_39.migrate(db)
            db.version = 39
            validateAgainst(db, version = 39)
            assertEquals(1, count(db, "SELECT COUNT(*) FROM cached_topics WHERE topic_id = '100' AND description IS NULL"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrate from v39 to v40 adds nullable release details and keeps rows`() {
        val db = createSchemaAt(39)
        try {
            seedCachedTopic(db, topicId = "200", timestamp = 6_000L)
            MIGRATION_39_40.migrate(db)
            db.version = 40
            validateAgainst(db, version = 40)
            assertEquals(
                1,
                count(
                    db,
                    "SELECT COUNT(*) FROM cached_topics WHERE topic_id = '200' AND narrator IS NULL AND duration IS NULL " +
                        "AND release_year IS NULL AND genre IS NULL",
                ),
            )
        } finally {
            db.close()
        }
    }

    private fun seedCachedTopic(
        db: SupportSQLiteDatabase,
        topicId: String,
        timestamp: Long,
    ) {
        val values =
            ContentValues().apply {
                put("topic_id", topicId)
                put("title", "title $topicId")
                put("author", "author")
                put("category", "Аудиокниги")
                put("size", "1 MB")
                put("seeders", 1)
                put("leechers", 0)
                put("timestamp", timestamp)
                put("last_updated", timestamp)
                put("index_version", 1)
            }
        db.insert("cached_topics", SQLiteDatabase.CONFLICT_FAIL, values)
    }

    /**
     * [validateAgainst] only checks names. This opens each old DB through the real
     * Room builder with the production migration list, so Room's own validation
     * (column types, NOT NULL, defaults, primary/foreign keys, indices) runs — the
     * check that crashes the app at launch when a migration drifts from the entities.
     */
    @Test
    fun `room accepts the schema after migrating from every exported version`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (version in 30..39) {
            val name = "room_matrix_v$version.db"
            context.deleteDatabase(name)
            createSchemaAt(version, name).close()
            val productionMigrations = DatabaseModule.configuredMigrations.toTypedArray()
            val database =
                androidx.room.Room
                    .databaseBuilder(context, JabookDatabase::class.java, name)
                    .addMigrations(*productionMigrations)
                    .build()
            try {
                database.openHelper.writableDatabase // runs migrations, then Room validation
            } catch (e: IllegalStateException) {
                throw AssertionError("Room rejected the schema migrated from v$version: ${e.message}", e)
            } finally {
                database.close()
                context.deleteDatabase(name)
            }
        }
    }

    @Test
    fun `migrate from v40 to v41 adds the empty cover catalog and keeps rows`() {
        val db = createSchemaAt(40)
        try {
            seedCachedTopic(db, topicId = "300", timestamp = 7_000L)
            MIGRATION_40_41.migrate(db)
            db.version = 41
            validateAgainst(db, version = 41)
            assertEquals(1, count(db, "SELECT COUNT(*) FROM cached_topics WHERE topic_id = '300'"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM cover_catalog"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrate from v41 to v42 adds an empty narrator key to catalog rows`() {
        val db = createSchemaAt(41)
        try {
            db.execSQL(
                "INSERT INTO cover_catalog (kind, title, author, title_key, author_key, cover_url) " +
                    "VALUES ('audiobook', 'Т', 'А', 'т', 'а', 'https://c/1.jpg')",
            )
            MIGRATION_41_42.migrate(db)
            db.version = 42
            validateAgainst(db, version = 42)
            assertEquals(1, count(db, "SELECT COUNT(*) FROM cover_catalog WHERE narrator_key = ''"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrate from v42 to v43 adds empty description and genre to catalog rows`() {
        val db = createSchemaAt(42)
        try {
            db.execSQL(
                "INSERT INTO cover_catalog (kind, title, author, title_key, author_key, cover_url, narrator_key) " +
                    "VALUES ('audiobook', 'Т', 'А', 'т', 'а', 'https://c/1.jpg', '')",
            )
            MIGRATION_42_43.migrate(db)
            db.version = 43
            validateAgainst(db, version = 43)
            assertEquals(1, count(db, "SELECT COUNT(*) FROM cover_catalog WHERE description = '' AND genre = ''"))
        } finally {
            db.close()
        }
    }

    private fun matrix(
        startVersion: Int,
        seedSearchHistory: Boolean = false,
    ) {
        val db = createSchemaAt(startVersion)
        try {
            if (seedSearchHistory) seedSearchHistory(db)
            migrations
                .filter { (from, _) -> from >= startVersion }
                .sortedBy { (from, _) -> from }
                .forEach { (_, migration) -> migration.migrate(db) }
            db.version = 43
            validateAgainst(db, version = 43)
            if (seedSearchHistory) assertSearchHistoryInvariants(db)
        } finally {
            db.close()
        }
    }

    /**
     * Builds a DB at [version] from the exported Room schema JSON — the same
     * recipe androidx.room:room-testing's MigrationTestHelper uses internally
     * (entity createSql + index createSql with ${TABLE_NAME} substitution),
     * minus the room-testing dependency.
     */
    private fun createSchemaAt(
        version: Int,
        fileName: String? = null,
    ): SupportSQLiteDatabase {
        val schema = readSchema(version)
        val config =
            SupportSQLiteOpenHelper.Configuration
                .builder(ApplicationProvider.getApplicationContext())
                .name(fileName)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            val entities = schema.getJSONObject("database").getJSONArray("entities")
                            for (i in 0 until entities.length()) {
                                val entity = entities.getJSONObject(i)
                                val table = entity.getString("tableName")
                                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                                val indices = entity.optJSONArray("indices")
                                if (indices != null) {
                                    for (j in 0 until indices.length()) {
                                        db.execSQL(
                                            indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table),
                                        )
                                    }
                                }
                            }
                            // Room does not track the manual books FTS index and its
                            // triggers (created pre-v15, recreated by migrations);
                            // MIGRATION_32_33 recreates books_au and needs the table.
                            createBooksFtsIndex(db)
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        return FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
    }

    /** Validates every entity (tables, columns, indices) of the exported schema. */
    private fun validateAgainst(
        db: SupportSQLiteDatabase,
        version: Int,
    ) {
        val schema = readSchema(version)
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")

            assertTrue(
                "table `$table` missing after migration to v$version",
                tableExists(db, table),
            )

            val fields = entity.getJSONArray("fields")
            for (f in 0 until fields.length()) {
                val column = fields.getJSONObject(f).getString("columnName")
                assertTrue(
                    "column `$table`.`$column` missing after migration to v$version",
                    columnExists(db, table, column),
                )
            }

            val indices = entity.optJSONArray("indices")
            if (indices != null) {
                for (j in 0 until indices.length()) {
                    val indexName = indices.getJSONObject(j).getString("name")
                    assertTrue(
                        "index `$indexName` missing after migration to v$version",
                        indexExists(db, indexName),
                    )
                }
            }
        }
    }

    private fun seedSearchHistory(db: SupportSQLiteDatabase) {
        // Same rows as Migration34To35Test plus a tab/newline edge case. ASCII-only
        // expectations: SQLite LOWER() is ASCII-only, so Cyrillic case is not asserted.
        insertHistory(db, "Foo", 1_000L)
        insertHistory(db, "foo ", 2_000L)
        insertHistory(db, "  FOO", 3_000L)
        insertHistory(db, "Толкиен   двойными  пробелами", 4_000L)
        insertHistory(db, "bar", 5_000L)
        insertHistory(db, "A\tB\nC", 6_000L)
    }

    private fun insertHistory(
        db: SupportSQLiteDatabase,
        query: String,
        timestamp: Long,
    ): Long {
        val values =
            ContentValues().apply {
                put("query", query)
                put("timestamp", timestamp)
                put("result_count", 0)
            }
        // v34 and older have no normalized_query column yet; mirror the runtime
        // normalization only where the column exists (v35+, NOT NULL, no DEFAULT).
        val hasNormalizedColumn =
            columnExists(db, "search_history", "normalized_query")
        if (hasNormalizedColumn) {
            values.put("normalized_query", query.trim().replace(Regex("\\s+"), " ").lowercase())
        }
        return db.insert("search_history", SQLiteDatabase.CONFLICT_FAIL, values)
    }

    private fun assertSearchHistoryInvariants(db: SupportSQLiteDatabase) {
        // Room's auto-generated unique index must exist after migration.
        assertEquals(
            1,
            db.query("SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='index_search_history_normalized_query'").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )

        // normalized_query must have NO default (Room schema validation is strict).
        assertEquals(
            0,
            db.query("PRAGMA table_info(search_history)").use { cursor ->
                var withDefault = 0
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == "normalized_query" && !cursor.isNull(4)) withDefault++
                }
                withDefault
            },
        )

        // "Foo"/"foo "/"  FOO" collapse to exactly one row — the newest (id 3) survives.
        db.query("SELECT id, query FROM search_history WHERE normalized_query = 'foo'").use { cursor ->
            assertTrue("deduped 'foo' row missing", cursor.moveToFirst())
            assertEquals(3L, cursor.getLong(0))
            assertEquals("  FOO", cursor.getString(1))
            assertFalse("duplicate 'foo' rows survived", cursor.moveToNext())
        }

        // Whitespace variants collapse; the original query text is preserved verbatim.
        db.query("SELECT query FROM search_history WHERE normalized_query = 'a b c'").use { cursor ->
            assertTrue("tab/newline edge-case row missing", cursor.moveToFirst())
            assertEquals("A\tB\nC", cursor.getString(0))
        }

        // Distinct rows survive untouched.
        assertEquals(
            1,
            db.query("SELECT COUNT(*) FROM search_history WHERE query = 'bar'").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )
        assertEquals(
            1,
            db.query("SELECT COUNT(*) FROM search_history WHERE query = 'Толкиен   двойными  пробелами'").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )

        // No empty normalized keys, no duplicate normalized groups.
        assertEquals(
            0,
            db.query("SELECT COUNT(*) FROM search_history WHERE normalized_query = ''").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )
        assertEquals(
            0,
            db
                .query(
                    "SELECT COUNT(*) FROM (SELECT normalized_query FROM search_history " +
                        "GROUP BY normalized_query HAVING COUNT(*) > 1)",
                ).use {
                    it.moveToFirst()
                    it.getInt(0)
                },
        )
    }

    private fun readSchema(version: Int): JSONObject = JSONObject(schemaFile(version).readText())

    private fun schemaFile(version: Int): File {
        val relativeDir = "schemas/com.jabook.app.jabook.compose.data.local.JabookDatabase"
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val base = dir ?: return@repeat
            val hit =
                listOf(base, File(base, "app"), File(File(base, "android"), "app"))
                    .map { File(File(it, relativeDir), "$version.json") }
                    .firstOrNull { it.isFile }
            if (hit != null) return hit
            dir = base.parentFile
        }
        error(
            "Schema $version.json not found under $relativeDir — " +
                "commit the exported schema to enable matrix coverage from that version",
        )
    }

    private fun tableExists(
        db: SupportSQLiteDatabase,
        table: String,
    ): Boolean =
        count(
            db,
            "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='$table'",
        ) > 0

    private fun indexExists(
        db: SupportSQLiteDatabase,
        index: String,
    ): Boolean =
        count(
            db,
            "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='$index'",
        ) > 0

    private fun columnExists(
        db: SupportSQLiteDatabase,
        table: String,
        column: String,
    ): Boolean =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == column) return true
            }
            false
        }

    private fun count(
        db: SupportSQLiteDatabase,
        sql: String,
    ): Int =
        db.query(sql).use {
            it.moveToFirst()
            it.getInt(0)
        }
}
