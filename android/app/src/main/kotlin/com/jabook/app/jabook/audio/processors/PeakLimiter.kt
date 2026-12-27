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

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Look-ahead peak limiter shared by every processor that adds gain.
 *
 * It turns the volume down smoothly before a peak and back up after it, so the waveform keeps its shape. A
 * waveshaper (the former soft limiter) bent every loud syllable instead: about 15% distortion at +200%.
 *
 * Usage per buffer: fill [scratch] with interleaved float samples, then call [write].
 */
internal class PeakLimiter {
    private var samples = FloatArray(0)
    private var gains = FloatArray(0)
    private var gain = 1f
    private var attackStep = 1f
    private var releaseCoeff = 1f

    fun configure(sampleRate: Int) {
        attackStep = 1f / (ATTACK_S * sampleRate)
        releaseCoeff = 1f - exp(-1f / (RELEASE_S * sampleRate))
        reset()
    }

    fun reset() {
        gain = 1f
    }

    /** Returns a reused array with room for [count] samples; it only grows, so steady playback does not allocate. */
    fun scratch(count: Int): FloatArray {
        if (samples.size < count) samples = FloatArray(count)
        return samples
    }

    /** Limits the first [frames] frames of [scratch] and writes them to [output] as 16-bit PCM. */
    fun write(
        output: ByteBuffer,
        frames: Int,
        channels: Int,
    ) {
        if (gains.size < frames) gains = FloatArray(frames)

        // Backwards: the gain every frame needs, ramped down ahead of each peak.
        // shortcut: looks ahead inside the buffer only, a peak in its first 5 ms may meet the soft knee below;
        // add a delay line (and drain it at the end of stream) if that is ever audible.
        var next = 1f
        for (i in frames - 1 downTo 0) {
            var peak = 0f
            for (ch in 0 until channels) peak = maxOf(peak, abs(samples[i * channels + ch]))
            val needed = if (peak > CEILING) CEILING / peak else 1f
            next = minOf(needed, next + attackStep)
            gains[i] = next
        }

        for (i in 0 until frames) {
            val released = gain + (1f - gain) * releaseCoeff
            gain = maxOf(minOf(gains[i], released), gain - attackStep)
            for (ch in 0 until channels) {
                val limited = softKnee(samples[i * channels + ch] * gain)
                output.putShort((limited * Short.MAX_VALUE).roundToInt().toShort())
            }
        }
    }

    private fun softKnee(sample: Float): Float {
        val over = abs(sample) - CEILING
        if (over <= 0f) return sample
        val limited = CEILING + over / (1f + over / (1f - CEILING))
        return if (sample < 0f) -limited else limited
    }

    companion object {
        /** -0.5 dBFS. */
        const val CEILING = 0.944f
        private const val ATTACK_S = 0.005f
        private const val RELEASE_S = 0.040f
    }
}
