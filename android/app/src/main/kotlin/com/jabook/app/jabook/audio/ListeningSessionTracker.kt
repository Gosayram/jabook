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
import com.jabook.app.jabook.util.LogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks active listening session boundaries and persists them to local DB.
 *
 * Stats credit gate: a finished session only counts (is persisted as finished)
 * once it passes [MinListenCreditPolicy]; sessions below the floor are discarded.
 *
 * Listened time is the time the player really played, not the difference of two positions: positions are per chapter
 * file, so a sitting across chapters was dropped or miscounted, and a seek counted as listening.
 */
internal class ListeningSessionTracker(
    private val repository: ListeningSessionRepository,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val getCurrentBookId: () -> String?,
    private val getCurrentPositionMs: () -> Long,
    private val getCurrentSpeed: () -> Float,
    private val getCurrentChapterIndex: () -> Int,
    private val getCurrentDurationMs: () -> Long = { 0L },
    private val getIsPlaying: () -> Boolean,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    @Volatile
    private var activeSessionId: String? = null

    @Volatile
    private var activeBookId: String? = null

    @Volatile
    private var isStartingSession: Boolean = false

    @Volatile
    private var pendingStopReason: String? = null

    @Volatile
    private var activeSessionStartPositionMs: Long = 0L

    @Volatile
    private var activeSessionChapterIndex: Int = -1
    private val sessionGeneration: AtomicLong = AtomicLong(0L)

    @Volatile
    private var listenedMs: Long = 0L

    @Volatile
    private var playingSinceMs: Long? = null

    @Volatile
    private var checkpointedContentMs: Long = 0L

    private fun contentHeardMs(speedFactor: Float): Long {
        val runningMs = playingSinceMs?.let { nowMs() - it } ?: 0L
        return ((listenedMs + runningMs) * speedFactor).toLong()
    }

    /** Called often while the service runs; writes about once per minute heard, so a killed process loses at most that. */
    public fun checkpoint() {
        val sessionId = activeSessionId ?: return
        val speedFactor = getCurrentSpeed()
        val contentHeardMs = contentHeardMs(speedFactor)
        if (contentHeardMs - checkpointedContentMs < CHECKPOINT_INTERVAL_MS) return
        checkpointedContentMs = contentHeardMs
        val positionEndMs = activeSessionStartPositionMs + contentHeardMs
        scope.launch(ioDispatcher) {
            try {
                repository.checkpointSession(sessionId, positionEndMs, speedFactor)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                LogUtils.e("ListeningSessionTracker", "Failed to checkpoint listening session", error)
            }
        }
    }

    /** Counts only real playback: buffering, a call holding the audio focus and a finished book do not add time. */
    public fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) {
            playingSinceMs?.let { listenedMs += nowMs() - it }
            playingSinceMs = null
        } else if (playingSinceMs == null) {
            playingSinceMs = nowMs()
        }
    }

    public fun onPlaybackStarted() {
        val bookId = getCurrentBookId()?.takeIf { it.isNotBlank() } ?: return
        pendingStopReason = null
        if ((activeSessionId != null || isStartingSession) && activeBookId == bookId) {
            return
        }

        if (activeBookId != null && activeBookId != bookId) {
            finishActiveSession(reason = "book_switched")
        }

        val generation = sessionGeneration.incrementAndGet()
        val positionStartMs = getCurrentPositionMs()
        val speedFactor = getCurrentSpeed()
        val chapterIndex = getCurrentChapterIndex()
        isStartingSession = true
        activeBookId = bookId
        listenedMs = 0L
        checkpointedContentMs = 0L
        playingSinceMs = if (getIsPlaying()) nowMs() else null

        scope.launch(ioDispatcher) {
            try {
                val sessionId =
                    repository.startSession(
                        bookId = bookId,
                        positionStartMs = positionStartMs,
                        speedFactor = speedFactor,
                        chapterIndex = chapterIndex,
                    )
                if (generation != sessionGeneration.get() || activeBookId != bookId) {
                    try {
                        // Stale session never became active: zero listened time, never credit.
                        repository.discardSession(sessionId = sessionId)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        LogUtils.e("ListeningSessionTracker", "Failed to discard stale session for book=$bookId", error)
                    }
                } else {
                    activeSessionId = sessionId
                    activeBookId = bookId
                    activeSessionStartPositionMs = positionStartMs
                    activeSessionChapterIndex = chapterIndex
                    isStartingSession = false
                    pendingStopReason?.let(::finishActiveSession)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == sessionGeneration.get() && activeBookId == bookId) {
                    activeSessionId = null
                    activeBookId = null
                    isStartingSession = false
                    pendingStopReason = null
                }
                LogUtils.e("ListeningSessionTracker", "Failed to start listening session for book=$bookId", error)
            }
        }
    }

    public fun onPlaybackStopped(reason: String) {
        if (isStartingSession) {
            pendingStopReason = reason
            return
        }
        finishActiveSession(reason)
    }

    public fun finishActiveSession(reason: String) {
        val sessionId = activeSessionId ?: return
        val startPositionMs = activeSessionStartPositionMs
        val chapterIndex = activeSessionChapterIndex
        // Capture player getters on the caller thread BEFORE launching: the save below
        // runs on IO after possible teardown, and Media3 getters on the wrong thread
        // are racy (IllegalStateException) — a throw there would leak the session row.
        val speedFactor = getCurrentSpeed()
        // Stats read a session as (end - start) / speed, so the end is the start plus the content heard.
        val contentHeardMs = contentHeardMs(speedFactor)
        val positionEndMs = startPositionMs + contentHeardMs
        val durationMs = getCurrentDurationMs()
        activeSessionId = null
        activeBookId = null
        isStartingSession = false
        activeSessionStartPositionMs = 0L
        activeSessionChapterIndex = -1
        pendingStopReason = null

        // Service teardown cancels its scope immediately after requesting the final
        // session update, so the close must outlive that cancellation.
        scope.launch(ioDispatcher + kotlinx.coroutines.NonCancellable) {
            try {
                if (MinListenCreditPolicy.shouldCredit(
                        listenedMs = contentHeardMs,
                        durationMs = durationMs,
                    )
                ) {
                    repository.finishSession(
                        sessionId = sessionId,
                        positionEndMs = positionEndMs,
                        speedFactor = speedFactor,
                        chapterIndex = chapterIndex,
                    )
                } else {
                    // Below the min-listen floor: drop the row
                    // so it doesn't inflate session counts or play time.
                    repository.discardSession(sessionId = sessionId)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                LogUtils.e("ListeningSessionTracker", "Failed to finish listening session reason=$reason", error)
            }
        }
    }

    private companion object {
        private const val CHECKPOINT_INTERVAL_MS = 60_000L
    }
}
