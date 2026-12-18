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

import android.content.Context
import android.content.Intent
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.data.preferences.SleepTimerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@org.junit.experimental.categories.Category(com.jabook.app.jabook.test.SlowTest::class)
class SleepTimerManagerTest {
    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        timerPrefs().edit().clear().apply()
    }

    @After
    fun tearDown() {
        timerPrefs().edit().clear().apply()
        Dispatchers.resetMain()
    }

    @Test
    fun `notifyTimerExpired broadcasts the player expiry action`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            var broadcast: Intent? = null
            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = { broadcast = it },
                )

            manager.notifyTimerExpired()

            assertEquals(SleepTimerManager.ACTION_SLEEP_TIMER_EXPIRED, broadcast?.action)
            assertEquals(context.packageName, broadcast?.`package`)
        }

    @Test
    fun `fixed timer expiry with fader pauses playback while player is still playing`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            // Fade-out only lowers volume: the player still reports playing when the fade completes.
            whenever(player.isPlaying).thenReturn(true)
            var broadcast: Intent? = null
            val fader = AudioFader(VolumeWriteCoordinator()).apply { fadeDurationMs = 0L }
            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = { broadcast = it },
                    audioFader = fader,
                )
            manager.setSleepTimerMinutes(30)

            manager.expireFixedTimerForTesting()

            verify(player).playWhenReady = false
            assertFalse(manager.isSleepTimerActive())
            assertEquals(SleepTimerManager.ACTION_SLEEP_TIMER_EXPIRED, broadcast?.action)
        }

    @Test
    fun `active player swap moves the listener and resumes the countdown on the new player`() =
        runTest(testDispatcher) {
            val oldPlayer = mock<ExoPlayer>()
            val newPlayer = mock<ExoPlayer>()
            whenever(oldPlayer.isPlaying).thenReturn(false)
            whenever(newPlayer.isPlaying).thenReturn(true)
            var active = oldPlayer
            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { active },
                    sendBroadcast = {},
                )
            // Crossfade/DSP rebuild: the old player was paused, the new one plays.
            manager.setSleepTimerMinutes(30)

            active = newPlayer
            manager.onActivePlayerChanged()

            verify(oldPlayer).removeListener(any())
            verify(newPlayer).addListener(any())
            val pausedFlag = timerPrefs().getBoolean(SleepTimerPersistence.KEY_PAUSED, true)
            assertFalse("countdown must run while the new player plays", pausedFlag)
            manager.cancelSleepTimer()
        }

    @Test
    fun `restoreTimerState keeps paused remaining time after process death`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            manager.setSleepTimerMinutes(2)

            // Simulate stale absolute end time from previous process;
            // paused remaining time must be the source of truth.
            timerPrefs()
                .edit()
                .putLong(SleepTimerPersistence.KEY_END_TIME, System.currentTimeMillis() - 10_000L)
                .apply()

            val restoredManager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            restoredManager.restoreTimerState()

            val remainingSeconds = restoredManager.getSleepTimerRemainingSeconds()
            assertNotNull(remainingSeconds)
            assertTrue(remainingSeconds in 119..120)
            assertTrue(restoredManager.isSleepTimerActive())
        }

    @Test
    fun `triggerShakeForTesting ignores duplicate shakes in debounce window`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            manager.setSleepTimerMinutes(1)
            val beforeExtension = manager.getSleepTimerRemainingSeconds()
            assertEquals(60, beforeExtension)

            manager.triggerShakeForTesting(nowMillis = 1_000L)
            advanceUntilIdle()
            val firstExtension = manager.getSleepTimerRemainingSeconds()

            manager.triggerShakeForTesting(nowMillis = 1_500L) // within 2s debounce
            advanceUntilIdle()
            val secondExtension = manager.getSleepTimerRemainingSeconds()

            assertEquals(360, firstExtension)
            assertEquals(firstExtension, secondExtension)
        }

    @Test
    fun `triggerShakeForTesting does not extend timer when shake-to-extend is disabled`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                    isShakeToExtendEnabled = { false },
                )

            manager.setSleepTimerMinutes(1)
            manager.triggerShakeForTesting(nowMillis = 1_000L)
            advanceUntilIdle()

            assertEquals(60, manager.getSleepTimerRemainingSeconds())
        }

    @Test
    fun `triggerShakeForTesting does not extend timer in power save mode`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                    isPowerSaveModeEnabled = { true },
                )

            manager.setSleepTimerMinutes(1)
            manager.triggerShakeForTesting(nowMillis = 1_000L)
            advanceUntilIdle()

            assertEquals(60, manager.getSleepTimerRemainingSeconds())
        }

    @Test
    fun `triggerShakeForTesting rounds remaining minutes up when extending`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            manager.restoreFromDataStoreState(
                SleepTimerState
                    .newBuilder()
                    .setMode(SleepTimerMode.FIXED_DURATION.name)
                    .setIsPaused(true)
                    .setPausedRemainingMs(61_000L)
                    .build(),
            )
            assertEquals(61, manager.getSleepTimerRemainingSeconds())

            manager.triggerShakeForTesting(nowMillis = 1_000L)
            advanceUntilIdle()

            // ceil(61/60) = 2 → 2 + 5 = 7 minutes, old integer division lost 59s
            assertEquals(420, manager.getSleepTimerRemainingSeconds())
        }

    @Test
    fun `restoreTimerState restores end of chapter mode`() =
        runTest(testDispatcher) {
            timerPrefs()
                .edit()
                .putLong(SleepTimerPersistence.KEY_END_TIME, 0L)
                .putBoolean(SleepTimerPersistence.KEY_END_OF_CHAPTER, true)
                .putString(SleepTimerPersistence.KEY_MODE, SleepTimerMode.CHAPTER_END.name)
                .putBoolean(SleepTimerPersistence.KEY_PAUSED, false)
                .putLong(SleepTimerPersistence.KEY_PAUSED_REMAINING_MILLIS, SleepTimerPersistence.NO_REMAINING_MILLIS)
                .apply()

            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            manager.restoreTimerState()

            assertTrue(manager.isSleepTimerActive())
            assertEquals(null, manager.getSleepTimerRemainingSeconds())
        }

    @Test
    fun `restoreFromDataStoreState keeps end of chapter timer active`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)
            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            manager.restoreFromDataStoreState(
                SleepTimerState.newBuilder().setMode(SleepTimerMode.CHAPTER_END.name).build(),
            )

            assertTrue(manager.isSleepTimerActive())
            assertTrue(manager.sleepTimerEndOfChapter)
        }

    @Test
    fun `setSleepTimerMinutes with non-positive duration clears prior timer`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)
            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            manager.setSleepTimerEndOfTrack()

            manager.setSleepTimerMinutes(0)

            assertTrue(!manager.isSleepTimerActive())
        }

    @Test
    fun `set end of track survives process recreation`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val creator =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            creator.setSleepTimerEndOfTrack()

            val restored =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            restored.restoreTimerState()

            assertTrue(restored.isSleepTimerActive())
            assertTrue(restored.sleepTimerEndOfTrack)
            assertEquals(null, restored.getSleepTimerRemainingSeconds())
        }

    @Test
    fun `set end of chapter survives process recreation without fixed timer listener`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val creator =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            creator.setSleepTimerEndOfChapter()

            val restored =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            restored.restoreTimerState()

            assertTrue(restored.isSleepTimerActive())
            assertEquals(null, restored.getSleepTimerRemainingSeconds())
            verify(player, never()).addListener(org.mockito.kotlin.any())
        }

    @Test
    fun `restored paused timer resumes and updates persisted paused flag on playback resume`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val creator =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            creator.setSleepTimerMinutes(2)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            manager.restoreTimerState()

            val listenerCaptor = argumentCaptor<androidx.media3.common.Player.Listener>()
            verify(player, atLeastOnce()).addListener(listenerCaptor.capture())
            val listener = listenerCaptor.lastValue

            listener.onIsPlayingChanged(true)
            // Not advanceUntilIdle(): the countdown reads Robolectric's SystemClock, which virtual time does not
            // move, so its 500 ms tick loop never ends and the call spun forever (CI test task hit its 20-min timeout).
            runCurrent()

            val pausedFlag = timerPrefs().getBoolean(SleepTimerPersistence.KEY_PAUSED, true)
            assertTrue(!pausedFlag)
            assertNotNull(manager.getSleepTimerRemainingSeconds())
            manager.cancelSleepTimer()
            creator.cancelSleepTimer()
        }

    @Test
    fun `cancelling timer removes listener from player that registered it`() =
        runTest(testDispatcher) {
            val initialPlayer = mock<ExoPlayer>()
            val replacementPlayer = mock<ExoPlayer>()
            whenever(initialPlayer.isPlaying).thenReturn(false)
            whenever(replacementPlayer.isPlaying).thenReturn(false)
            var activePlayer = initialPlayer

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { activePlayer },
                    sendBroadcast = {},
                )

            manager.setSleepTimerMinutes(1)
            activePlayer = replacementPlayer
            manager.cancelSleepTimer()

            verify(initialPlayer).removeListener(any())
            verify(replacementPlayer, never()).removeListener(any())
        }

    @Test
    fun `replacement timer blocks stale callback from updating state`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)
            var broadcastCount = 0

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = { broadcastCount++ },
                )

            // Set first timer, then replace with a second one
            manager.setSleepTimerMinutes(1)
            manager.setSleepTimerMinutes(2)

            // First timer's generation is now stale; notifyTimerExpired should not double-fire
            // (only one broadcast from the explicit call below)
            manager.notifyTimerExpired()
            assertEquals(1, broadcastCount)
        }

    @Test
    fun `end of chapter mode expiry sends broadcast`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)
            var broadcast: Intent? = null

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = { broadcast = it },
                )

            manager.setSleepTimerEndOfChapter()
            assertTrue(manager.isSleepTimerActive())
            assertTrue(manager.sleepTimerEndOfChapter)

            manager.notifyTimerExpired()
            assertEquals(SleepTimerManager.ACTION_SLEEP_TIMER_EXPIRED, broadcast?.action)
        }

    @Test
    fun `end of track mode expiry sends broadcast`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)
            var broadcast: Intent? = null

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = { broadcast = it },
                )

            manager.setSleepTimerEndOfTrack()
            assertTrue(manager.isSleepTimerActive())
            assertTrue(manager.sleepTimerEndOfTrack)

            manager.notifyTimerExpired()
            assertEquals(SleepTimerManager.ACTION_SLEEP_TIMER_EXPIRED, broadcast?.action)
        }

    @Test
    fun `persistence round-trip preserves fixed duration timer state`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val original =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            original.setSleepTimerMinutes(5)
            val beforePersist = original.getSleepTimerRemainingSeconds()

            val restored =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            restored.restoreTimerState()

            assertTrue(restored.isSleepTimerActive())
            val afterRestore = restored.getSleepTimerRemainingSeconds()
            assertNotNull(afterRestore)
            // Allow 2s tolerance due to time elapsed between set and restore
            assertTrue(afterRestore in (beforePersist!! - 2)..beforePersist)
        }

    @Test
    fun `persistence round-trip preserves end of chapter mode`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val original =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            original.setSleepTimerEndOfChapter()

            val restored =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )
            restored.restoreTimerState()

            assertTrue(restored.isSleepTimerActive())
            assertTrue(restored.sleepTimerEndOfChapter)
        }

    @Test
    fun `setSleepTimerEndOfChapterOrFallback uses chapter mode when supported`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            val usedChapterMode = manager.setSleepTimerEndOfChapterOrFallback(hasChapterModeSupport = true)
            assertTrue(usedChapterMode)
            assertTrue(manager.sleepTimerEndOfChapter)
        }

    @Test
    fun `setSleepTimerEndOfChapterOrFallback falls back to track mode`() =
        runTest(testDispatcher) {
            val player = mock<ExoPlayer>()
            whenever(player.isPlaying).thenReturn(false)

            val manager =
                SleepTimerManager(
                    context = context,
                    packageName = context.packageName,
                    playerServiceScope = this,
                    getActivePlayer = { player },
                    sendBroadcast = {},
                )

            val usedChapterMode = manager.setSleepTimerEndOfChapterOrFallback(hasChapterModeSupport = false)
            assertFalse(usedChapterMode)
            assertTrue(manager.sleepTimerEndOfTrack)
        }

    private fun timerPrefs() = context.getSharedPreferences(SleepTimerPersistence.PREFS_NAME, Context.MODE_PRIVATE)
}
