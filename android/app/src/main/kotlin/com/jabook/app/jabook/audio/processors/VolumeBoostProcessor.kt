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
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import com.jabook.app.jabook.util.LogUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Audio processor for volume boost (up to 3x, +9.5 dB). Peaks are held by [PeakLimiter].
 *
 * [VolumeBoostLevel.Auto] follows the speech level: a quiet recording gets up to 3x, a loud one nothing.
 */
@UnstableApi
public class VolumeBoostProcessor(
    private val boostLevel: VolumeBoostLevel,
) : AudioProcessor {
    private var inputAudioFormat: AudioProcessor.AudioFormat? = null
    private var outputAudioFormat: AudioProcessor.AudioFormat? = null
    private var isActive = false

    // Gain multiplier based on boost level
    private var gainMultiplier = 1.0f

    // Auto mode: running mean square of the speech, pauses excluded
    private var speechMeanSquare = 0f

    private val limiter = PeakLimiter()

    init {
        // Calculate gain multiplier based on boost level
        gainMultiplier =
            when (boostLevel) {
                VolumeBoostLevel.Off -> 1.0f
                VolumeBoostLevel.Boost50 -> 1.5f // +50% = 1.5x
                VolumeBoostLevel.Boost100 -> 2.0f // +100% = 2.0x
                VolumeBoostLevel.Boost200 -> 3.0f // +200% = 3.0x
                VolumeBoostLevel.Auto -> 1.0f // grows while playing, see updateAutoGain
            }

        LogUtils.d("VolumeBoostProcessor", "Initialized with boost level: $boostLevel (${gainMultiplier}x)")
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        this.inputAudioFormat = inputAudioFormat
        this.outputAudioFormat = inputAudioFormat

        // Only activate if boost is enabled
        isActive = boostLevel != VolumeBoostLevel.Off
        limiter.configure(inputAudioFormat.sampleRate)

        LogUtils.d(
            "VolumeBoostProcessor",
            "Configured: sampleRate=${inputAudioFormat.sampleRate}, " +
                "channels=${inputAudioFormat.channelCount}, " +
                "gain=${gainMultiplier}x, " +
                "isActive=$isActive",
        )

        return checkNotNull(outputAudioFormat)
    }

    override fun isActive(): Boolean = isActive

    // Input/output buffers
    private var queuedInputBuffer: ByteBuffer? = null
    private var queuedInputCapacity: Int = 0
    private var queuedInputBytes = 0
    private var outputBuffer: ByteBuffer? = null
    private var inputEnded = false

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!isActive) {
            return
        }

        if (inputBuffer.hasRemaining()) {
            val remaining = inputBuffer.remaining()
            ensureQueuedInputCapacity(remaining)
            queuedInputBytes += remaining
            checkNotNull(queuedInputBuffer).put(inputBuffer)
        }
    }

    private fun ensureQueuedInputCapacity(additionalBytes: Int) {
        val required = queuedInputBytes + additionalBytes
        if (required <= queuedInputCapacity) return
        val newCapacity = maxOf(required, queuedInputCapacity * 2, 4096)
        val newBuffer = ByteBuffer.allocateDirect(newCapacity).order(ByteOrder.nativeOrder())
        queuedInputBuffer?.let { old ->
            old.flip()
            newBuffer.put(old)
        }
        queuedInputBuffer = newBuffer
        queuedInputCapacity = newCapacity
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val existingOutputBuffer = outputBuffer
        if (existingOutputBuffer?.hasRemaining() == true) return existingOutputBuffer
        if (!isActive || queuedInputBytes == 0) {
            return EMPTY_BUFFER
        }

        val totalSize = queuedInputBytes

        val preparedOutputBuffer =
            if (existingOutputBuffer == null || existingOutputBuffer.capacity() < totalSize) {
                ByteBuffer.allocateDirect(totalSize).order(ByteOrder.nativeOrder()).also {
                    outputBuffer = it
                }
            } else {
                existingOutputBuffer.clear()
                existingOutputBuffer
            }

        queuedInputBuffer?.let { buf ->
            buf.flip()
            processBuffer(buf, preparedOutputBuffer)
        }

        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        preparedOutputBuffer.flip()

        return preparedOutputBuffer
    }

    /**
     * Processes audio buffer with volume boost and limiter.
     */
    private fun processBuffer(
        input: ByteBuffer,
        output: ByteBuffer,
    ) {
        val format = inputAudioFormat ?: return

        if (format.encoding != android.media.AudioFormat.ENCODING_PCM_16BIT) {
            // For other formats, pass through
            output.put(input)
            return
        }

        val channels = format.channelCount
        val samples = input.remaining() / (2 * channels)

        applyBoostWithLimiter(input, output, samples, channels)
    }

    private fun applyBoostWithLimiter(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
    ) {
        val count = samples * channels
        val buffer = limiter.scratch(count)
        var sumSquares = 0f
        for (i in 0 until count) {
            val sample = input.short / Short.MAX_VALUE.toFloat()
            buffer[i] = sample
            sumSquares += sample * sample
        }

        val startGain = gainMultiplier
        if (boostLevel == VolumeBoostLevel.Auto && count > 0) updateAutoGain(sumSquares / count, samples)
        val gainStep = if (samples > 0) (gainMultiplier - startGain) / samples else 0f
        for (i in 0 until count) buffer[i] *= startGain + gainStep * (i / channels)

        limiter.write(output, samples, channels)
    }

    private fun updateAutoGain(
        meanSquare: Float,
        frames: Int,
    ) {
        if (meanSquare < AUTO_GATE_MEAN_SQUARE) return
        val seconds = frames / checkNotNull(inputAudioFormat).sampleRate.toFloat()
        speechMeanSquare =
            if (speechMeanSquare == 0f) {
                meanSquare
            } else {
                speechMeanSquare + (meanSquare - speechMeanSquare) * minOf(1f, seconds / AUTO_WINDOW_S)
            }
        val target = (AUTO_TARGET_RMS / sqrt(speechMeanSquare)).coerceIn(1f, AUTO_MAX_GAIN)
        val maxRatio = 10f.pow(AUTO_SLEW_DB_PER_S * seconds / 20f)
        gainMultiplier = target.coerceIn(gainMultiplier / maxRatio, gainMultiplier * maxRatio)
    }

    override fun isEnded(): Boolean = inputEnded && queuedInputBytes == 0

    override fun flush(streamMetadata: StreamMetadata) {
        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        outputBuffer = null
        inputEnded = false
        // The auto gain stays: a seek must not make the book quiet again.
        limiter.reset()
    }

    override fun reset() {
        flush(StreamMetadata.DEFAULT)
        inputAudioFormat = null
        outputAudioFormat = null
        isActive = false
    }

    public companion object {
        private val EMPTY_BUFFER = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

        /** -14 dBFS RMS: loud speech that still leaves the limiter little to do. */
        private const val AUTO_TARGET_RMS = 0.2f

        /** -45 dBFS RMS: anything below is a pause, it must not pull the gain up. */
        private const val AUTO_GATE_MEAN_SQUARE = 3.2e-5f
        private const val AUTO_MAX_GAIN = 3f
        private const val AUTO_WINDOW_S = 3f
        private const val AUTO_SLEW_DB_PER_S = 3f
    }
}
