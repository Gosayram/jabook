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

package com.jabook.app.jabook.audio.processors

import com.jabook.app.jabook.compose.data.local.dao.BooksDao
import com.jabook.app.jabook.crash.CrashDiagnostics
import com.jabook.app.jabook.util.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * One constant loudness gain per book (album gain), from the book's measured loudness toward
 * [PLAYBACK_TARGET_LUFS], published to [BookLoudnessGain] for the [LoudnessNormalizer].
 *
 * It used to multiply `player.volume`: that is capped at 1 (a quiet book could never get louder), the factor was
 * relative to the previous book and compounded, and every crossfade or sleep fade reset it to 1.
 */
public class BookLoudnessCompensator(
    private val policy: LufsLoudnessCompensationPolicy = LufsLoudnessCompensationPolicy(PLAYBACK_TARGET_LUFS),
) {
    private var observeJob: Job? = null
    private val lock = Any()
    private var currentBookId: String? = null

    private fun isMeasured(lufs: Double?): Boolean = LufsAnalysisWorker.isValidLufs(lufs) && !lufs.isNaN() && lufs < 0.0

    /**
     * Linear gain for a book measured at [bookLufs], within [GAIN_RANGE]; [NO_GAIN] when it is not measured yet
     * or the value is invalid.
     */
    public fun computeBookGain(bookLufs: Double?): Float {
        // Explicit null check first: the contract smart-cast from isValidLufs does not survive the helper call.
        if (bookLufs == null || !isMeasured(bookLufs)) return NO_GAIN
        return policy.compensationGain(bookLufs).coerceIn(GAIN_RANGE.start, GAIN_RANGE.endInclusive)
    }

    /**
     * Follows [newBookId]'s measured loudness and keeps [BookLoudnessGain] at its gain: unity until the
     * background analysis stores a value, then that book's gain at once (not on the next play).
     */
    public fun applyCompensation(
        newBookId: String,
        booksDao: BooksDao,
        scope: CoroutineScope,
    ) {
        observeJob?.cancel()
        // cancel() does not stop a collector already inside its body: the book id (under the lock) decides who may
        // publish, so the previous book's late write cannot replace this one's gain.
        synchronized(lock) {
            currentBookId = newBookId
            // Never carry the previous book's gain into this one, even for the moment before its value is read.
            BookLoudnessGain.linear = null
        }
        observeJob =
            scope.launch(Dispatchers.IO) {
                booksDao
                    .getBookFlow(newBookId)
                    .map { it?.lufsValue }
                    .distinctUntilChanged()
                    .catch { e ->
                        LogUtils.w("BookLoudnessCompensator", "Failed to read loudness for book=$newBookId: ${e.message}")
                        CrashDiagnostics.reportNonFatal("book_loudness_compensation", e)
                    }.collect { lufs ->
                        // A book measured at the target gets unity, not null: null would fall back to a ReplayGain tag.
                        val gain = if (isMeasured(lufs)) computeBookGain(lufs) else null
                        synchronized(lock) {
                            if (currentBookId != newBookId) return@collect
                            BookLoudnessGain.linear = gain
                        }
                        LogUtils.i("BookLoudnessCompensator", "Book gain: ${gain ?: NO_GAIN}x, lufs=$lufs, book=$newBookId")
                    }
            }
    }

    public companion object {
        /** No gain adjustment — pass-through. */
        public const val NO_GAIN: Float = 1.0f

        /** Typical narration sits at -18..-23 dB RMS (ACX); -18 gives quiet books a lift without a hot target. */
        public const val PLAYBACK_TARGET_LUFS: Double = -18.0

        /** ±12 dB: more lifts hiss and breaths of a very quiet recording. */
        public val GAIN_RANGE: ClosedFloatingPointRange<Float> = 0.25f..4.0f
    }
}
