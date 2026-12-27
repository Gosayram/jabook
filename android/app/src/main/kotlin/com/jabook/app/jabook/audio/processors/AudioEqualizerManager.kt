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

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.jabook.app.jabook.crash.CrashDiagnostics
import com.jabook.app.jabook.util.LogUtils
import com.jabook.app.jabook.utils.loggingCoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the session equalizer for audiobook playback: [DynamicsProcessing] (exactly our 10 preset bands, input
 * gain, and a limiter at the end so raised bands cannot clip), with the device [Equalizer] as the fallback when
 * DynamicsProcessing cannot be created (it usually has only 5 bands, so presets are interpolated onto them).
 *
 * Follows the same pattern as [PlaybackEnhancerService]:
 * - Attaches to ExoPlayer's audio session on init / session change.
 * - Observes a Flow of [EqualizerPreset] from user preferences.
 * - Recreates the Equalizer when the audio session ID changes, restoring
 *   the current preset automatically.
 *
 * ## Thread safety
 *
 * The [Equalizer] is created and modified only from the main thread (via
 * [Player.Listener] callbacks and coroutine `Dispatchers.Main.immediate`).
 * The settings flow is collected on [Dispatchers.Default] but posts back
 * to main for safety.
 *
 * @property player The ExoPlayer instance to attach to.
 * @property settingsRepository Repository providing user EQ preferences.
 * @property eqFactory Factory for creating [Equalizer] instances (injectable for testing).
 */
@Singleton
public open class AudioEqualizerManager
    @Inject
    constructor(
        private val player: ExoPlayer,
        private val settingsRepository: com.jabook.app.jabook.compose.data.preferences.SettingsRepository,
    ) {
        private val scopeJob = SupervisorJob()
        private val scope =
            CoroutineScope(
                scopeJob + Dispatchers.Main.immediate + loggingCoroutineExceptionHandler("AudioEqualizerManager"),
            )
        private var presetCollectionJob: Job? = null

        /** The current system Equalizer, or null if disabled / not yet attached. */
        private var equalizer: Equalizer? = null
        private var dynamics: DynamicsProcessing? = null
        private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET

        /** The last preset that was applied — used to restore after session change. */
        private var currentPreset: EqualizerPreset = EqualizerPreset.DEFAULT

        /**
         * Persisted custom band gains (mB) from `customEqBands`, padded/truncated
         * to [EqualizerPreset.BAND_COUNT]. Used only when preset is CUSTOM.
         */
        private var customBandGainsMb: IntArray = IntArray(0)

        /** Flow of EQ presets combined with persisted custom band gains. */
        private val presetFlow: Flow<Pair<EqualizerPreset, IntArray>> =
            combine(
                settingsRepository.userPreferences,
                settingsRepository.customEqBands,
            ) { preferences, bands ->
                val preset = mapPresetName(preferences.equalizerPreset)
                val gains =
                    IntArray(EqualizerPreset.BAND_COUNT) { i -> bands.getOrElse(i) { 0 } }
                Pair(preset, gains)
            }.distinctUntilChanged { a, b ->
                // userPreferences emits on every unrelated setting change: re-apply only when the EQ input changed.
                a.first == b.first && a.second.contentEquals(b.second)
            }

        /** Player listener that re-attaches the Equalizer when audio session changes. */
        private val playerListener =
            object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    attachEqualizer(audioSessionId, currentPreset)
                }
            }

        /**
         * Initializes the manager. Call once from `AudioPlayerService.onCreate()`.
         *
         * Registers a player listener and subscribes to EQ preference changes.
         */
        public fun initialize() {
            player.addListener(playerListener)

            // Attach with currently known preset; collector below applies persisted preset once emitted.
            attachEqualizer(player.audioSessionId, currentPreset)

            // Observe preference changes
            presetCollectionJob?.cancel()
            presetCollectionJob =
                scope.launch {
                    presetFlow.collectLatest { (preset, gains) ->
                        currentPreset = preset
                        customBandGainsMb = gains
                        applyPreset(preset)
                    }
                }
        }

        /**
         * Releases the Equalizer and unregisters the player listener.
         * Call from `AudioPlayerService.onDestroy()`.
         */
        public fun release() {
            player.removeListener(playerListener)
            presetCollectionJob?.cancel()
            presetCollectionJob = null
            releaseEqualizer()
            // The scope stays alive: this is a @Singleton and the next service lifetime calls initialize() again.
            LogUtils.d(TAG, "Equalizer released")
        }

