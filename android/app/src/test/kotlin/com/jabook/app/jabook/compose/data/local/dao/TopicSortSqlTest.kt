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

import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.local.JabookDatabase
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import com.jabook.app.jabook.compose.domain.model.QualityFilter
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import com.jabook.app.jabook.compose.feature.search.SearchViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every sort order and filter against a real database: the order the category, the search and the Search tab shelf show. */
@RunWith(RobolectricTestRunner::class)
class TopicSortSqlTest {
    private lateinit var database: JabookDatabase

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), JabookDatabase::class.java)
                .build()
        runBlocking {
            database.offlineSearchDao().upsertTopicsInternal(
                listOf(
                    topic("old", "Яковлев Юрий - Аист [Чтец, 2010]", "Яковлев Юрий", "1,5 GB", seeders = 90, date = 1_000L),
                    topic("new", "Аверченко - Щегол", "Аверченко", "900.0 MB", seeders = 1, date = 3_000L),
                    topic("mid", "Мост – через реку", "", "1000 KB", seeders = 50, date = 2_000L),
                    topic("undated", "Булгаков - «Морфий»", "Булгаков", "2.0 GB", seeders = 10, date = null),
                ),
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `date orders use the publication date and keep undated topics last`() {
        assertEquals(listOf("new", "mid", "old", "undated"), sorted(SearchSortOrder.DATE_DESC))
        assertEquals(listOf("old", "mid", "new", "undated"), sorted(SearchSortOrder.DATE_ASC))
    }

    @Test
    fun `size orders compare bytes across units and decimal separators`() {
        assertEquals(listOf("undated", "old", "new", "mid"), sorted(SearchSortOrder.SIZE_DESC))
        assertEquals(listOf("mid", "new", "old", "undated"), sorted(SearchSortOrder.SIZE_ASC))
    }

    @Test
    fun `title orders skip the author in front of the title`() {
        assertEquals(listOf("old", "undated", "mid", "new"), sorted(SearchSortOrder.TITLE_ASC))
        assertEquals(listOf("new", "mid", "undated", "old"), sorted(SearchSortOrder.TITLE_DESC))
    }

    @Test
    fun `relevance without a query and seeders put the most seeded first`() {
        assertEquals(listOf("old", "mid", "undated", "new"), sorted(SearchSortOrder.RELEVANCE))
        assertEquals(listOf("old", "mid", "undated", "new"), sorted(SearchSortOrder.SEEDERS_DESC))
    }

    @Test
    fun `seeders and size filters keep only the topics within the limits`() {
        assertEquals(listOf("old", "mid", "undated", "new"), filtered(SearchFilters()))
        assertEquals(listOf("old", "mid"), filtered(SearchFilters(minSeeders = 50)))
        assertEquals(listOf("old", "undated"), filtered(SearchFilters(minSize = 1L shl 30)))
        assertEquals(listOf("old", "new"), filtered(SearchFilters(minSize = 1L shl 20, maxSize = 1_700_000_000L)))
    }

    @Test
    fun `quality filter reads the bitrate from the title`() {
        val titles =
            listOf(
                "Книга [2010, 96 kbps, MP3]",
                "Книга [2010, 128kbps]",
                "Книга [2010, VBR 192-320 Kbps]",
                "Книга [2010, ~64 kbit/s]",
                "Книга [2010, FLAC]",
                "Книга",
            )
        runBlocking {
            database.offlineSearchDao().deleteAllTopics()
            database.offlineSearchDao().upsertTopicsInternal(
                titles.mapIndexed { i, title -> topic("$i", title, "", "1.0 GB", seeders = 10 - i, date = null) },
            )
        }
        QualityFilter.entries.forEach { quality ->
            val expected =
                titles.indices.filter { i ->
                    val bitrate = SearchViewModel.extractBitrate(titles[i])
                    when (quality) {
                        QualityFilter.ALL -> true
                        QualityFilter.HIGH -> bitrate >= 256
                        QualityFilter.STANDARD -> bitrate >= 128
                        QualityFilter.LOW -> bitrate < 128
                    }
                }
            assertEquals(quality.name, expected.map { "$it" }, filtered(SearchFilters(qualityFilter = quality)))
        }
        assertEquals(listOf("0", "3"), filtered(SearchFilters(qualityFilter = QualityFilter.LOW)))
    }

    private fun filtered(filters: SearchFilters): List<String> =
        runBlocking {
            database
                .offlineSearchDao()
                .searchIndexedTopicsFtsRaw(
                    SimpleSQLiteQuery(
                        "SELECT t.* FROM cached_topics t WHERE ${filters.toWhere()} ORDER BY ${SearchSortOrder.SEEDERS_DESC.toOrderBy()}",
                    ),
                ).map { it.topicId }
        }

    private fun sorted(order: SearchSortOrder): List<String> =
        runBlocking {
            database
                .offlineSearchDao()
                .searchIndexedTopicsFtsRaw(SimpleSQLiteQuery("SELECT t.* FROM cached_topics t ORDER BY ${order.toOrderBy()}"))
                .map { it.topicId }
        }

    private fun topic(
        id: String,
        title: String,
        author: String,
        size: String,
        seeders: Int,
        date: Long?,
    ): CachedTopicEntity =
        CachedTopicEntity(
            topicId = id,
            title = title,
            author = author,
            category = "Аудиокниги",
            size = size,
            seeders = seeders,
            leechers = 0,
            topicDate = date,
        )
}
