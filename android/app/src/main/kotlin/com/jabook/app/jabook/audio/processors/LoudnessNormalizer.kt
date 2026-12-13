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

import android.util.Log
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import com.jabook.app.jabook.util.LogUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Loudness normalization with one constant gain per book (album gain, as ReplayGain / EBU R128 players do).
 *
 * The gain comes from the book's measured loudness ([BookLoudnessGain], set when the book changes); a file's own
 * ReplayGain tag is used while the book is not measured yet; otherwise audio passes at unity. The gain never rides
 * the signal: the old real-time leveller (400 ms window, up to +9.5 dB) pumped, lifted breaths and room noise in
 * pauses and flattened the narrator's dynamics. Peaks above the knee go through the shared soft limiter.
 */
@UnstableApi
public class LoudnessNormalizer(
    private val settings: AudioProcessingSettings,
) : AudioProcessor {
    private var inputAudioFormat: AudioProcessor.AudioFormat? = null
    private var outputAudioFormat: AudioProcessor.AudioFormat? = null
    private var isActive = false

    // Gain applied to the last buffer; a change ramps across the next buffer (no zipper/click).
    private var gainMultiplier = 1.0f

    // ReplayGain from metadata (if available)
    @Volatile
    private var replayGainDb: Float? = null

    // Input/output buffers
    private var queuedInputBuffer: ByteBuffer? = null
    private var queuedInputCapacity: Int = 0
    private var queuedInputBytes = 0
    private var outputBuffer: ByteBuffer? = null
    private var inputEnded = false

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        this.inputAudioFormat = inputAudioFormat
        this.outputAudioFormat = inputAudioFormat

        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        outputBuffer = null
        inputEnded = false

        // Performance guardrails:
        // - normalize only PCM_16BIT (actual algorithm path)
        // - disable for invalid channel count
        isActive =
            settings.normalizeVolume &&
            inputAudioFormat.encoding == android.media.AudioFormat.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount > 0

        LogUtils.d(
            "LoudnessNormalizer",
            "Configured: sampleRate=${inputAudioFormat.sampleRate}, " +
                "channels=${inputAudioFormat.channelCount}, " +
                "encoding=${inputAudioFormat.encoding}, " +
                "isActive=$isActive",
        )

        return checkNotNull(outputAudioFormat)
    }

    override fun isActive(): Boolean = isActive

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!isActive) {
            // If not active, just pass through
            return
        }

        // Store input buffer for processing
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
        if (!isActive || queuedInputBytes == 0) return EMPTY_BUFFER

        // Process all input buffers
        val totalSize = queuedInputBytes

        // Performance profiling (only in debug builds)
        val startTime =
            if (LogUtils.isLoggable("LoudnessNormalizer", Log.DEBUG)) {
                System.nanoTime()
            } else {
                0L
            }

        // Reuse output buffer when possible to avoid frequent allocations
        val preparedOutputBuffer =
            if (existingOutputBuffer == null || existingOutputBuffer.capacity() < totalSize) {
                ByteBuffer.allocateDirect(totalSize).order(ByteOrder.nativeOrder()).also {
                    outputBuffer = it
                }
            } else {
                existingOutputBuffer.clear()
                existingOutputBuffer
            }

        // Process each input buffer
        queuedInputBuffer?.let { buf ->
            buf.flip()
            processBuffer(buf, preparedOutputBuffer)
        }

        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        preparedOutputBuffer.flip()

        // Log processing time if profiling enabled
        if (startTime > 0) {
            val processingTimeMs = (System.nanoTime() - startTime) / 1_000_000.0
            val samplesProcessed = totalSize / 2 // 16-bit samples
            val throughput = samplesProcessed / processingTimeMs // samples per ms
            if (processingTimeMs > 10.0) { // Only log if processing takes > 10ms
                LogUtils.d(
                    "LoudnessNormalizer",
                    "Processed $samplesProcessed samples in ${processingTimeMs}ms " +
                        "($throughput samples/ms)",
                )
            }
        }

        return preparedOutputBuffer
    }

    /**
     * Applies the book gain (or the ReplayGain tag, or unity).
     */
    private fun processBuffer(
        input: ByteBuffer,
        output: ByteBuffer,
    ) {
        val format = inputAudioFormat ?: return

        // Only process 16-bit PCM (most common format)
        if (format.encoding != android.media.AudioFormat.ENCODING_PCM_16BIT) {
            // For other formats, pass through (can be extended later)
            output.put(input)
            return
        }

        val channels = format.channelCount
        val samples = input.remaining() / (2 * channels) // 16-bit = 2 bytes per sample

        val targetGain = BookLoudnessGain.linear ?: replayGainLinear() ?: 1.0f
        applyGain(input, output, samples, channels, gainMultiplier, targetGain)
        gainMultiplier = targetGain
    }

    private fun replayGainLinear(): Float? = replayGainDb?.let { 10.0.pow(it / 20.0).toFloat().coerceIn(REPLAY_GAIN_MIN, REPLAY_GAIN_MAX) }

    /**
     * Applies gain to audio samples, ramping linearly from [startGain] to [endGain]
     * across the buffer (a gain step at buffer edges is an audible zipper/click).
     */
    private fun applyGain(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
        startGain: Float,
        endGain: Float,
    ) {
        // Pre-compute constants to avoid repeated calculations
        val invMaxValue = 1.0f / Short.MAX_VALUE
        val maxValue = Short.MAX_VALUE.toFloat()
        val gainStep = if (samples > 0) (endGain - startGain) / samples else 0f
        var gain = startGain

        for (i in 0 until samples) {
            gain += gainStep
            for (ch in 0 until channels) {
                val sample = input.short
                val normalized = sample * invMaxValue // Faster than division
                // Soft knee instead of coerceIn: peaks of normal speech at the target gain
                // otherwise hard-clip at full scale.
                val amplified = softLimit(normalized * gain)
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
        // Clear per-stream state so the metadata handler re-arms for each new stream;
        // otherwise ReplayGain from the previous track poisons untagged ones. The applied gain stays:
        // it is the book's, and restarting from 1x would swell the volume after every seek.
        replayGainDb = null
    }

    override fun reset() {
        flush(StreamMetadata.DEFAULT)
        inputAudioFormat = null
        outputAudioFormat = null
        isActive = false
        replayGainDb = null
        gainMultiplier = 1.0f
    }

    /**
     * Sets ReplayGain value from metadata (if available).
     *
     * @param replayGainDb ReplayGain value in dB
     */
    public fun setReplayGain(replayGainDb: Float) {
        this.replayGainDb = replayGainDb
        LogUtils.d("LoudnessNormalizer", "ReplayGain set: ${replayGainDb}dB")
    }

    public companion object {
        private const val REPLAY_GAIN_MIN = 0.1f
        private const val REPLAY_GAIN_MAX = 4.0f // +12 dB, as for measured books
        private val EMPTY_BUFFER = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}
