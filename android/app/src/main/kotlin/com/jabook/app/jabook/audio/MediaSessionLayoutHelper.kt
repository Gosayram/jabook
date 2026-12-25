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
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import com.jabook.app.jabook.R
import com.jabook.app.jabook.util.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Manages MediaSession custom layout updates with debouncing.
 *
 * Extracted from AudioPlayerService to reduce its size and isolate
 * the responsibility of building and updating the MediaSession custom layout
 * (rewind/forward command buttons).
 *
 * Follows the Rhythm pattern for debounced layout updates to prevent flickering.
 *
 * @param context Application context for string resources
 * @param scope Coroutine scope for async operations
 * @param getSession Function to get the current MediaSession (nullable)
 */
@OptIn(UnstableApi::class)
internal class MediaSessionLayoutHelper(
    private val context: Context,
    private val scope: CoroutineScope,
    private val getSession: () -> MediaSession?,
    private val getSpeed: () -> Float = { 1f },
    // Minutes left, -1 for "end of chapter", null when no sleep timer runs.
    private val getSleepTimerState: () -> Int? = { null },
) {
    private var lastRewindSeconds: Int? = null
    private var lastForwardSeconds: Int? = null
    private var updateLayoutJob: Job? = null

    /**
     * Updates MediaSession custom layout if rewind/forward durations changed.
     * Uses smart comparison to skip no-op updates.
     */
    fun updateSmart(
        rewindSeconds: Int,
        forwardSeconds: Int,
    ) {
        val session = getSession() ?: return
        try {
            if (rewindSeconds == lastRewindSeconds && forwardSeconds == lastForwardSeconds) {
                LogUtils.d(TAG, "Custom layout state unchanged, skipping update")
                return
            }
            lastRewindSeconds = rewindSeconds
            lastForwardSeconds = forwardSeconds
            applyLayout(session, rewindSeconds, forwardSeconds)
        } catch (e: Exception) {
            LogUtils.e(TAG, "Error in smart custom layout update", e)
        }
    }

    /**
     * Schedules a debounced layout update (150ms delay by default).
     * Cancels any previously pending update.
     */
    fun scheduleUpdate(
        rewindSeconds: Int,
        forwardSeconds: Int,
        delayMs: Int = 150,
    ) {
        updateLayoutJob?.cancel()
        updateLayoutJob =
            scope.launch {
                delay(delayMs.toLong())
                updateSmart(rewindSeconds, forwardSeconds)
            }
    }

    /**
     * Forces an immediate layout update without debouncing.
     * Used for initial setup.
     */
    fun forceUpdate(
        rewindSeconds: Int,
        forwardSeconds: Int,
    ) {
        scope.launch {
            updateSmart(rewindSeconds, forwardSeconds)
        }
    }

    /**
     * Sets the initial CustomLayout for MediaSession.
     * Called after MediaController initialization.
     */
    fun setInitialLayout() {
        val session = getSession() ?: return
        try {
            val defaultRewind = 10
            val defaultForward = 30
            lastRewindSeconds = defaultRewind
            lastForwardSeconds = defaultForward
            applyLayout(session, defaultRewind, defaultForward)
            LogUtils.d(TAG, "Initial CustomLayout set - Rewind: ${defaultRewind}s, Forward: ${defaultForward}s")
        } catch (e: Exception) {
            LogUtils.e(TAG, "Error setting initial CustomLayout", e)
        }
    }

    /** Re-applies the layout so speed/sleep-timer buttons show the current state. */
    fun refresh() {
        val session = getSession() ?: return
        scope.launch {
            runCatching { applyLayout(session, lastRewindSeconds ?: 10, lastForwardSeconds ?: 30) }
                .onFailure { LogUtils.e(TAG, "Error refreshing layout", it) }
        }
    }

    /** Cancels any pending debounced update. Call during cleanup. */
    fun release() {
        updateLayoutJob?.cancel()
        updateLayoutJob = null
    }

    private fun applyLayout(
        session: MediaSession,
        rewindSeconds: Int,
        forwardSeconds: Int,
    ) {
        val rewindButton =
            CommandButton
                .Builder(seekBackIcon(rewindSeconds))
                .setDisplayName(context.getString(R.string.seekBackwardDescription, rewindSeconds))
                .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .setSlots(CommandButton.SLOT_BACK)
                .build()

        val forwardButton =
            CommandButton
                .Builder(seekForwardIcon(forwardSeconds))
                .setDisplayName(context.getString(R.string.seekForwardDescription, forwardSeconds))
                .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .setSlots(CommandButton.SLOT_FORWARD)
                .build()

        // Chapter skip as custom commands: with seek buttons in the primary back/forward slots,
        // Media3 drops ACTION_SKIP_TO_PREVIOUS/NEXT from the platform session, so Android Auto
        // showed no chapter navigation at all. Custom actions reach the car's side slots/overflow.
        val prevChapterButton =
            CommandButton
                .Builder(CommandButton.ICON_PREVIOUS)
                .setDisplayName(context.getString(R.string.previousChapter))
                .setSessionCommand(SessionCommand(AudioPlayerLibrarySessionCallback.CUSTOM_COMMAND_PREVIOUS_CHAPTER, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build()

        val nextChapterButton =
            CommandButton
                .Builder(CommandButton.ICON_NEXT)
                .setDisplayName(context.getString(R.string.nextChapter))
                .setSessionCommand(SessionCommand(AudioPlayerLibrarySessionCallback.CUSTOM_COMMAND_NEXT_CHAPTER, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build()

        val speed = getSpeed()
        val speedButton =
            CommandButton
                .Builder(speedIcon(speed))
                .setDisplayName(context.getString(R.string.carPlaybackSpeed, formatSpeed(speed)))
                .setSessionCommand(SessionCommand(AudioPlayerLibrarySessionCallback.CUSTOM_COMMAND_CYCLE_SPEED, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()

        val sleepState = getSleepTimerState()
        val sleepButton =
            CommandButton
                .Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(R.drawable.ic_timer)
                .setDisplayName(
                    when {
                        sleepState == null -> context.getString(R.string.carSleepTimerOff)
                        sleepState < 0 -> context.getString(R.string.carSleepTimerEndOfChapter)
                        else -> context.getString(R.string.carSleepTimerMinutes, sleepState)
                    },
                ).setSessionCommand(SessionCommand(AudioPlayerLibrarySessionCallback.CUSTOM_COMMAND_CYCLE_SLEEP_TIMER, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()

        // ponytail: 1.11 setSlots fully controls per-surface placement (notification/Auto/overflow);
        // Proto slot filtering in AudioPlayerNotificationProvider honored only when slots ignored (legacy OEM).
        session.setMediaButtonPreferences(
            listOf(rewindButton, forwardButton, prevChapterButton, nextChapterButton, speedButton, sleepButton),
        )
        LogUtils.d(TAG, "Updated media button preferences - Rewind: ${rewindSeconds}s, Forward: ${forwardSeconds}s")
    }

    // Numbered icons ("15", "30") tell the driver the jump size; other steps fall back to plain arrows.
    private fun seekBackIcon(seconds: Int): Int =
        when (seconds) {
            5 -> CommandButton.ICON_SKIP_BACK_5
            10 -> CommandButton.ICON_SKIP_BACK_10
            15 -> CommandButton.ICON_SKIP_BACK_15
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }

    private fun seekForwardIcon(seconds: Int): Int =
        when (seconds) {
            5 -> CommandButton.ICON_SKIP_FORWARD_5
            10 -> CommandButton.ICON_SKIP_FORWARD_10
            15 -> CommandButton.ICON_SKIP_FORWARD_15
            30 -> CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_FORWARD
        }

    private fun speedIcon(speed: Float): Int =
        when (Math.round(speed * 100)) {
            100 -> CommandButton.ICON_PLAYBACK_SPEED_1_0
            150 -> CommandButton.ICON_PLAYBACK_SPEED_1_5
            200 -> CommandButton.ICON_PLAYBACK_SPEED_2_0
            else -> CommandButton.ICON_PLAYBACK_SPEED
        }

    private fun formatSpeed(speed: Float): String =
        if (speed == speed.toInt().toFloat()) "${speed.toInt()}×" else "${"%.2f".format(java.util.Locale.ROOT, speed).trimEnd('0')}×"

    private companion object {
        private const val TAG = "MediaSessionLayout"
    }
}
