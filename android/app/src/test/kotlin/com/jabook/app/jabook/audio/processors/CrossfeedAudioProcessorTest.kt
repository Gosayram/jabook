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
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@UnstableApi
class CrossfeedAudioProcessorTest {
    private fun stereo(
        frames: Int,
        left: Int,
        right: Int,
    ): ByteBuffer =
        ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder()).apply {
            repeat(frames) {
                putShort(left.toShort())
                putShort(right.toShort())
            }
            flip()
        }

    private fun run(input: ByteBuffer): List<Pair<Int, Int>> {
        val p = CrossfeedAudioProcessor()
        p.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush(StreamMetadata.DEFAULT)
        p.queueInput(input)
        val out = p.output
        val frames = mutableListOf<Pair<Int, Int>>()
        while (out.hasRemaining()) frames += out.short.toInt() to out.short.toInt()
        return frames
    }

    @Test
    fun `a hard-panned low tone leaks into the other ear at about -9 dB`() {
        // DC is the lowest tone there is: after the low-pass settles, the right ear gets FEED of the left.
        val settled = run(stereo(frames = 4_000, left = 10_000, right = 0)).last()
        assertThat(settled.first).isWithin(2).of((10_000 * CrossfeedAudioProcessor.NORMALIZE).toInt())
        assertThat(settled.second)
            .isWithin(2)
            .of((10_000 * CrossfeedAudioProcessor.FEED * CrossfeedAudioProcessor.NORMALIZE).toInt())
    }

    @Test
    fun `a centred tone keeps its level and full scale does not clip`() {
        val settled = run(stereo(frames = 4_000, left = Short.MAX_VALUE.toInt(), right = Short.MAX_VALUE.toInt())).last()
        assertThat(settled.first).isWithin(2).of(Short.MAX_VALUE.toInt())
        assertThat(settled.second).isWithin(2).of(Short.MAX_VALUE.toInt())
    }

    @Test
    fun `mono and float input pass through`() {
        val mono = CrossfeedAudioProcessor().apply { configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)) }
        val float = CrossfeedAudioProcessor().apply { configure(AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)) }
        assertThat(mono.isActive).isFalse()
        assertThat(float.isActive).isFalse()
    }
}
