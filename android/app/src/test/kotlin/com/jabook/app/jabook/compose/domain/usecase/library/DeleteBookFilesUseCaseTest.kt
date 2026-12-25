package com.jabook.app.jabook.compose.domain.usecase.library

import com.jabook.app.jabook.compose.core.di.AppDispatchers
import com.jabook.app.jabook.compose.data.local.dao.ChaptersDao
import com.jabook.app.jabook.compose.data.local.dao.ScanPathDao
import com.jabook.app.jabook.compose.data.local.entity.ScanPathEntity
import com.jabook.app.jabook.compose.data.torrent.TorrentDownloadDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File

class DeleteBookFilesUseCaseTest {
    @get:Rule
    val library = TemporaryFolder()

    @Test
    fun `deletes chapters and the emptied book folder but not the library folder`() =
        runTest {
            val chapter = audio("Book/1.mp3")

            assertTrue(delete(chapter))

            assertFalse(chapter.parentFile!!.exists())
            assertTrue(library.root.exists())
        }

    @Test
    fun `keeps other files in the book folder`() =
        runTest {
            val chapter = audio("Book/1.mp3")
            val notes = audio("Book/notes.txt")

            assertTrue(delete(chapter))

            assertFalse(chapter.exists())
            assertTrue(notes.exists())
        }

    @Test
    fun `touches nothing when a path is not an audio file`() =
        runTest {
            val chapter = audio("Book/1.mp3")
            val other = audio("Book/photo.jpg")

            assertFalse(delete(chapter, other))

            assertTrue(chapter.exists())
            assertTrue(other.exists())
        }

    private fun audio(path: String): File =
        File(library.root, path).apply {
            parentFile!!.mkdirs()
            writeText("x")
        }

    private suspend fun delete(vararg files: File): Boolean {
        val chaptersDao = mock<ChaptersDao> { onBlocking { getFilesUsedOnlyByBook("book") } doReturn files.map { it.path } }
        val scanPathDao =
            mock<ScanPathDao> { onBlocking { getAllPathsList() } doReturn listOf(ScanPathEntity(path = library.root.path)) }
        val torrentDao = mock<TorrentDownloadDao> { onBlocking { getAll() } doReturn emptyList() }
        val dispatchers = mock<AppDispatchers> { on { io } doReturn Dispatchers.Unconfined }
        return DeleteBookFilesUseCase(chaptersDao, scanPathDao, torrentDao, mock(), dispatchers)("book")
    }
}
