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

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp

/**
 * Headphone crossfeed for 16-bit stereo: each ear also hears the other channel, low-passed and quieter, the way
 * both ears hear both speakers in a room. Takes the edge off hard-panned old stereo recordings (a voice in one
 * ear, effects in the other) on long listening. Mono and other encodings pass through.
 *
 * shortcut: a one-pole low-pass without the interaural delay of a full Bauer (bs2b) crossfeed; its phase lag
 * stands in for it. Upgrade to bs2b-style shelving + delay if listeners ask for a more "speaker-like" image.
 */
@UnstableApi
public class CrossfeedAudioProcessor : BaseAudioProcessor() {
    private var lowpassCoefficient = 0f
    private var lowLeft = 0f
    private var lowRight = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        lowpassCoefficient = (1.0 - exp(-2.0 * PI * CUTOFF_HZ / inputAudioFormat.sampleRate)).toFloat()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / BYTES_PER_FRAME
        if (frames == 0) return
        val output = replaceOutputBuffer(frames * BYTES_PER_FRAME).order(ByteOrder.nativeOrder())
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        repeat(frames) {
            val left = input.short.toFloat()
            val right = input.short.toFloat()
            lowLeft += lowpassCoefficient * (left - lowLeft)
            lowRight += lowpassCoefficient * (right - lowRight)
            output.putShort(clamp((left + FEED * lowRight) * NORMALIZE))
            output.putShort(clamp((right + FEED * lowLeft) * NORMALIZE))
        }
        output.flip()
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        lowLeft = 0f
        lowRight = 0f
    }

    private fun clamp(sample: Float): Short = sample.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()

    internal companion object {
        private const val BYTES_PER_FRAME = 4
        private const val CUTOFF_HZ = 700.0

        /** Opposite channel at about -9 dB below the cutoff. */
        internal const val FEED = 0.35f

        /** Keeps a centred (identical L/R) low tone at its original level, so nothing clips. */
        internal const val NORMALIZE = 1f / (1f + FEED)
    }
}
