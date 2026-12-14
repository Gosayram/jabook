package com.jabook.app.jabook.compose.data.local.dao

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.local.JabookDatabase
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineSearchDaoUpsertTest {
    private lateinit var database: JabookDatabase
    private lateinit var dao: OfflineSearchDao

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), JabookDatabase::class.java)
                .build()
        dao = database.offlineSearchDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun topic(
        magnet: String?,
        cover: String?,
        seeders: Int,
    ) = CachedTopicEntity(
        topicId = "6950791",
        title = "Герко Гизум - Мальчик из Ямы 8",
        author = "Герко Гизум",
        category = "Российская фантастика",
        size = "553 МБ",
        seeders = seeders,
        leechers = 0,
        magnetUrl = magnet,
        coverUrl = cover,
        timestamp = 1L,
        lastUpdated = 1L,
    )

    @Test
    fun `a forum-page row keeps the magnet and cover the snapshot row had`() =
        runBlocking {
            dao.upsertTopics(listOf(topic(magnet = "magnet:?xt=urn:btih:DCF3", cover = "https://c/1.jpg", seeders = 1)))

            dao.upsertTopics(listOf(topic(magnet = null, cover = null, seeders = 52)))

            val row = dao.getTopicById("6950791")!!
            assertEquals("magnet:?xt=urn:btih:DCF3", row.magnetUrl)
            assertEquals("https://c/1.jpg", row.coverUrl)
            assertEquals(52, row.seeders)
        }

    @Test
    fun `topics of forums turned off are deleted, others stay`() =
        runBlocking {
            dao.upsertTopics(
                listOf(
                    topic(magnet = null, cover = null, seeders = 1),
                    topic(magnet = null, cover = null, seeders = 1).copy(topicId = "2", category = "Радиоспектакли"),
                    topic(magnet = null, cover = null, seeders = 1).copy(topicId = "3", category = "Радиоспектакли"),
                ),
            )

            assertEquals(2, dao.deleteTopicsInCategories(listOf("Радиоспектакли")))
            assertEquals(listOf("6950791"), dao.getTopicIdsInCategories(listOf("Российская фантастика", "Радиоспектакли")))
        }

    @Test
    fun `a new magnet replaces the old one`() =
        runBlocking {
            dao.upsertTopics(listOf(topic(magnet = "magnet:?xt=urn:btih:OLD", cover = null, seeders = 1)))
            dao.upsertTopics(listOf(topic(magnet = "magnet:?xt=urn:btih:NEW", cover = null, seeders = 1)))

            assertEquals("magnet:?xt=urn:btih:NEW", dao.getTopicById("6950791")!!.magnetUrl)
        }
}
