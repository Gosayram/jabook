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

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.jabook.app.jabook.audio.processors.AudioProcessingSettings
import com.jabook.app.jabook.audio.processors.BookLoudnessGain
import com.jabook.app.jabook.audio.processors.LoudnessNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class LoudnessNormalizerTest {
    private lateinit var normalizer: LoudnessNormalizer

    @Before
    fun setUp() {
        normalizer = LoudnessNormalizer(settings = AudioProcessingSettings.defaults())
        normalizer.configure(
            AudioProcessor.AudioFormat(
                44_100,
                1,
                C.ENCODING_PCM_16BIT,
            ),
        )
    }

    @Test
    fun `getOutput preserves pcm byte size`() {
        normalizer.queueInput(pcm16Buffer(1000, -1000, 2000, -2000))

        val output = normalizer.getOutput()

        assertEquals(8, output.remaining())
    }

    @Test
    fun `silent buffer keeps unity gain for following audio`() {
        normalizer.queueInput(pcm16Buffer(0, 0, 0, 0))

        val silentOutput = normalizer.getOutput().order(ByteOrder.nativeOrder())

        assertEquals(0, silentOutput.short.toInt())
        assertEquals(0, silentOutput.short.toInt())
        assertEquals(0, silentOutput.short.toInt())
        assertEquals(0, silentOutput.short.toInt())

        normalizer.queueInput(pcm16Buffer(1_000))

        val audibleOutput = normalizer.getOutput().order(ByteOrder.nativeOrder())

        assertTrue(audibleOutput.short.toInt() > 0)
    }

    @Test
    fun `flush clears queued buffers`() {
        normalizer.queueInput(pcm16Buffer(1200, -700))
        normalizer.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val output = normalizer.getOutput()

        assertEquals(0, output.remaining())
    }

    @Test
    fun `setReplayGain clamps low gain to point one`() {
        normalizer.setReplayGain(-80f)
        normalizer.queueInput(pcm16Buffer(10_000))

        val output = normalizer.getOutput()
        val sample = output.order(ByteOrder.nativeOrder()).short.toInt()

        assertTrue(abs(sample) in 950..1050)
    }

    @Test
    fun `setReplayGain clamps high gain and soft-limits instead of hard clipping`() {
        normalizer.setReplayGain(40f)
        normalizer.queueInput(pcm16Buffer(10_000))

        val output = normalizer.getOutput()
        val sample = output.order(ByteOrder.nativeOrder()).short.toInt()

        // +40 dB clamps to 4x (+12 dB); 10000 * 4 is over full scale: the soft knee keeps it loud but below the rail.
        assertTrue("sample=$sample", sample in (0.8 * Short.MAX_VALUE).toInt() until Short.MAX_VALUE.toInt())
    }

    @Test
    fun `quiet breath does not ramp gain past four times`() {
        // ~0.005 RMS (a breath) for a few seconds would previously drive gain to 10x.
        repeat(200) {
            normalizer.queueInput(pcm16Buffer(*IntArray(441) { 164 }))
            val consumed = normalizer.getOutput()
            consumed.position(consumed.limit())
        }

        normalizer.queueInput(pcm16Buffer(1_000))
        val output = normalizer.getOutput().order(ByteOrder.nativeOrder())
        val sample = output.short.toInt()

        assertTrue("next word must not be blasted, got $sample", sample <= 4_000)
    }

    @Test
    fun `normal speech level is not driven into the limiter`() {
        // Speech at ~-20 dBFS RMS with occasional -7 dBFS peaks (typical crest factor).
        // A loud target pushed every peak into the soft knee: audible, muddy distortion.
        var maxOut = 0
        repeat(300) {
            val samples =
                IntArray(441) { i ->
                    if (i == 100) 14_700 else (4_600 * kotlin.math.sin(i * 2 * Math.PI / 63)).toInt()
                }
            normalizer.queueInput(pcm16Buffer(*samples))
            val out = normalizer.getOutput().order(ByteOrder.nativeOrder())
            while (out.hasRemaining()) maxOut = maxOf(maxOut, abs(out.short.toInt()))
        }

        assertTrue("peak entered limiter: $maxOut", maxOut < (0.8 * Short.MAX_VALUE).toInt())
    }

    @Test
    fun `book gain is one constant gain, not a leveller`() {
        // The old normalizer rode the signal toward -20 dBFS: quiet passages swelled and loud ones ducked.
        BookLoudnessGain.linear = 2.0f
        try {
            normalizer.queueInput(pcm16Buffer(*IntArray(441) { 1_000 }))
            normalizer.getOutput().let { it.position(it.limit()) } // ramp from unity to the book gain
            normalizer.queueInput(pcm16Buffer(*IntArray(441) { 1_000 }))
            normalizer.queueInput(pcm16Buffer(*IntArray(441) { 100 }))
            val out = normalizer.getOutput().order(ByteOrder.nativeOrder())
            val loud = out.short.toInt()
            out.position(441 * 2)
            val quiet = out.short.toInt()

            assertTrue("loud=$loud", loud in 1_990..2_010)
            assertTrue("quiet=$quiet", quiet in 195..205)
        } finally {
            BookLoudnessGain.linear = null
        }
    }

    @Test
    fun `configure with unsupported encoding keeps processor inactive`() {
        val format =
            AudioProcessor.AudioFormat(
                44_100,
                1,
                C.ENCODING_PCM_FLOAT,
            )

        normalizer.configure(format)

        assertFalse(normalizer.isActive())
    }

    @Test
    fun `configure with invalid channel count keeps processor inactive`() {
        val format =
            AudioProcessor.AudioFormat(
                44_100,
                0,
                C.ENCODING_PCM_16BIT,
            )

        normalizer.configure(format)

        assertFalse(normalizer.isActive())
    }

    private fun pcm16Buffer(vararg samples: Int): ByteBuffer =
        ByteBuffer
            .allocateDirect(samples.size * 2)
            .order(ByteOrder.nativeOrder())
            .apply {
                samples.forEach { putShort(it.toShort()) }
                flip()
            }
}
