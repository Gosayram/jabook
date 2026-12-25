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

package com.jabook.app.jabook.audio

import com.jabook.app.jabook.audio.data.repository.ListeningSessionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class ListeningSessionTrackerTest {
    private val repository: ListeningSessionRepository = mock()
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    @Test
    fun `onPlaybackStarted creates single active session for same book`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1")

            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 10_000L },
                    getCurrentSpeed = { 1.25f },
                    getCurrentChapterIndex = { 2 },
                    getIsPlaying = { true },
                )

            tracker.onPlaybackStarted()
            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()

            verify(repository, times(1)).startSession(
                bookId = eq("book-1"),
                positionStartMs = eq(10_000L),
                speedFactor = eq(1.25f),
                chapterIndex = eq(2),
                startedAt = any(),
            )
        }

    @Test
    fun `onPlaybackStopped finishes active session when listen floor is met`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1")

            var nowMs = 0L
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 0L },
                    getCurrentSpeed = { 1.5f },
                    getCurrentChapterIndex = { 4 },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                    getCurrentDurationMs = { 600_000L },
                )

            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            nowMs = 200_000L // 1.5x: 300 s of the book
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            verify(repository, times(1)).finishSession(
                sessionId = eq("session-1"),
                positionEndMs = eq(300_000L),
                speedFactor = eq(1.5f),
                chapterIndex = eq(4),
                endedAt = any(),
            )
        }

    @Test
    fun `onPlaybackStopped discards session below min listen floor`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1")

            var nowMs = 0L
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 0L },
                    getCurrentSpeed = { 1.5f },
                    getCurrentChapterIndex = { 4 },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                    getCurrentDurationMs = { 600_000L },
                )

            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            nowMs = 10_000L
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            verify(repository, times(1)).discardSession(sessionId = eq("session-1"))
            verify(repository, never()).finishSession(
                any(),
                any(),
                any(),
                any(),
                any(),
            )
        }

    @Test
    fun `every sitting of the same chapter counts`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1", "session-2", "session-3")

            var nowMs = 0L
            var chapterIndex = 4
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 0L },
                    getCurrentSpeed = { 1f },
                    getCurrentChapterIndex = { chapterIndex },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                    getCurrentDurationMs = { 600_000L },
                )

            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            nowMs = 300_000L
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            // Second sitting of the same chapter is real listening time too.
            nowMs = 300_000L
            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            nowMs = 590_000L
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            // Different chapter.
            chapterIndex = 5
            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            nowMs = 890_000L
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            verify(repository, times(3)).finishSession(
                any(),
                any(),
                any(),
                any(),
                any(),
            )
            verify(repository, never()).discardSession(any())
        }

    @Test
    fun `onPlaybackStopped discards a session that is still starting`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1")

            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 45_000L },
                    getCurrentSpeed = { 1.5f },
                    getCurrentChapterIndex = { 4 },
                    getIsPlaying = { true },
                )

            tracker.onPlaybackStarted()
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            verify(repository).discardSession(sessionId = eq("session-1"))
            verify(repository, never()).finishSession(
                any(),
                any(),
                any(),
                any(),
                any(),
            )
        }

    @Test
    fun `session close survives service scope cancellation`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenReturn("session-1")
            val serviceScope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + dispatcher)
            var nowMs = 0L
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = serviceScope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 0L },
                    getCurrentSpeed = { 1.5f },
                    getCurrentChapterIndex = { 4 },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                    getCurrentDurationMs = { 600_000L },
                )

            tracker.onPlaybackStarted()
            advanceUntilIdle()
            nowMs = 200_000L
            tracker.onPlaybackStopped("on_destroy")
            serviceScope.cancel()
            advanceUntilIdle()

            verify(repository).finishSession(
                sessionId = eq("session-1"),
                positionEndMs = eq(300_000L),
                speedFactor = eq(1.5f),
                chapterIndex = eq(4),
                endedAt = any(),
            )
        }

    @Test
    fun `onPlaybackStarted ignores blank book id`() =
        runTest(dispatcher) {
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { " " },
                    getCurrentPositionMs = { 1_000L },
                    getCurrentSpeed = { 1f },
                    getCurrentChapterIndex = { 0 },
                    getIsPlaying = { true },
                )

            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()

            verify(repository, never()).startSession(
                any(),
                any(),
                any(),
                any(),
                any(),
            )
        }

    @Test
    fun `late session creation for replaced book is discarded`() =
        runTest(dispatcher) {
            whenever(
                repository.startSession(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                ),
            ).thenAnswer { invocation -> "session-${invocation.getArgument<String>(0)}" }
            var bookId = "book-a"
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { bookId },
                    getCurrentPositionMs = { 10_000L },
                    getCurrentSpeed = { 1f },
                    getCurrentChapterIndex = { 0 },
                    getIsPlaying = { true },
                )

            tracker.onPlaybackStarted()
            bookId = "book-b"
            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()

            verify(repository).discardSession(sessionId = eq("session-book-a"))
        }

    @Test
    fun `counts played time across chapters and skips pauses in playback`() =
        runTest(dispatcher) {
            whenever(repository.startSession(any(), any(), any(), any(), any())).thenReturn("session-1")
            var nowMs = 0L
            var positionMs = 590_000L
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { positionMs },
                    getCurrentSpeed = { 1f },
                    getCurrentChapterIndex = { 0 },
                    getCurrentDurationMs = { 600_000L },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                )

            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()
            positionMs = 50_000L // the next chapter: its position starts from zero
            nowMs = 60_000L
            tracker.onIsPlayingChanged(false) // a call holds the audio focus
            nowMs = 500_000L
            tracker.onIsPlayingChanged(true)
            nowMs = 540_000L
            tracker.onPlaybackStopped("pause")
            scope.advanceUntilIdle()

            verify(repository).finishSession(
                sessionId = eq("session-1"),
                positionEndMs = eq(590_000L + 100_000L),
                speedFactor = eq(1f),
                chapterIndex = eq(0),
                endedAt = any(),
            )
        }

    @Test
    fun `checkpoint saves the open session once per minute heard`() =
        runTest(dispatcher) {
            whenever(repository.startSession(any(), any(), any(), any(), any())).thenReturn("session-1")
            var nowMs = 0L
            val tracker =
                ListeningSessionTracker(
                    repository = repository,
                    scope = scope,
                    ioDispatcher = dispatcher,
                    getCurrentBookId = { "book-1" },
                    getCurrentPositionMs = { 10_000L },
                    getCurrentSpeed = { 1f },
                    getCurrentChapterIndex = { 0 },
                    getIsPlaying = { true },
                    nowMs = { nowMs },
                )
            tracker.onPlaybackStarted()
            scope.advanceUntilIdle()

            listOf(5_000L, 60_000L, 65_000L).forEach {
                nowMs = it
                tracker.checkpoint()
            }
            scope.advanceUntilIdle()

            verify(repository, times(1)).checkpointSession(
                sessionId = eq("session-1"),
                positionEndMs = eq(70_000L),
                speedFactor = eq(1f),
                updatedAt = any(),
            )
        }
}
