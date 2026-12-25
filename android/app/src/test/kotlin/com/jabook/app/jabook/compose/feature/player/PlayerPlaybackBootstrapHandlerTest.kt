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

package com.jabook.app.jabook.compose.feature.player

import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.Chapter
import com.jabook.app.jabook.compose.feature.player.controller.AudioPlayerController
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.seconds

class PlayerPlaybackBootstrapHandlerTest {
    private val controller: AudioPlayerController = mock()
    private val snapshot = MutableStateFlow<RestoredBootstrapSnapshot?>(null)

    private fun handler(
        boundBookId: String?,
        controllerPositionMs: Long,
    ): PlayerPlaybackBootstrapHandler {
        whenever(controller.currentBookId).thenReturn(MutableStateFlow(boundBookId))
        whenever(controller.currentPosition).thenReturn(MutableStateFlow(controllerPositionMs))
        return PlayerPlaybackBootstrapHandler(
            bookId = "book-1",
            playerController = controller,
            userPreferencesRepository = mock(),
            booksRepository = mock(),
            restoredBootstrapSnapshot = snapshot,
            viewModelScope = TestScope(),
            loggerFactory = NoOpLoggerFactory,
            applyPlaybackSpeed = {},
        )
    }

    private fun state(
        chapterIndex: Int,
        chapters: List<Chapter> = emptyList(),
    ) = PlayerState.Active(
        book = Book.preview().copy(id = "book-1"),
        chapters = chapters.toPersistentList(),
        isPlaying = false,
        currentChapterIndex = chapterIndex,
        currentChapter = null,
        rewindInterval = 10,
        forwardInterval = 30,
        playbackSpeed = 1.0f,
        sleepTimerMode = PlayerSleepTimerMode.IDLE,
        sleepTimerRemainingSeconds = null,
        chapterRepeatMode = ChapterRepeatMode.OFF,
    )

    private fun saved(
        chapterIndex: Int,
        positionMs: Long,
    ) = RestoredBootstrapSnapshot(positionMs, chapterIndex, 1f, PlayerStateSnapshotPolicy.MODE_IDLE)

    @Test
    fun `unbound controller resumes from the saved position`() {
        snapshot.value = saved(chapterIndex = 3, positionMs = 483_121L)
        assertEquals(483_121L, handler(boundBookId = null, controllerPositionMs = 0L).resolveInitialPositionMs(state(3)))
    }

    @Test
    fun `saved position of another chapter is not applied`() {
        snapshot.value = saved(chapterIndex = 2, positionMs = 483_121L)
        assertEquals(0L, handler(boundBookId = null, controllerPositionMs = 0L).resolveInitialPositionMs(state(3)))
    }

    @Test
    fun `bound controller keeps its live position`() {
        snapshot.value = saved(chapterIndex = 3, positionMs = 1_000L)
        assertEquals(9_000L, handler(boundBookId = "book-1", controllerPositionMs = 9_000L).resolveInitialPositionMs(state(3)))
    }

    @Test
    fun `only the end of the last chapter starts the book over`() {
        val chapter = Chapter.preview().copy(duration = 60.seconds)
        val chapters = listOf(chapter, chapter)
        val handler = handler(boundBookId = null, controllerPositionMs = 0L)

        assertTrue(handler.startsOver(state(1, chapters), 60_000L))
        assertFalse(handler.startsOver(state(1, chapters), 30_000L))
        assertFalse(handler.startsOver(state(0, chapters), 60_000L))
        assertFalse(handler.startsOver(state(0), 0L))
    }
}
