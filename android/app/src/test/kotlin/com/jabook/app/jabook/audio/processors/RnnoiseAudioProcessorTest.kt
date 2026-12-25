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
class RnnoiseAudioProcessorTest {
    /** Halves channel 0 and zeroes channel 1, so the test can see which channel went through which state. */
    private class FakeEngine(
        override val frameSize: Int = 4,
    ) : DenoiseEngine {
        override val isAvailable = true
        var created = 0
        var destroyed = 0
        private val channelOf = mutableMapOf<Long, Int>()

        override fun create(): Long {
            channelOf[(++created).toLong()] = created - 1
            return created.toLong()
        }

        override fun destroy(handle: Long) {
            destroyed++
        }

        override fun processFrame(
            handle: Long,
            frame: FloatArray,
        ) {
            val factor = if (channelOf.getValue(handle) % 2 == 0) 0.5f else 0f
            for (i in frame.indices) frame[i] *= factor
        }
    }

    private fun processor(
        level: NoiseReductionLevel,
        engine: FakeEngine,
        sampleRate: Int = 48_000,
        channels: Int = 2,
    ) = RnnoiseAudioProcessor(level, engine).apply {
        configure(AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun pcm(vararg samples: Int): ByteBuffer =
        ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder()).apply {
            samples.forEach { putShort(it.toShort()) }
            flip()
        }

    private fun ByteBuffer.shorts(): List<Int> {
        val out = mutableListOf<Int>()
        while (hasRemaining()) out += short.toInt()
        return out
    }

    @Test
    fun `strong level denoises each channel with its own state, one full frame at a time`() {
        val engine = FakeEngine(frameSize = 2)
        val p = processor(NoiseReductionLevel.Strong, engine)

        // 3 stereo frames: only the first 2 make a full RNNoise frame, the 3rd waits.
        p.queueInput(pcm(100, 100, 200, 200, 300, 300))
        assertThat(p.output.shorts()).containsExactly(50, 0, 100, 0).inOrder()

        p.queueInput(pcm(400, 400))
        assertThat(p.output.shorts()).containsExactly(150, 0, 200, 0).inOrder()
        assertThat(engine.created).isEqualTo(2)
    }

    @Test
    fun `light level mixes the original back under the denoised signal`() {
        val p = processor(NoiseReductionLevel.Light, FakeEngine(frameSize = 1), channels = 1)

        p.queueInput(pcm(1000))

        // 0.7 * 500 (denoised) + 0.3 * 1000 (original)
        assertThat(p.output.shorts()).containsExactly(650)
    }

    @Test
    fun `the partial frame left at end of stream comes out unprocessed`() {
        val p = processor(NoiseReductionLevel.Strong, FakeEngine(frameSize = 4), channels = 1)

        p.queueInput(pcm(10, 20))
        assertThat(p.output.hasRemaining()).isFalse()
        p.queueEndOfStream()

        assertThat(p.output.shorts()).containsExactly(10, 20).inOrder()
        assertThat(p.isEnded).isTrue()
    }

    @Test
    fun `other sample rates, encodings and the off level pass through`() {
        assertThat(processor(NoiseReductionLevel.Strong, FakeEngine(), sampleRate = 44_100).isActive).isFalse()
        assertThat(processor(NoiseReductionLevel.Off, FakeEngine()).isActive).isFalse()
        val float =
            RnnoiseAudioProcessor(NoiseReductionLevel.Strong, FakeEngine()).apply {
                configure(AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
            }
        assertThat(float.isActive).isFalse()
    }

    @Test
    fun `flush restarts the states and reset releases them`() {
        val engine = FakeEngine()
        val p = processor(NoiseReductionLevel.Strong, engine)
        p.flush(StreamMetadata.DEFAULT)
        assertThat(engine.created).isEqualTo(4)
        assertThat(engine.destroyed).isEqualTo(2)

        // reset() flushes first, then releases: every state ever created is destroyed, none leaks.
        p.reset()
        assertThat(engine.destroyed).isEqualTo(engine.created)
    }
}
