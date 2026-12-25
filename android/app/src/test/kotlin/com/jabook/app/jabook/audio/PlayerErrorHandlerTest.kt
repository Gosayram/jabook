package com.jabook.app.jabook.audio

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PlayerErrorHandlerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val terminalErrors = mutableListOf<String>()

    @Test
    fun `missing chapter - skips to the next existing file and prepares the idle player`() {
        val player = playerWith(File(folder.root, "1.mp3"), File(folder.root, "2.mp3"), folder.newFile("3.mp3"))

        fail(player)

        inOrder(player) {
            verify(player).seekTo(2, 0L)
            verify(player).prepare()
        }
        assertEquals(0, terminalErrors.size)
    }

    @Test
    fun `whole book missing - keeps the position and reports the error`() {
        val player = playerWith(File(folder.root, "1.mp3"), File(folder.root, "2.mp3"))

        fail(player)

        verify(player, never()).seekTo(any<Int>(), any<Long>())
        assertEquals(1, terminalErrors.size)
    }

    private fun fail(player: Player) =
        PlayerErrorHandler(
            scope = TestScope(),
            getActivePlayer = { player },
            getActualPlaylistSize = { player.mediaItemCount },
            getCurrentMetadata = { null },
            getCurrentBookId = { "book" },
            onTerminalError = { terminalErrors += it },
        ).handlePlayerError(PlaybackException("gone", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))

    private fun playerWith(vararg files: File): Player =
        mock {
            on { currentMediaItemIndex } doReturn 0
            on { mediaItemCount } doReturn files.size
            on { playbackState } doReturn Player.STATE_IDLE
            files.forEachIndexed { index, file ->
                on { getMediaItemAt(index) } doReturn MediaItem.fromUri(Uri.fromFile(file))
            }
        }
}
