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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class VolumeBoostProcessorTest {
    @Test
    fun `boost one hundred doubles quiet samples below limiter knee`() {
        val processor = configureProcessor(VolumeBoostLevel.Boost100)

        processor.queueInput(constPcmBuffer((0.2f * Short.MAX_VALUE).toInt(), 4))

        val output = processor.getOutput().order(ByteOrder.nativeOrder())
        val ratio = output.short.toInt().toFloat() / (0.2f * Short.MAX_VALUE)
        assertTrue(
            "ratio=$ratio should be ~2.0 for Boost100 below the limiter knee",
            ratio in 1.95f..2.05f,
        )
    }

    @Test
    fun `off level stays inactive`() {
        val processor = configureProcessor(VolumeBoostLevel.Off)

        assertFalse(processor.isActive())
    }

    @Test
    fun `a boosted loud tone keeps its shape`() {
        val processor = configureProcessor(VolumeBoostLevel.Boost200)
        val input = tone(amplitude = 0.7f, frames = 44_100)

        val output = process(processor, input)

        assertTrue("peak is ${output.maxOf { abs(it) }}", output.all { abs(it) <= 1f })
        // A clean sine is input * constant; the old waveshaper left about 17% of something else.
        val distortion = residual(input.copyOfRange(22_050, 44_100), output.copyOfRange(22_050, 44_100))
        assertTrue("distortion is $distortion", distortion < 0.03f)
    }

    @Test
    fun `auto raises a quiet book, leaves a loud one and survives a seek`() {
        val quiet = configureProcessor(VolumeBoostLevel.Auto)
        val quietTone = tone(amplitude = 0.05f, frames = 44_100 * 6)
        val raised = process(quiet, quietTone)
        assertTrue(rms(raised.copyOfRange(44_100 * 5, 44_100 * 6)) > 2.8f * rms(quietTone))

        quiet.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(rms(process(quiet, tone(amplitude = 0.05f, frames = 4_410))) > 2.8f * rms(quietTone))

        val loudTone = tone(amplitude = 0.5f, frames = 44_100 * 3)
        val loud = process(configureProcessor(VolumeBoostLevel.Auto), loudTone)
        assertTrue(rms(loud) < 1.02f * rms(loudTone))
    }

    @Test
    fun `auto does not raise a pause`() {
        val pause = tone(amplitude = 0.002f, frames = 44_100 * 3)

        val output = process(configureProcessor(VolumeBoostLevel.Auto), pause)

        assertTrue(rms(output) < 1.05f * rms(pause))
    }

    private fun tone(
        amplitude: Float,
        frames: Int,
    ): FloatArray = FloatArray(frames) { amplitude * sin(2.0 * PI * 200.0 * it / 44_100).toFloat() }

    private fun rms(samples: FloatArray): Float = sqrt(samples.sumOf { (it * it).toDouble() } / samples.size).toFloat()

    /** Share of [output] that is not [input] times a constant. */
    private fun residual(
        input: FloatArray,
        output: FloatArray,
    ): Float {
        val gain = input.indices.sumOf { (input[it] * output[it]).toDouble() } / input.sumOf { (it * it).toDouble() }
        return rms(FloatArray(input.size) { output[it] - (gain * input[it]).toFloat() }) / rms(output)
    }

    private fun process(
        processor: VolumeBoostProcessor,
        input: FloatArray,
    ): FloatArray {
        val result = ArrayList<Float>(input.size)
        for (start in input.indices step 1_024) {
            val chunk = input.copyOfRange(start, minOf(start + 1_024, input.size))
            val buffer = ByteBuffer.allocateDirect(chunk.size * 2).order(ByteOrder.nativeOrder())
            chunk.forEach { buffer.putShort((it * Short.MAX_VALUE).toInt().toShort()) }
            buffer.flip()
            processor.queueInput(buffer)
            val output = processor.output
            while (output.hasRemaining()) result.add(output.short / Short.MAX_VALUE.toFloat())
        }
        return result.toFloatArray()
    }

    private fun configureProcessor(level: VolumeBoostLevel): VolumeBoostProcessor {
        val processor = VolumeBoostProcessor(level)
        processor.configure(
            AudioProcessor.AudioFormat(
                44_100,
                1,
                C.ENCODING_PCM_16BIT,
            ),
        )
        return processor
    }

    private fun constPcmBuffer(
        amplitude: Int,
        sampleCount: Int,
    ): ByteBuffer =
        ByteBuffer
            .allocateDirect(sampleCount * 2)
            .order(ByteOrder.nativeOrder())
            .apply {
                repeat(sampleCount) { putShort(amplitude.toShort()) }
                flip()
            }
}
