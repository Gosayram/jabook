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

import android.content.Context
import com.jabook.app.jabook.compose.domain.model.BookmarkItem
import com.jabook.app.jabook.compose.domain.model.SleepTimerState
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

/**
 * Bookmarks used to live outside the player state: the sheet, seekbar markers and count read an
 * always-empty `state.bookmarks`, and the WhileSubscribed bookmarks flow had no subscriber, so a
 * note save could not find its bookmark. Collecting the player state must subscribe to bookmarks.
 */
class PlayerUiStateBookmarksTest {
    @Test
    fun `collecting the player state subscribes to bookmarks`() =
        runTest {
            var subscribed = false
            val never = flow<Nothing> { awaitCancellation() }
            val state =
                buildPlayerUiState(
                    scope = backgroundScope,
                    context = mock<Context>(),
                    bookId = "book-1",
                    initialChapterIndexOverride = null,
                    bookFlow = never,
                    chaptersFlow = never,
                    isPlaying = MutableStateFlow(false),
                    currentChapterIndex = MutableStateFlow(0),
                    controllerBookId = MutableStateFlow(null),
                    preferences = never,
                    playbackSpeed = never,
                    sleepTimerState = MutableStateFlow(SleepTimerState.Idle),
                    chapterRepeatMode = MutableStateFlow(ChapterRepeatMode.OFF),
                    restoredBootstrapSnapshot = MutableStateFlow(null),
                    isPlaybackRestoreReady = MutableStateFlow(false),
                    themeColors = MutableStateFlow(null),
                    lyrics = MutableStateFlow(null),
                    bookmarks = MutableStateFlow(emptyList<BookmarkItem>()).onStart { subscribed = true },
                )

            backgroundScope.launch { state.collect {} }
            runCurrent()

            assertTrue(subscribed)
        }
}
