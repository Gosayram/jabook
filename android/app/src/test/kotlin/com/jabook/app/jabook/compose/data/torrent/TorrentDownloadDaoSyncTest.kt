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

package com.jabook.app.jabook.compose.data.torrent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.local.JabookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TorrentDownloadDaoSyncTest {
    private lateinit var database: JabookDatabase
    private lateinit var dao: TorrentDownloadDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), JabookDatabase::class.java).build()
        dao = database.torrentDownloadDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `live progress sync keeps the stored topic link and added time`() =
        runBlocking {
            dao.upsertSyncFields(listOf(entity(topicId = "topic-1", addedTime = 1_000L, progress = 0.1f)))

            // After a restart the session no longer knows the topic and the builder stamps "now".
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 9_999L, progress = 0.5f)))

            val row = checkNotNull(dao.getByHash(HASH))
            assertEquals(0.5f, row.progress)
            assertEquals("topic-1", row.topicId)
            assertEquals(1_000L, row.addedTime)
        }

    @Test
    fun `a sync that raced a removal does not bring the deleted row back`() =
        runBlocking {
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 0.1f)))
            dao.deleteByHash(HASH)

            // The snapshot was taken before the removal; the torrent is no longer live when the write runs.
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 0.2f))) { false }

            assertEquals(null, dao.getByHash(HASH))
        }

    @Test
    fun `user pause reason survives live syncs`() =
        runBlocking {
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 0.1f)))
            dao.updatePauseReason(HASH, PauseReason.USER_PAUSED)

            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 0.2f)))

            assertEquals(PauseReason.USER_PAUSED, checkNotNull(dao.getActiveDownloads().single()).pauseReason)
        }

    @Test
    fun `a finished book left in ERROR is restored, an unfinished one is not`() =
        runBlocking {
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 1f)))
            dao.updateState(HASH, TorrentState.ERROR)
            dao.upsertSyncFields(listOf(entity(topicId = null, addedTime = 1L, progress = 0.4f, hash = OTHER)))
            dao.updateState(OTHER, TorrentState.ERROR)

            // Older builds marked idle seeding books ERROR; a failed magnet (unfinished) must stay out.
            assertEquals(listOf(HASH), dao.getActiveDownloads().map { it.hash })
        }

    private fun entity(
        topicId: String?,
        addedTime: Long,
        progress: Float,
        hash: String = HASH,
    ) = TorrentDownloadEntity(
        hash = hash,
        name = "Book",
        state = TorrentState.DOWNLOADING,
        progress = progress,
        totalSize = 100,
        downloadedSize = (progress * 100).toLong(),
        uploadedSize = 0,
        savePath = "/dl",
        files = emptyList(),
        errorMessage = null,
        addedTime = addedTime,
        completedTime = 0,
        pauseReason = null,
        topicId = topicId,
    )

    private companion object {
        val HASH = "a".repeat(40)
        val OTHER = "b".repeat(40)
    }
}
