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
import kotlin.math.sqrt

/**
 * Audio processor for dynamic range compression.
 *
 * Makes quiet parts louder and loud parts softer for comfortable listening
 * of audiobooks.
 *
 * Compression parameters by level (attack 5 ms, release 150 ms):
 * - Gentle: threshold -26 dB, ratio 2:1
 * - Medium: threshold -30 dB, ratio 2.5:1
 * - Strong: threshold -34 dB, ratio 3:1
 */
@UnstableApi
public class DynamicRangeCompressor(
    private val drcLevel: DRCLevel,
) : AudioProcessor {
    private var inputAudioFormat: AudioProcessor.AudioFormat? = null
    private var outputAudioFormat: AudioProcessor.AudioFormat? = null
    private var isActive = false

    // Compression parameters
    private var thresholdDb = -26.0f
    private var ratio = 2.0f
    private val attackMs = 5.0f
    private val releaseMs = 150.0f

    // Envelope follower state
    private var envelopeLevel = 0.0f

    // Attack and release coefficients (calculated from time constants)
    private var attackCoeff = 0.0f
    private var releaseCoeff = 0.0f

    private var curve = CompressorCurve(thresholdDb, slope = 0f)

    // Makeup gain to compensate for level reduction
    private var makeupGain = 1.0f

    private val limiter = PeakLimiter()

    // Input/output buffers
    private var queuedInputBuffer: ByteBuffer? = null
    private var queuedInputCapacity: Int = 0
    private var queuedInputBytes = 0
    private var outputBuffer: ByteBuffer? = null
    private var inputEnded = false

    init {
        // Set compression parameters based on level
        when (drcLevel) {
            DRCLevel.Off -> {
                isActive = false
            }
            DRCLevel.Gentle -> {
                thresholdDb = -26.0f
                ratio = 2.0f
            }
            DRCLevel.Medium -> {
                thresholdDb = -30.0f
                ratio = 2.5f
            }
            DRCLevel.Strong -> {
                thresholdDb = -34.0f
                ratio = 3.0f
            }
        }

        LogUtils.d(
            "DynamicRangeCompressor",
            "Initialized with DRC level: $drcLevel " +
                "(threshold=${thresholdDb}dB, ratio=$ratio:1, " +
                "attack=${attackMs}ms, release=${releaseMs}ms)",
        )
    }

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        this.inputAudioFormat = inputAudioFormat
        this.outputAudioFormat = inputAudioFormat

        // Only activate if DRC is enabled
        isActive = drcLevel != DRCLevel.Off

        if (isActive) {
            val sampleRate = inputAudioFormat.sampleRate

            // Calculate attack and release coefficients
            // Using exponential smoothing: coeff = 1 - exp(-1 / (time * sampleRate))
            attackCoeff = 1.0f - kotlin.math.exp(-1.0f / (attackMs * sampleRate / 1000.0f))
            releaseCoeff = 1.0f - kotlin.math.exp(-1.0f / (releaseMs * sampleRate / 1000.0f))

            curve = CompressorCurve(thresholdDb, slope = 1f - 1f / ratio)
            // What normal speech loses is given back, so only the quiet and the loud parts change
            makeupGain = 1f / curve.gain(SPEECH_ENVELOPE)
            limiter.configure(sampleRate)

            // Reset envelope follower
            envelopeLevel = 0.0f
        }

        queuedInputBuffer?.clear()
        queuedInputBytes = 0
        outputBuffer = null
        inputEnded = false

        LogUtils.d(
            "DynamicRangeCompressor",
            "Configured: sampleRate=${inputAudioFormat.sampleRate}, " +
                "channels=${inputAudioFormat.channelCount}, " +
                "isActive=$isActive, " +
                "threshold=$thresholdDb, " +
                "attackCoeff=$attackCoeff, " +
                "releaseCoeff=$releaseCoeff",
        )

        return checkNotNull(outputAudioFormat)
    }

    override fun isActive(): Boolean = isActive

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
     * Processes audio buffer with dynamic range compression.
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

        applyCompression(input, output, samples, channels)
    }

    /**
     * Applies dynamic range compression with envelope follower.
     * Optimized: single pass through samples, pre-compute constants.
     */
    private fun applyCompression(
        input: ByteBuffer,
        output: ByteBuffer,
        samples: Int,
        channels: Int,
    ) {
        val buffer = limiter.scratch(samples * channels)
        val invChannels = 1.0f / channels

        for (i in 0 until samples) {
            // One envelope for all channels, so that the stereo image does not move
            var sumSquares = 0.0f
            for (ch in 0 until channels) {
                val sample = input.short / Short.MAX_VALUE.toFloat()
                buffer[i * channels + ch] = sample
                sumSquares += sample * sample
            }
            val level = sqrt(sumSquares * invChannels)
            envelopeLevel += (level - envelopeLevel) * if (level > envelopeLevel) attackCoeff else releaseCoeff

            val finalGain = curve.gain(envelopeLevel) * makeupGain
            for (ch in 0 until channels) buffer[i * channels + ch] *= finalGain
        }
        limiter.write(output, samples, channels)
    }

    override fun isEnded(): Boolean = inputEnded && queuedInputBytes == 0

    override fun flush(streamMetadata: StreamMetadata) {
        envelopeLevel = 0.0f
        limiter.reset()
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

        /** Envelope of speech at the usual audiobook level (-18 dBFS RMS). */
        private const val SPEECH_ENVELOPE = 0.31f
    }
}
