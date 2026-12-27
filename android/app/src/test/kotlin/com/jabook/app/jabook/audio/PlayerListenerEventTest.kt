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

import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/**
 * Tests for PlayerListener event handling.
 *
 * Verifies that:
 * - onEvents() handles correct playback state changes
 * - Playback state changes are properly handled
 */
@RunWith(RobolectricTestRunner::class)
class PlayerListenerEventTest {
    @Test
    fun `PlayerListener can be instantiated with required parameters`() {
        // This test verifies that PlayerListener constructor works
        // Full behavior testing requires more complex mocking of coroutines

        // Arrange - create minimal dependencies
        val context: android.content.Context = mock()

        // Assert we can reference all required lambdas
        val listener =
            PlayerListener(
                context = context,
                getActivePlayer = { error("Not used in constructor test") },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                setLastCompletedTrackIndex = { },
                getLastCompletedTrackIndex = { -1 },
                getActualPlaylistSize = { 0 },
                updateActualTrackIndex = { },
                isPlaylistLoading = { false },
            )

        val playerListener: Player.Listener = listener
        assertEquals(listener, playerListener)
    }

    @Test
    fun `PlayerListener implements Player Listener interface`() {
        // Verify that PlayerListener is a proper Player.Listener
        val context: android.content.Context = mock()

        val listener =
            PlayerListener(
                context = context,
                getActivePlayer = { error("Not used in interface test") },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                setLastCompletedTrackIndex = { },
                getLastCompletedTrackIndex = { -1 },
                getActualPlaylistSize = { 0 },
                updateActualTrackIndex = { },
                isPlaylistLoading = { false },
            )

        // Assert that listener conforms to Player.Listener
        val playerListener: Player.Listener = listener
        assertEquals(listener, playerListener)
    }

    @Test
    fun `Player STATE constants are available`() {
        // Verify that we can access player state constants used by PlayerListener
        assertEquals(1, Player.STATE_IDLE)
        assertEquals(2, Player.STATE_BUFFERING)
        assertEquals(3, Player.STATE_READY)
        assertEquals(4, Player.STATE_ENDED)
    }

    @Test
    fun `Player EVENT constants are available for event checking`() {
        // Verify key event constants that PlayerListener checks
        assertEquals(4, Player.EVENT_PLAYBACK_STATE_CHANGED)
        assertEquals(5, Player.EVENT_PLAY_WHEN_READY_CHANGED)
        assertEquals(6, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)
        assertEquals(7, Player.EVENT_IS_PLAYING_CHANGED)
    }

    @Test
    fun `onMediaItemTransition saves position when sleep timer ends on auto transition`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        whenever(player.currentMediaItemIndex).thenReturn(2)

        var savedPositionCalls = 0
        var cancelSleepTimerCalls = 0
        var timerExpiredCalls = 0
        var markSleepTimerPauseCalls = 0

        val listener =
            PlayerListener(
                context = context,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { true },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { cancelSleepTimerCalls++ },
                sendTimerExpiredEvent = { timerExpiredCalls++ },
                markSleepTimerPause = { markSleepTimerPauseCalls++ },
                saveCurrentPosition = { savedPositionCalls++ },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                setLastCompletedTrackIndex = { },
                getLastCompletedTrackIndex = { -1 },
                getActualPlaylistSize = { 10 },
                updateActualTrackIndex = { },
                isPlaylistLoading = { false },
            )

        listener.onMediaItemTransition(
            MediaItem.Builder().setMediaId("chapter-3").build(),
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
        )