/**
         * Re-attaches the Equalizer to a specific audio session — called by the service
         * whenever the ACTIVE player changes (the injected singleton player's session is
         * idle while the custom processor player is in use).
         */
        public fun attachToAudioSession(audioSessionId: Int) {
            attachEqualizer(audioSessionId, currentPreset)
        }

        /**
         * Returns the number of EQ bands supported by the device, or 0 if
         * the Equalizer is not currently attached.
         */
        public fun getBandCount(): Int {
            val eq = equalizer ?: return 0
            return try {
                eq.numberOfBands.toInt()
            } catch (_: Exception) {
                0
            }
        }

        /**
         * Returns the center frequency of band [bandIndex] in milliHertz,
         * or 0 if the Equalizer is not available.
         */
        public fun getCenterFreq(bandIndex: Int): Int {
            val eq = equalizer ?: return 0
            return try {
                eq.getCenterFreq(bandIndex.toShort())
            } catch (_: Exception) {
                0
            }
        }

        /**
         * Returns the current band level for [bandIndex] in millibels,
         * or 0 if the Equalizer is not available.
         */
        public fun getBandLevel(bandIndex: Int): Int {
            val eq = equalizer ?: return 0
            return try {
                eq.getBandLevel(bandIndex.toShort()).toInt()
            } catch (_: Exception) {
                0
            }
        }

        // ---- Internal helpers ----

        private fun attachEqualizer(
            sessionId: Int,
            preset: EqualizerPreset,
        ) {
            // Already on this session (service start attaches the same id twice): re-creating it is wasted work.
            if ((equalizer != null || dynamics != null) && sessionId == attachedSessionId) return
            releaseEqualizer()

            if (sessionId == C.AUDIO_SESSION_ID_UNSET) return

            val dp = runCatching { createDynamicsProcessing(sessionId) }.getOrNull()
            if (dp != null) {
                try {
                    dynamics = dp
                    attachedSessionId = sessionId
                    applyPresetToDynamics(dp, preset)
                    LogUtils.d(TAG, "DynamicsProcessing attached to session $sessionId, preset=${preset.name}")
                    return
                } catch (ex: Exception) {
                    // A vendor DynamicsProcessing that fails to configure: fall back to the plain Equalizer.
                    LogUtils.w(TAG, "DynamicsProcessing failed, using Equalizer: ${ex.message}")
                    releaseEqualizer()
                }
            }
            try {
                val eq = createEqualizer(sessionId)
                equalizer = eq
                attachedSessionId = sessionId
                applyPresetToEq(eq, preset)
                LogUtils.d(TAG, "Equalizer attached to session $sessionId, preset=${preset.name}")
            } catch (ex: Exception) {
                LogUtils.e(TAG, "Failed to attach Equalizer: ${ex.message}", ex)
                CrashDiagnostics.reportNonFatal("audio_equalizer_attach", ex)
            }
        }

        /** Factory hook — overridable for tests. */
        protected open fun createEqualizer(sessionId: Int): Equalizer = Equalizer(0, sessionId)

        /** Our 10 bands as a pre-EQ, no compressor or post-EQ, a limiter last; null where the device refuses. */
        protected open fun createDynamicsProcessing(sessionId: Int): DynamicsProcessing? =
            DynamicsProcessing(
                0,
                sessionId,
                DynamicsProcessing.Config
                    .Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        DP_CHANNELS,
                        true,
                        EqualizerPreset.BAND_COUNT,
                        false,
                        0,
                        false,
                        0,
                        true,
                    ).setLimiterAllChannelsTo(
                        DynamicsProcessing.Limiter(
                            true,
                            true,
                            0,
                            LIMITER_ATTACK_MS,
                            LIMITER_RELEASE_MS,
                            LIMITER_RATIO,
                            LIMITER_THRESHOLD_DB,
                            0f,
                        ),
                    ).build(),
            )

        /** Preset gains and preamp in mB, or null when the curve is flat with no offset (nothing to do). */
        private fun presetCurve(preset: EqualizerPreset): Pair<IntArray, Int>? {
            val isCustom = preset == EqualizerPreset.CUSTOM && customBandGainsMb.isNotEmpty()
            val gains = if (isCustom) customBandGainsMb else preset.bandGainsMb
            // The volume boost is not subtracted here: that cancelled it. Its own limiter keeps the peaks below 0 dBFS,
            // and this preamp keeps the EQ from raising them.
            val preamp = if (isCustom) EqualizerPreset.calculateSafePreamp(customBandGainsMb) else preset.effectivePreamp()
            return if (preamp == 0 && gains.all { it == 0 }) null else gains to preamp
        }

        private fun applyPresetToDynamics(
            dp: DynamicsProcessing,
            preset: EqualizerPreset,
        ) {
            val (gains) =
                presetCurve(preset) ?: run {
                    dp.enabled = false
                    return
                }
            // The limiter behind the bands guards the peaks, so the voice keeps its loudness. The safe preamp made
            // every preset about 5 dB quieter. A custom curve is never raised: all sliders down must stay quiet.
            val level = EqualizerPreset.speechLevelPreamp(gains)
            val preamp = if (preset == EqualizerPreset.CUSTOM) minOf(level, 0) else level
            dp.setInputGainAllChannelsTo(preamp / MB_PER_DB)
            for (band in 0 until EqualizerPreset.BAND_COUNT) {
                dp.setPreEqBandAllChannelsTo(
                    band,
                    DynamicsProcessing.EqBand(true, bandUpperEdgeHz(band), gains.getOrElse(band) { 0 } / MB_PER_DB),
                )
            }
            dp.enabled = true
        }

        private fun applyPreset(preset: EqualizerPreset) {
            try {
                dynamics?.let { applyPresetToDynamics(it, preset) }
                val eq = equalizer ?: return
                applyPresetToEq(eq, preset)
                LogUtils.d(TAG, "Applied preset ${preset.name}")
            } catch (ex: Exception) {
                LogUtils.e(TAG, "Failed to apply preset ${preset.name}: ${ex.message}", ex)
            }
        }

        /**
         * Maps a [EqualizerPreset]'s band gains onto the device [Equalizer].
         *
         * The device may have fewer or more bands than [EqualizerPreset.BAND_COUNT].
         * Mapping is frequency-aware: for each device band we query [Equalizer.getCenterFreq]
         * and interpolate the preset gain at that frequency between the two surrounding
         * preset points ([EqualizerPreset.BAND_CENTER_FREQS_HZ]). When frequency data is
         * unavailable we fall back to the legacy evenly-spaced index mapping. Each gain is
         * clamped to the device's per-band min/max range.
         */
        private fun applyPresetToEq(
            eq: Equalizer,
            preset: EqualizerPreset,
        ) {
            val numBands = eq.numberOfBands.toInt()
            if (numBands <= 0) return

            // A flat curve with no level offset changes nothing: keep the effect off instead of running it for
            // nothing (the audio server warns about its CPU load, and some vendor Equalizers lower the level).
            val (presetGains, preamp) =
                presetCurve(preset) ?: run {
                    eq.enabled = false
                    return
                }
            eq.enabled = true

            for (i in 0 until numBands) {
                val presetGainMb =
                    try {
                        val centerFreqMhz = eq.getCenterFreq(i.toShort())
                        if (centerFreqMhz > 0) {
                            interpolateGainMb(centerFreqMhz / 1000f, presetGains)
                        } else {
                            legacyIndexGainMb(i, numBands, presetGains)
                        }
                    } catch (_: Exception) {
                        legacyIndexGainMb(i, numBands, presetGains)
                    }
                // Apply preamp offset to prevent clipping from positive band gains
                var gainMb = presetGainMb + preamp

                // Clamp to device band limits
                try {
                    val minLevel = eq.bandLevelRange[0].toInt()
                    val maxLevel = eq.bandLevelRange[1].toInt()
                    gainMb = gainMb.coerceIn(minLevel, maxLevel)
                } catch (_: Exception) {
                    // If range query fails, use gain as-is
                }

                eq.setBandLevel(i.toShort(), gainMb.toShort())
            }
        }

        /** Linear interpolation of preset gains at [freqHz] between neighboring preset points. */
        private fun interpolateGainMb(
            freqHz: Float,
            presetGainsMb: IntArray,
        ): Int {
            val presetFreqs = EqualizerPreset.BAND_CENTER_FREQS_HZ
            val lastIndex = minOf(presetFreqs.size, presetGainsMb.size) - 1
            if (freqHz <= presetFreqs[0]) return presetGainsMb[0]
            if (freqHz >= presetFreqs[lastIndex]) return presetGainsMb[lastIndex]
            var j = 0
            while (j < lastIndex - 1 && freqHz > presetFreqs[j + 1]) j++
            val t =
                (freqHz - presetFreqs[j].toFloat()) / (presetFreqs[j + 1] - presetFreqs[j]).toFloat()
            val gain = presetGainsMb[j] + t * (presetGainsMb[j + 1] - presetGainsMb[j])
            return Math.round(gain)
        }

        /** Legacy evenly-spaced index mapping used when the device frequency is unknown. */
        private fun legacyIndexGainMb(
            bandIndex: Int,
            numBands: Int,
            presetGainsMb: IntArray,
        ): Int =
            (bandIndex.toDouble() * (presetGainsMb.size.toDouble() / numBands.toDouble()))
                .toInt()
                .coerceIn(0, presetGainsMb.size - 1)
                .let { presetGainsMb[it] }

        private fun releaseEqualizer() {
            try {
                equalizer?.release()
                dynamics?.release()
            } catch (ex: Exception) {
                LogUtils.e(TAG, "Failed to release Equalizer: ${ex.message}", ex)
                CrashDiagnostics.reportNonFatal("audio_equalizer_release", ex)
            }
            equalizer = null
            dynamics = null
        }

        internal companion object {
            private const val TAG = "AudioEqualizerManager"
            private const val MB_PER_DB = 100f
            private const val DP_CHANNELS = 2
            private const val MAX_AUDIBLE_HZ = 20_000f

            // A safety brickwall, not a compressor: speech below -1 dBFS passes untouched.
            private const val LIMITER_ATTACK_MS = 1f
            private const val LIMITER_RELEASE_MS = 60f
            private const val LIMITER_RATIO = 10f
            private const val LIMITER_THRESHOLD_DB = -1f

            /** DynamicsProcessing bands are given by their upper edge: the geometric midpoint to the next center. */
            internal fun bandUpperEdgeHz(band: Int): Float {
                val centers = EqualizerPreset.BAND_CENTER_FREQS_HZ
                return if (band >= centers.lastIndex) {
                    MAX_AUDIBLE_HZ
                } else {
                    kotlin.math.sqrt(centers[band].toFloat() * centers[band + 1].toFloat())
                }
            }
        }
    }

/**
 * Maps a preference string to [EqualizerPreset].
 * Falls back to [EqualizerPreset.DEFAULT] for unknown values.
 */
public fun mapPresetName(name: String): EqualizerPreset = EqualizerPreset.entries.find { it.name == name } ?: EqualizerPreset.DEFAULT
