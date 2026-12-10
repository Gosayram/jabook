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

import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
class SkipSilenceAudioProcessorTest {
    @Test
    fun `skip mode drops long silence fed in decoder-sized buffers`() {
        val processor = newProcessor(SkipSilenceMode.SKIP)

        // 5 s of silence in MP3-sized buffers (1152 frames = 26 ms, shorter than the 65 ms retain ring).
        val silenceFrames = SAMPLE_RATE * 5
        val outFrames = feed(processor, silenceFrames, amplitude = 0) + feed(processor, BUFFER_FRAMES, amplitude = SPEECH)

        // Before the fix every dropped frame was flushed back at the end of its own buffer.
        assertTrue("expected silence to be skipped, kept $outFrames of ${silenceFrames + BUFFER_FRAMES}", outFrames < SAMPLE_RATE)
    }

    @Test
    fun `speed-up mode survives speech resuming after a long pause`() {
        val processor = newProcessor(SkipSilenceMode.SPEED_UP)

        // A whole buffer of silence fills the retain ring; the next buffer starts with speech.
        // Before the fix the ring was flushed into an output sized for one buffer: BufferOverflowException.
        feed(processor, SAMPLE_RATE * 2, amplitude = 0, bufferFrames = 4_096)
        val outFrames = feed(processor, 4_096, amplitude = SPEECH, bufferFrames = 4_096)

        assertTrue(outFrames >= 4_096)
    }

    private fun newProcessor(mode: SkipSilenceMode) =
        SkipSilenceAudioProcessor(
            enabled = true,
            silenceThresholdNormalized = 0.01f,
            minSilenceDurationMs = 300,
            mode = mode,
        ).apply {
            configure(AudioProcessor.AudioFormat(SAMPLE_RATE, 1, android.media.AudioFormat.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    /** Feeds [frames] mono frames in [bufferFrames]-sized chunks; returns output frames. */
    private fun feed(
        processor: SkipSilenceAudioProcessor,
        frames: Int,
        amplitude: Int,
        bufferFrames: Int = BUFFER_FRAMES,
    ): Int {
        var produced = 0
        var left = frames
        while (left > 0) {
            val n = minOf(bufferFrames, left)
            val input = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            repeat(n) { input.putShort(amplitude.toShort()) }
            input.flip()
            processor.queueInput(input)
            val output = processor.getOutput()
            produced += output.remaining() / 2
            output.position(output.limit()) // consume, as the audio sink does
            left -= n
        }
        return produced
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val BUFFER_FRAMES = 1_152
        const val SPEECH = 8_000
    }
}
