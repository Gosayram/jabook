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

import android.content.Context
import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class TorrentSessionManagerRemoveTorrentTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `delete with files removes payload of a torrent that is not in the live session`() {
        // Finished download whose session was torn down (or app restarted): only the DB row remains.
        val root = tmp.newFolder("downloads")
        val book = java.io.File(root, "Book").apply { mkdirs() }
        val chapter1 = java.io.File(book, "01.mp3").apply { writeText("a") }
        val chapter2 = java.io.File(book, "02.mp3").apply { writeText("b") }
        val neighbour = java.io.File(root, "Other/keep.mp3")
        neighbour.parentFile?.mkdirs()
        neighbour.writeText("c")
        val downloadDao = mock<TorrentDownloadDao>()
        val resumeDao = mock<TorrentResumeDao>()
        runBlocking { whenever(downloadDao.getByHash("h1")).thenReturn(row(root.path)) }
        val manager =
            TorrentSessionManager(
                context = mock<Context>(),
                loggerFactory = NoOpLoggerFactory,
                torrentDownloadDao = downloadDao,
                torrentResumeDao = resumeDao,
                stateBuilder = mock(),
            )

        manager.removeTorrent("h1", deleteFiles = true)

        runBlocking { verify(resumeDao, timeout(5_000)).deleteTorrent(downloadDao, "h1") }
        assertFalse(chapter1.exists())
        assertFalse(chapter2.exists())
        assertFalse("emptied torrent directory is cleaned up", book.exists())
        assertTrue("other torrents' files must survive", neighbour.exists())
        assertTrue("shared save root must survive", root.exists())
    }

    private fun row(savePath: String): TorrentDownloadRow =
        TorrentDownloadRow(
            hash = "h1",
            name = "Book",
            state = TorrentState.COMPLETED,
            progress = 1f,
            totalSize = 2,
            downloadedSize = 2,
            uploadedSize = 0,
            savePath = savePath,
            files =
                listOf(
                    TorrentFile(index = 0, path = "Book/01.mp3", size = 1),
                    TorrentFile(index = 1, path = "Book/02.mp3", size = 1),
                ),
            errorMessage = null,
            addedTime = 0,
            completedTime = 0,
            pauseReason = null,
        )
}
