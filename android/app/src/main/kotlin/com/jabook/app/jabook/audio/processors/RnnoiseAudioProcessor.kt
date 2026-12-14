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
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.jabook.app.jabook.util.LogUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Noise reduction strength: how much of the original signal is mixed back under the denoised one. */
public enum class NoiseReductionLevel(
    internal val dryMix: Float,
) {
    Off(1f),

    /** About -10 dB on the noise floor: hiss and hum go down, room tone and music beds stay recognisable. */
    Light(0.3f),

    /** Denoised signal only: the cleanest voice, but background music and effects are removed too. */
    Strong(0f),
}

/** One denoiser state per channel; frames of [frameSize] samples at 48 kHz in 16-bit scale, processed in place. */
internal interface DenoiseEngine {
    val isAvailable: Boolean
    val frameSize: Int

    fun create(): Long

    fun destroy(handle: Long)

    fun processFrame(
        handle: Long,
        frame: FloatArray,
    )
}

/** RNNoise 0.2 (xiph, BSD-3-Clause) built from src/main/cpp. */
internal object RnnoiseNative : DenoiseEngine {
    override val isAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("jabook_rnnoise") }
            .onFailure { LogUtils.w("RnnoiseNative", "Noise reduction library not available: ${it.message}") }
            .isSuccess
    }
    override val frameSize: Int by lazy { if (isAvailable) nativeFrameSize() else RNNOISE_FRAME_SIZE }

    override fun create(): Long = nativeCreate()

    override fun destroy(handle: Long): Unit = nativeDestroy(handle)

    override fun processFrame(
        handle: Long,
        frame: FloatArray,
    ) {
        nativeProcessFrame(handle, frame)
    }

    @JvmStatic private external fun nativeCreate(): Long

    @JvmStatic private external fun nativeDestroy(handle: Long)

    @JvmStatic private external fun nativeFrameSize(): Int

    @JvmStatic private external fun nativeProcessFrame(
        handle: Long,
        frame: FloatArray,
    ): Float

    private const val RNNOISE_FRAME_SIZE = 480
}

/**
 * Neural noise reduction (RNNoise) for 16-bit PCM at 48 kHz, mono or stereo; the factory puts a resampler to
 * 48 kHz in front of it. Any other input, or a device without the library, passes through untouched.
 *
 * Buffers one RNNoise frame (10 ms) per channel: output lags input by up to one frame, and the partial frame
 * left at the end of a stream is emitted unprocessed. No allocation per buffer: per-channel frames are
 * allocated when the format is configured.
 */
@UnstableApi
public class RnnoiseAudioProcessor internal constructor(
    private val level: NoiseReductionLevel,
    private val engine: DenoiseEngine,
) : BaseAudioProcessor() {
    public constructor(level: NoiseReductionLevel) : this(level, RnnoiseNative)

    private var channels = 0
    private var handles = LongArray(0)
    private var wet: Array<FloatArray> = emptyArray()
    private var dry: Array<FloatArray> = emptyArray()
    private var filled = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported =
            level != NoiseReductionLevel.Off &&
                inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
                inputAudioFormat.sampleRate == SAMPLE_RATE_HZ &&
                inputAudioFormat.channelCount in 1..2 &&
                engine.isAvailable
        return if (supported) inputAudioFormat else AudioFormat.NOT_SET
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        val newChannels = inputAudioFormat.channelCount
        if (!isActive) {
            releaseStates()
            return
        }
        // Fresh states after a seek or format change: RNNoise keeps ~100 ms of history that no longer applies.
        releaseStates()
        channels = newChannels
        handles = LongArray(channels) { engine.create() }
        wet = Array(channels) { FloatArray(engine.frameSize) }
        dry = Array(channels) { FloatArray(engine.frameSize) }
        filled = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frameSize = engine.frameSize
        val inputFrames = inputBuffer.remaining() / (BYTES_PER_SAMPLE * channels)
        if (inputFrames == 0) return
        val outputFrames = ((filled + inputFrames) / frameSize) * frameSize
        val output = replaceOutputBuffer(outputFrames * BYTES_PER_SAMPLE * channels).order(ByteOrder.nativeOrder())
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        repeat(inputFrames) {
            for (c in 0 until channels) {
                val sample = input.short.toFloat()
                wet[c][filled] = sample
                dry[c][filled] = sample
            }
            filled++
            if (filled == frameSize) {
                for (c in 0 until channels) engine.processFrame(handles[c], wet[c])
                writeFrames(output, frameSize, level.dryMix)
                filled = 0
            }
        }
        output.flip()
    }

    override fun onQueueEndOfStream() {
        if (filled == 0) return
        // The last partial frame cannot be denoised (RNNoise needs a full frame): emit it as it came in.
        val output = replaceOutputBuffer(filled * BYTES_PER_SAMPLE * channels).order(ByteOrder.nativeOrder())
        writeFrames(output, filled, dryMix = 1f)
        filled = 0
        output.flip()
    }

    override fun onReset() {
        releaseStates()
    }

    private fun writeFrames(
        output: ByteBuffer,
        count: Int,
        dryMix: Float,
    ) {
        val wetMix = 1f - dryMix
        for (i in 0 until count) {
            for (c in 0 until channels) {
                val mixed = wet[c][i] * wetMix + dry[c][i] * dryMix
                output.putShort(mixed.coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort())
            }
        }
    }

    private fun releaseStates() {
        handles.forEach { if (it != 0L) engine.destroy(it) }
        handles = LongArray(0)
        channels = 0
        filled = 0
    }

    public companion object {
        /** RNNoise is trained for 48 kHz only. */
        public const val SAMPLE_RATE_HZ: Int = 48_000
        private const val BYTES_PER_SAMPLE = 2
    }
}
