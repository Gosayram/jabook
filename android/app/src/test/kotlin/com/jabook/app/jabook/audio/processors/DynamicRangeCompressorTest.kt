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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
class DynamicRangeCompressorTest {
    @Test
    fun `each level narrows the range more than the previous one`() {
        // 24 dB between the tones. The old curve narrowed them by the same few dB at every level.
        val ranges = DRCLevel.entries.drop(1).map { gainDb(it, 0.03f) - gainDb(it, 0.475f) }

        assertTrue("narrowed by $ranges dB", ranges[0] > 4f)
        assertTrue("narrowed by $ranges dB", ranges[1] > ranges[0] + 2f && ranges[2] > ranges[1] + 2f)
    }

    private fun gainDb(
        level: DRCLevel,
        amplitude: Float,
    ): Float {
        val processor = DynamicRangeCompressor(level)
        processor.configure(AudioProcessor.AudioFormat(SAMPLE_RATE, 1, C.ENCODING_PCM_16BIT))
        val buffer = ByteBuffer.allocateDirect(SAMPLE_RATE * 2).order(ByteOrder.nativeOrder())
        repeat(SAMPLE_RATE) {
            buffer.putShort((amplitude * Short.MAX_VALUE * sin(2.0 * PI * 200.0 * it / SAMPLE_RATE)).toInt().toShort())
        }
        buffer.flip()
        processor.queueInput(buffer)
        val output = processor.output
        output.position(SAMPLE_RATE) // the second half, after the attack
        var sum = 0.0
        while (output.hasRemaining()) (output.short / Short.MAX_VALUE.toDouble()).let { sum += it * it }
        return (20 * log10(sqrt(sum / (SAMPLE_RATE / 2)) / (amplitude / sqrt(2.0)))).toFloat()
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
