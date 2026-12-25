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

package com.jabook.app.jabook.compose.data.repository

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.jabook.app.jabook.audio.AudioPlayerService
import com.jabook.app.jabook.audio.MediaControllerExtensions
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.domain.model.SleepTimerState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of SleepTimerRepository using AudioPlayerService as source of truth.
 *
 * Polls the service to keep UI state in sync.
 */
@Singleton
public class SleepTimerRepositoryImpl
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val loggerFactory: LoggerFactory,
        dispatchers: com.jabook.app.jabook.compose.core.di.AppDispatchers,
    ) : SleepTimerRepository {
        private val logger = loggerFactory.get("SleepTimerRepository")

        // Main: the MediaController is bound to the main looper and throws "called from a wrong
        // thread" otherwise — every sleep-timer button from the app silently failed on Default.
        private val scope = CoroutineScope(dispatchers.main + SupervisorJob())

        // Lazy and first read on IO: the first player open built this on Main (StrictMode: ~130 ms disk read).
        private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

        private val _timerState = MutableStateFlow<SleepTimerState>(SleepTimerState.Idle)
        override val timerState: StateFlow<SleepTimerState> = _timerState.asStateFlow()
        private val _lastFixedDurationMinutes = MutableStateFlow<Int?>(null)
        override val lastFixedDurationMinutes: StateFlow<Int?> = _lastFixedDurationMinutes.asStateFlow()

        // MediaController for accessing service through custom commands
        private var mediaController: MediaController? = null
        private var mediaControllerFuture: ListenableFuture<MediaController>? = null

        init {
            // A choice made before the stored one is read wins: only fill the value while it is still unset.
            scope.launch(dispatchers.io) { loadLastFixedDurationMinutes()?.let { _lastFixedDurationMinutes.compareAndSet(null, it) } }
            // Initialize MediaController for service access (the poll loop connects later if the service starts).
            if (AudioPlayerService.isRunning()) initMediaController()

            // Poll service for timer state with adaptive polling interval.
            // Poll fast only while a timer is believed active; idle heartbeat is slow
            // (60s) to avoid constant IPC when no timer is running.
            scope.launch {
                var lastState: SleepTimerState = SleepTimerState.Idle
                while (isActive) {
                    val newState = updateTimerState()
                    val delayMs = computePollDelayMs(lastState, newState)
                    lastState = newState
                    awaitNextPoll(_timerState, delayMs)
                }
            }
        }

        private fun initMediaController() {
            try {
                val sessionToken =
                    SessionToken(
                        context,
                        ComponentName(context, AudioPlayerService::class.java),
                    )

                // The listener reads its own future: get() on a newer, still-pending one from this main-thread
                // callback would block the looper that has to complete it; a stale or cancelled one is ignored.
                val future =
                    MediaController
                        .Builder(context, sessionToken)
                        .setApplicationLooper(context.mainLooper)
                        .buildAsync()
                mediaControllerFuture = future

                future.addListener(
                    {
                        if (future !== mediaControllerFuture || future.isCancelled) return@addListener
                        try {
                            mediaController = future.get()
                            logger.d { "MediaController initialized" }
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            logger.e({ "MediaController initialization interrupted" }, e)
                            releaseMediaController()
                        } catch (e: ExecutionException) {
                            logger.e({ "Failed to initialize MediaController" }, e)
                            releaseMediaController()
                        }
                    },
                    ContextCompat.getMainExecutor(context),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e({ "Failed to create MediaController" }, e)
            }
        }

        /**
         * The controller for a user action: right after playback starts the poll loop may not have connected yet
         * (it reconnects on its idle heartbeat), and the timer the user picked was dropped. Connects to a running
         * service and waits for it; never starts an idle service.
         */
        private suspend fun awaitController(): MediaController? {
            mediaController?.let { return it }
            if (!AudioPlayerService.isRunning()) return null
            if (mediaControllerFuture == null) initMediaController()
            val future = mediaControllerFuture ?: return null
            return try {
                val connected =
                    withTimeoutOrNull(com.jabook.app.jabook.audio.MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS * 1000L) {
                        future.await()
                    }
                // The future's own listener stores the controller (or releases a failed one).
                mediaController ?: connected
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w { "MediaController not ready for a timer action: ${e.message}" }
                null
            }
        }

        private fun releaseMediaController() {
            // Idempotent and reconnect-safe: releaseFuture cancels/ignores an
            // already-completed future, and nulling both fields lets the next
            // poll re-initialize the controller.
            runCatching { mediaController?.release() }
            mediaController = null
            mediaControllerFuture?.let { future ->
                runCatching { MediaController.releaseFuture(future) }
            }
            mediaControllerFuture = null
        }

        /**
         * Updates timer state from service via MediaController.
         * Returns the new state for adaptive polling.
         */
        private suspend fun updateTimerState(): SleepTimerState {
            val controller = mediaController
            if (controller == null) {
                // Reconnect only to a running service: building a controller binds and so creates the service,
                // and this loop runs for the whole process - it brought the player back every minute after a stop.
                if (mediaControllerFuture == null && AudioPlayerService.isRunning()) {
                    initMediaController()
                }
                if (_timerState.value !is SleepTimerState.Idle) {
                    _timerState.value = SleepTimerState.Idle
                }
                return SleepTimerState.Idle
            }

            // Use MediaController custom commands to get timer state
            val newState =
                try {
                    val isEndOfTrack = MediaControllerExtensions.isSleepTimerEndOfTrack(controller)
                    if (isEndOfTrack) {
                        SleepTimerState.EndOfTrack()
                    } else {
                        val isEndOfChapter = MediaControllerExtensions.isSleepTimerEndOfChapter(controller)
                        if (isEndOfChapter) {
                            SleepTimerState.EndOfChapter
                        } else {
                            val remaining = MediaControllerExtensions.getSleepTimerRemainingSeconds(controller)
                            if (remaining != null && remaining > 0) {
                                computeActiveState(_timerState.value, remaining)
                            } else {
                                SleepTimerState.Idle
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e({ "Failed to get timer state via MediaController" }, e)
                    // Controller is unusable (e.g. service died): drop it so the
                    // next poll actually re-initializes instead of retrying a dead one.
                    releaseMediaController()
                    SleepTimerState.Idle
                }

            // Only update if state actually changed to avoid unnecessary recompositions
            if (_timerState.value != newState) {
                _timerState.value = newState
            }

            return newState
        }

        override fun startTimer(durationMinutes: Int) {
            // Use MediaController custom command for setSleepTimerMinutes
            scope.launch {
                val controller = awaitController()
                if (controller != null) {
                    try {
                        val result =
                            withTimeout(com.jabook.app.jabook.audio.MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS * 1000L) {
                                MediaControllerExtensions.setSleepTimerMinutes(controller, durationMinutes).await()
                            }
                        if (result.resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS) {
                            // State will be updated by polling, but eagerly update for responsiveness
                            _timerState.value =
                                SleepTimerState.Active(
                                    remainingSeconds = durationMinutes * 60,
                                    initialSeconds = durationMinutes * 60,
                                )
                            persistLastFixedDurationMinutes(durationMinutes)
                        } else {
                            logger.w { "Sleep timer command rejected: code=${result.resultCode}" }
                        }
                    } catch (e: TimeoutCancellationException) {
                        logger.e({ "Timed out while setting sleep timer" }, e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e({ "Failed to set sleep timer" }, e)
                    }
                } else {
                    logger.w { "MediaController not available for startTimer" }
                }
            }
        }

        override fun startTimerEndOfChapter() {
            // Use MediaController custom command for setSleepTimerEndOfChapter
            scope.launch {
                val controller = awaitController()
                if (controller != null) {
                    try {
                        val result =
                            withTimeout(com.jabook.app.jabook.audio.MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS * 1000L) {
                                MediaControllerExtensions.setSleepTimerEndOfChapter(controller).await()
                            }
                        if (result.resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS) {
                            val fallbackToTrackEnd =
                                result.extras.getBoolean(
                                    com.jabook.app.jabook.audio.AudioPlayerLibrarySessionCallback
                                        .ARG_RESULT_FALLBACK_TO_TRACK_END,
                                    false,
                                )
                            _timerState.value =
                                if (fallbackToTrackEnd) {
                                    SleepTimerState.EndOfTrack(fallbackFromChapter = true)
                                } else {
                                    SleepTimerState.EndOfChapter
                                }
                        }
                    } catch (e: TimeoutCancellationException) {
                        logger.e({ "Timed out while setting sleep timer end of chapter" }, e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e({ "Failed to set sleep timer end of chapter" }, e)
                    }
                } else {
                    logger.w { "MediaController not available for startTimerEndOfChapter" }
                }
            }
        }

        override fun startTimerEndOfTrack() {
            scope.launch {
                val controller = awaitController()
                if (controller != null) {
                    try {
                        val result =
                            withTimeout(com.jabook.app.jabook.audio.MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS * 1000L) {
                                MediaControllerExtensions.setSleepTimerEndOfTrack(controller).await()
                            }
                        if (result.resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS) {
                            _timerState.value = SleepTimerState.EndOfTrack()
                        }
                    } catch (e: TimeoutCancellationException) {
                        logger.e({ "Timed out while setting sleep timer end of track" }, e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e({ "Failed to set sleep timer end of track" }, e)
                    }
                } else {
                    logger.w { "MediaController not available for startTimerEndOfTrack" }
                }
            }
        }

        override fun cancelTimer() {
            // Use MediaController custom command for cancelSleepTimer
            scope.launch {
                val controller = awaitController()
                if (controller != null) {
                    try {
                        val result =
                            withTimeout(com.jabook.app.jabook.audio.MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS * 1000L) {
                                MediaControllerExtensions.cancelSleepTimer(controller).await()
                            }
                        if (result.resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS) {
                            _timerState.value = SleepTimerState.Idle
                        }
                    } catch (e: TimeoutCancellationException) {
                        logger.e({ "Timed out while cancelling sleep timer" }, e)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e({ "Failed to cancel sleep timer" }, e)
                    }
                } else {
                    logger.w { "MediaController not available for cancelTimer" }
                }
            }
        }

        private fun loadLastFixedDurationMinutes(): Int? {
            val storedValue = prefs.getInt(KEY_LAST_FIXED_DURATION_MINUTES, 0)
            return storedValue.takeIf { it > 0 }
        }

        private fun persistLastFixedDurationMinutes(minutes: Int) {
            if (minutes <= 0) return
            prefs
                .edit()
                .putInt(KEY_LAST_FIXED_DURATION_MINUTES, minutes)
                .apply()
            _lastFixedDurationMinutes.value = minutes
        }

        public companion object {
            public fun computeActiveState(
                previousState: SleepTimerState,
                remaining: Int,
            ): SleepTimerState.Active {
                val previousActive = previousState as? SleepTimerState.Active
                val initialSeconds =
                    if (previousActive != null && remaining <= previousActive.initialSeconds) {
                        previousActive.initialSeconds
                    } else {
                        remaining
                    }
                return SleepTimerState.Active(
                    remainingSeconds = remaining,
                    initialSeconds = initialSeconds,
                )
            }

            /** Poll interval while a timer is believed active (keeps remaining-time UI fresh). */
            private const val ACTIVE_POLL_MS: Long = 1_000L

            /** Slow heartbeat when idle — avoids constant IPC for a non-running timer. */
            private const val IDLE_POLL_MS: Long = 60_000L

            public fun computePollDelayMs(
                lastState: SleepTimerState,
                newState: SleepTimerState,
            ): Long =
                when {
                    newState is SleepTimerState.Active -> ACTIVE_POLL_MS
                    newState is SleepTimerState.EndOfChapter -> ACTIVE_POLL_MS
                    newState is SleepTimerState.EndOfTrack -> ACTIVE_POLL_MS
                    // Quick re-check right after an active timer disappears.
                    lastState !is SleepTimerState.Idle -> ACTIVE_POLL_MS
                    else -> IDLE_POLL_MS
                }

            /**
             * Waits for the next poll. A timer started from the app ends the idle heartbeat at once: otherwise the
             * countdown stood still, and an expired timer looked active, for up to a minute.
             */
            internal suspend fun awaitNextPoll(
                state: StateFlow<SleepTimerState>,
                delayMs: Long,
            ) {
                if (state.value is SleepTimerState.Idle) {
                    withTimeoutOrNull(delayMs) { state.first { it !is SleepTimerState.Idle } }
                } else {
                    delay(delayMs)
                }
            }

            private const val PREFS_NAME: String = "sleep_timer_repository"
            private const val KEY_LAST_FIXED_DURATION_MINUTES: String = "last_fixed_duration_minutes"
        }
    }
