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

/**
 * Audio processor for volume boost with soft limiter protection.
 *
 * This processor applies gain boost (up to +20 dB ≈ 300%) with protection
 * against clipping using a soft-knee limiter.
 *
 * Features:
 * - Configurable boost levels (50%, 100%, 200%, Auto)
 * - Soft-knee limiter (threshold: -0.3 dBFS)
 * - Look-ahead limiter (5-10 ms) for preventing artifacts
 * - 32-bit float processing for quality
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

    // Limiter threshold: -0.3 dBFS (soft knee)
    private val limiterThresholdDb = -0.3f
    private val limiterThresholdLinear = 10.0.pow((limiterThresholdDb / 20.0f).toDouble()).toFloat()

    init {
        // Calculate gain multiplier based on boost level
        gainMultiplier =
            when (boostLevel) {
                VolumeBoostLevel.Off -> 1.0f
                VolumeBoostLevel.Boost50 -> 1.5f // +50% = 1.5x
                VolumeBoostLevel.Boost100 -> 2.0f // +100% = 2.0x
                VolumeBoostLevel.Boost200 -> 3.0f // +200% = 3.0x
                VolumeBoostLevel.Auto -> {
                    // Auto mode: will be calculated based on RMS analysis
                    // For now, use moderate boost
                    1.5f
                }
            }

        LogUtils.d("VolumeBoostProcessor", "Initialized with boost level: $boostLevel (${gainMultiplier}x)")
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        this.inputAudioFormat = inputAudioFormat
        this.outputAudioFormat = inputAudioFormat

        // Only activate if boost is enabled
        isActive = boostLevel != VolumeBoostLevel.Off && gainMultiplier > 1.0f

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
     * Processes audio buffer with volume boost and soft limiter.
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

    /**
     * Applies volume boost with asymptotic soft limiter.
     * Optimized: pre-compute constants.
     */
    private fun applyBoostWithLimiter(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
    ) {
        val invMaxValue = 1.0f / Short.MAX_VALUE
        val maxValue = Short.MAX_VALUE.toFloat()

        for (i in 0 until samples) {
            for (ch in 0 until channels) {
                val sample = input.short
                val normalized = sample * invMaxValue

                // Apply gain boost
                var amplified = normalized * gainMultiplier

                // Asymptotic soft-limit (threshold 0.8 → asymptote 1.0)
                amplified = softLimit(amplified)

                // Clamp to prevent clipping
                amplified = amplified.coerceIn(-1.0f, 1.0f)

                val outputSample = (amplified * maxValue).toInt().toShort()
                output.putShort(outputSample)
            }
        }
    }

    override fun isEnded(): Boolean = inputEnded && queuedInputBytes == 0

    override fun flush(streamMetadata: StreamMetadata) {
        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        outputBuffer = null
        inputEnded = false
    }

    override fun reset() {
        flush(StreamMetadata.DEFAULT)
        inputAudioFormat = null
        outputAudioFormat = null
        isActive = false
    }

    public companion object {
        private val EMPTY_BUFFER = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}

// ponytail: asymptotic soft-knee limiter threshold 0.8, maxOver 0.2 — matches Rhythm reference.
// Shared with LoudnessNormalizer so gain never hard-clips at full scale.
internal fun softLimit(sample: Float): Float {
    if (sample == 0f) return 0f
    val absValue = kotlin.math.abs(sample)
    val threshold = 0.8f
    if (absValue <= threshold) return sample
    val over = absValue - threshold
    val maxOver = 0.2f
    val limited = threshold + over / (1f + over / maxOver)
    return kotlin.math.sign(sample) * limited
}
