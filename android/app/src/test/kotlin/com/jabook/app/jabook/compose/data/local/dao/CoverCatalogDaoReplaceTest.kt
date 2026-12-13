package com.jabook.app.jabook.compose.data.local.dao

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.local.JabookDatabase
import com.jabook.app.jabook.compose.data.remote.cover.CoverCatalog
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CoverCatalogDaoReplaceTest {
    private lateinit var database: JabookDatabase
    private lateinit var dao: CoverCatalogDao

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), JabookDatabase::class.java)
                .build()
        dao = database.coverCatalogDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun dump(vararg titles: String) = sequenceOf("title\tauthor\tcover_url") + titles.map { "$it\tАвтор\thttps://c/$it.jpg" }

    @Test
    fun `a dump is swapped from a lazy sequence and counted`() =
        runBlocking {
            assertEquals(3, dao.replaceKindFrom("audiobook", CoverCatalog.parseTsvRows(dump("a", "b", "c"), "audiobook")))
            assertEquals(1, dao.replaceKindFrom("audiobook", CoverCatalog.parseTsvRows(dump("d"), "audiobook")))
            assertEquals(1, dao.count())
        }

    @Test
    fun `an unreadable dump rolls back and keeps the previous catalog`() =
        runBlocking {
            dao.replaceKindFrom("audiobook", CoverCatalog.parseTsvRows(dump("a", "b"), "audiobook"))

            assertThrows(EmptyCatalogException::class.java) {
                runBlocking { dao.replaceKindFrom("audiobook", CoverCatalog.parseTsvRows(sequenceOf("bad header"), "audiobook")) }
            }
            assertEquals(2, dao.count())
        }
}
