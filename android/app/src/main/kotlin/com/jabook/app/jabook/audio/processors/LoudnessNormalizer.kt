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
 * Audio processor for loudness normalization using RMS-based approach.
 *
 * This processor normalizes audio to a target RMS level to ensure
 * consistent volume across different audio files.
 *
 * Supports:
 * - ReplayGain metadata (if present in file) - preferred method
 * - RMS-based normalization (fallback if no metadata)
 *
 * Note: Full EBU R128 LUFS implementation is complex and requires
 * psychoacoustic filtering. This implementation uses RMS as a simpler
 * but effective alternative for speech content.
 */
@UnstableApi
public class LoudnessNormalizer(
    private val settings: AudioProcessingSettings,
) : AudioProcessor {
    private var inputAudioFormat: AudioProcessor.AudioFormat? = null
    private var outputAudioFormat: AudioProcessor.AudioFormat? = null
    private var isActive = false

    // Target RMS ~-20 dBFS, the usual level of mastered speech. The old 0.35 (-9 dBFS) gave
    // normal recordings ~3.5x gain and pushed every speech peak into the soft limiter (muddy sound).
    private val targetRms = 0.1f

    // RMS measurement window: 400ms
    private val windowSizeMs = 400
    private var windowSizeSamples = 0

    // Keep weighted RMS entries by frame-count, so 400ms window is stable across varying buffer sizes.
    private data class RmsWindowEntry(
        val rms: Float,
        val frames: Int,
    )

    private val rmsBuffer = ArrayDeque<RmsWindowEntry>()
    private var rmsWeightedSum = 0.0f
    private var rmsWindowFrames = 0

    // Gain adjustment (in linear scale)
    @Volatile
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

        // Calculate window size in samples
        val sampleRate = inputAudioFormat.sampleRate
        windowSizeSamples = (sampleRate * windowSizeMs / 1000).coerceAtLeast(1)

        // Initialize RMS buffer
        rmsBuffer.clear()
        rmsWeightedSum = 0.0f
        rmsWindowFrames = 0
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
     * Processes audio buffer with RMS-based normalization.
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

        // Calculate current RMS if not using ReplayGain
        if (replayGainDb == null) {
            calculateAndApplyRmsGain(input, output, samples, channels)
        } else {
            // Use ReplayGain if available
            applyReplayGain(input, output, samples, channels)
        }
    }

    /**
     * Calculates RMS and applies gain adjustment.
     */
    private fun calculateAndApplyRmsGain(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
    ) {
        // Calculate RMS of current buffer
        var sumSquares = 0.0
        val originalPosition = input.position()

        // Read samples and calculate RMS
        for (i in 0 until samples) {
            for (ch in 0 until channels) {
                val sample = input.short.toFloat() / Short.MAX_VALUE
                sumSquares += sample * sample
            }
        }

        val rms =
            if (samples > 0) {
                kotlin.math.sqrt(sumSquares / (samples * channels)).toFloat()
            } else {
                0.0f
            }

        // Update RMS sliding window using frame-weighted running average.
        // This keeps the intended 400ms horizon independent from varying input buffer sizes.
        val entryFrames = samples.coerceAtLeast(1)
        rmsBuffer.addLast(RmsWindowEntry(rms = rms, frames = entryFrames))
        rmsWeightedSum += rms * entryFrames
        rmsWindowFrames += entryFrames

        while (rmsWindowFrames > windowSizeSamples && rmsBuffer.isNotEmpty()) {
            val oldest = rmsBuffer.removeFirst()
            rmsWeightedSum -= oldest.rms * oldest.frames
            rmsWindowFrames -= oldest.frames
        }

        // Average RMS over the current window in O(1)
        val avgRms =
            if (rmsWindowFrames > 0) {
                rmsWeightedSum / rmsWindowFrames
            } else {
                rms
            }

        val previousGain = gainMultiplier
        // Pauses/breaths (buffer RMS below -40 dBFS) keep the gain: otherwise it climbs
        // in every pause and the next word starts too loud.
        if (rms > SPEECH_GATE_RMS && avgRms > 0.001f) {
            val targetGain = targetRms / avgRms
            // Smooth gain changes to avoid artifacts
            gainMultiplier = gainMultiplier * 0.9f + targetGain * 0.1f
            gainMultiplier = gainMultiplier.coerceIn(0.1f, MAX_GAIN)
        }

        // Reset input position and apply gain
        input.position(originalPosition)
        applyGain(input, output, samples, channels, previousGain, gainMultiplier)
    }

    /**
     * Applies ReplayGain adjustment.
     */
    private fun applyReplayGain(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
    ) {
        applyGain(input, output, samples, channels, gainMultiplier, gainMultiplier)
    }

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
        rmsBuffer.clear()
        rmsWeightedSum = 0.0f
        rmsWindowFrames = 0
        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        outputBuffer = null
        inputEnded = false
        // Clear per-stream state so the metadata handler re-arms for each new stream;
        // otherwise ReplayGain from the previous track poisons untagged ones.
        replayGainDb = null
        gainMultiplier = 1.0f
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
        // Convert dB to linear gain
        gainMultiplier = 10.0.pow((replayGainDb.toDouble() / 20.0)).toFloat()
        // Limit gain to reasonable range
        gainMultiplier = gainMultiplier.coerceIn(0.1f, 10.0f)
        LogUtils.d("LoudnessNormalizer", "ReplayGain set: ${replayGainDb}dB -> ${gainMultiplier}x")
    }

    public companion object {
        // Quiet recordings get at most ~+10 dB; more amplifies hiss and breaths.
        private const val MAX_GAIN = 3.0f
        private const val SPEECH_GATE_RMS = 0.01f
        private val EMPTY_BUFFER = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}
