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
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
class SpeechEnhancerTest {
    private lateinit var enhancer: SpeechEnhancer

    @Before
    fun setUp() {
        enhancer = SpeechEnhancer()
        enhancer.configure(AudioProcessor.AudioFormat(SAMPLE_RATE, 1, C.ENCODING_PCM_16BIT))
    }

    @Test
    fun `high-pass removes a DC offset`() {
        // The old filter was flat from DC to Nyquist: a constant offset passed through unchanged.
        val out = process(ShortArray(SAMPLE_RATE / 2) { (0.3f * Short.MAX_VALUE).toInt().toShort() })

        assertEquals(0f, out.last() / Short.MAX_VALUE.toFloat(), 0.01f)
    }

    @Test
    fun `compression keeps the waveform shape of steady speech-level tone`() {
        // A ~2 ms envelope followed each cycle and added a square-wave term (buzz): crest factor fell from sqrt(2).
        val tone = ShortArray(SAMPLE_RATE) { i -> (0.3f * Short.MAX_VALUE * sin(2 * PI * 200 * i / SAMPLE_RATE)).toInt().toShort() }
        val out = process(tone)

        val tail = out.takeLast(SAMPLE_RATE / 10).map { it / Short.MAX_VALUE.toFloat() }
        val peak = tail.maxOf { abs(it) }
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size).toFloat()
        val crest = peak / rms
        assertTrue("crest factor $crest, a sine is ~1.414", crest in 1.35f..1.48f)
    }

    private fun process(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        enhancer.queueInput(input)
        val output = enhancer.getOutput().order(ByteOrder.nativeOrder())
        return ShortArray(output.remaining() / 2) { output.short }
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