        assertEquals(1, savedPositionCalls)
        assertEquals(1, cancelSleepTimerCalls)
        assertEquals(1, timerExpiredCalls)
        assertEquals(1, markSleepTimerPauseCalls)
        verify(player).playWhenReady = false
    }

    @Test
    fun `onMediaItemTransition expires sleep timer on repeated chapter`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        whenever(player.currentMediaItemIndex).thenReturn(2)
        var savedPositionCalls = 0
        var cancelSleepTimerCalls = 0
        var timerExpiredCalls = 0

        val listener =
            PlayerListener(
                context = context,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { true },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { cancelSleepTimerCalls++ },
                sendTimerExpiredEvent = { timerExpiredCalls++ },
                saveCurrentPosition = { savedPositionCalls++ },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                getActualPlaylistSize = { 10 },
            )

        listener.onMediaItemTransition(
            MediaItem.Builder().setMediaId("chapter-3").build(),
            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
        )

        assertEquals(1, savedPositionCalls)
        assertEquals(1, cancelSleepTimerCalls)
        assertEquals(1, timerExpiredCalls)
        verify(player).playWhenReady = false
    }

    @Test
    fun `onMediaItemTransition does not save position for manual transition with sleep timer`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        whenever(player.currentMediaItemIndex).thenReturn(2)

        var savedPositionCalls = 0
        var markSleepTimerPauseCalls = 0

        val listener =
            PlayerListener(
                context = context,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { true },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                markSleepTimerPause = { markSleepTimerPauseCalls++ },
                saveCurrentPosition = { savedPositionCalls++ },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                setLastCompletedTrackIndex = { },
                getLastCompletedTrackIndex = { -1 },
                getActualPlaylistSize = { 10 },
                updateActualTrackIndex = { },
                isPlaylistLoading = { false },
            )

        listener.onMediaItemTransition(
            MediaItem.Builder().setMediaId("chapter-3").build(),
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
        )

        assertEquals(0, savedPositionCalls)
        assertEquals(0, markSleepTimerPauseCalls)
        verify(player, never()).playWhenReady = false
    }

    @Test
    fun `idle event does not schedule a second retry after player error callback`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        val error =
            ExoPlaybackException.createForSource(
                java.io.IOException("Network failed"),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            )
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_PLAYBACK_STATE_CHANGED).build())
        whenever(player.playbackState).thenReturn(Player.STATE_IDLE)
        whenever(player.playerError).thenReturn(error)
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(player.playWhenReady).thenReturn(true)
        val testScope = TestScope(UnconfinedTestDispatcher())

        val listener =
            PlayerListener(
                context = context,
                coroutineScope = testScope,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                getActualPlaylistSize = { 1 },
            )

        listener.onPlayerError(error)
        listener.onEvents(player, events)
        testScope.testScheduler.advanceUntilIdle()

        verify(player).prepare()
    }

    @Test
    fun `retry is cancelled when playback is paused before its delay`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        val error =
            ExoPlaybackException.createForSource(
                java.io.IOException("Network failed"),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            )
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(player.playWhenReady).thenReturn(true)
        val testScope = TestScope(UnconfinedTestDispatcher())

        val listener =
            PlayerListener(
                context = context,
                coroutineScope = testScope,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                getActualPlaylistSize = { 1 },
            )

        listener.onPlayerError(error)
        whenever(player.playWhenReady).thenReturn(false)
        testScope.testScheduler.advanceUntilIdle()

        verify(player, never()).prepare()
    }

    @Test
    fun `error 5001 triggers one-shot fallback without processors`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        val error =
            ExoPlaybackException.createForSource(
                java.io.IOException("Unhandled input format: AudioFormat[sampleRate=44100]"),
                PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            )
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(player.playWhenReady).thenReturn(true)
        val testScope = TestScope(UnconfinedTestDispatcher())

        var fallbackCalls = 0
        val listener =
            PlayerListener(
                context = context,
                coroutineScope = testScope,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                getActualPlaylistSize = { 1 },
                retryWithoutProcessors = {
                    // Simulates PlayerConfigurator's one-shot guard.
                    fallbackCalls++
                    fallbackCalls == 1
                },
            )

        listener.onPlayerError(error)
        // Second 5001 on the same player build: the handler consults the callback again
        // (fallbackCalls == 2) but it declines (one fallback per player build), so no
        // second rebuild happens and playback recovery proceeds without prepare().
        listener.onPlayerError(error)
        testScope.testScheduler.advanceUntilIdle()

        assertEquals(2, fallbackCalls)
        verify(player, never()).prepare()
    }

    @Test
    fun `error 5001 falls through to skip policy when fallback declines`() {
        val context: android.content.Context = mock()
        val player: ExoPlayer = mock()
        val error =
            ExoPlaybackException.createForSource(
                java.io.IOException("Unhandled input format"),
                PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            )
        whenever(player.currentMediaItemIndex).thenReturn(0)
        whenever(player.currentMediaItem).thenReturn(null)
        whenever(player.mediaItemCount).thenReturn(5)
        val nextTrack =
            androidx.media3.common.MediaItem
                .fromUri("https://example.org/2.mp3")
        whenever(player.getMediaItemAt(1)).thenReturn(nextTrack)
        whenever(player.playWhenReady).thenReturn(true)
        val testScope = TestScope(UnconfinedTestDispatcher())

        val listener =
            PlayerListener(
                context = context,
                coroutineScope = testScope,
                getActivePlayer = { player },
                getIsBookCompleted = { false },
                setIsBookCompleted = { },
                getSleepTimerEndOfChapter = { false },
                getSleepTimerEndOfTrack = { false },
                cancelSleepTimer = { },
                sendTimerExpiredEvent = { },
                saveCurrentPosition = { },
                getEmbeddedArtworkPath = { null },
                setEmbeddedArtworkPath = { },
                getCurrentMetadata = { null },
                getActualPlaylistSize = { 5 },
                retryWithoutProcessors = { false },
            )

        listener.onPlayerError(error)
        testScope.testScheduler.advanceUntilIdle()

        // Declined fallback → legacy policy: skip to next track (the production bug
        // behaviour when the chain rejects every track's format).
        verify(player).seekTo(1, 0L)
    }
}
