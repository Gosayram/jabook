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

package com.jabook.app.jabook.compose.feature.festive

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import com.jabook.app.jabook.compose.data.preferences.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** What the UI needs to draw the winter look; [lively] = snow and twinkling are allowed on this device right now. */
public data class FestiveState(
    val mode: FestiveMode = FestiveMode.AUTO,
    /** Explicit season, or null = detected ([profile] then holds the detected one). */
    val chosenProfile: FestiveSeasonProfile? = null,
    val profile: FestiveSeasonProfile = FestiveSeasonProfile.WORLD,
    /** The season from SIM/network/locale, shown on the "detect" option even while another one is chosen. */
    val detectedProfile: FestiveSeasonProfile = FestiveSeasonProfile.WORLD,
    val active: Boolean = false,
    val snowEnabled: Boolean = true,
    val lightsEnabled: Boolean = true,
    val colorsEnabled: Boolean = true,
    val lively: Boolean = true,
    val daysToNewYear: Long? = null,
) {
    val showSnow: Boolean get() = active && snowEnabled && lively
    val showLights: Boolean get() = active && lightsEnabled
    val showColors: Boolean get() = active && colorsEnabled
}

/**
 * Festive settings (Proto DataStore) combined with today's date and the device's headroom. The date follows
 * system date/time/zone changes, so the look switches at midnight even with the app open; power-save mode
 * switches snow and twinkling off on the fly.
 */
@Singleton
public class FestiveRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val dataStore: DataStore<UserPreferences>,
    ) {
        /** Weak devices never get the animated parts (low-RAM flag or a small app heap). */
        private val capableDevice: Boolean by lazy {
            val am = context.getSystemService(ActivityManager::class.java)
            am != null && !am.isLowRamDevice && am.memoryClass >= MIN_MEMORY_CLASS_MB
        }

        private val detectedProfile: FestiveSeasonProfile by lazy {
            val tm = context.getSystemService(TelephonyManager::class.java)
            val locale = Locale.getDefault()
            FestiveSeason.detectProfile(tm?.simCountryIso, tm?.networkCountryIso, locale.country, locale.language)
        }

        public val state: Flow<FestiveState> =
            combine(dataStore.data, today(), powerSaveMode()) { prefs, date, powerSave ->
                val mode = FestiveSeason.parseMode(prefs.festiveMode)
                val chosen = FestiveSeason.parseProfile(prefs.festiveSeason)
                val profile = chosen ?: detectedProfile
                val active = FestiveSeason.isActive(mode, profile, date)
                FestiveState(
                    mode = mode,
                    chosenProfile = chosen,
                    profile = profile,
                    detectedProfile = detectedProfile,
                    active = active,
                    snowEnabled = !prefs.festiveSnowOff,
                    lightsEnabled = !prefs.festiveLightsOff,
                    colorsEnabled = !prefs.festiveColorsOff,
                    lively = capableDevice && !powerSave,
                    daysToNewYear = if (active) FestiveSeason.daysToNewYear(date) else null,
                )
            }.distinctUntilChanged()

        public suspend fun setMode(mode: FestiveMode): Unit = update { setFestiveMode(mode.name) }

        /** null = detect from SIM/network/locale. */
        public suspend fun setSeason(profile: FestiveSeasonProfile?): Unit = update { setFestiveSeason(profile?.name ?: "AUTO") }

        public suspend fun setSnow(enabled: Boolean): Unit = update { setFestiveSnowOff(!enabled) }

        public suspend fun setLights(enabled: Boolean): Unit = update { setFestiveLightsOff(!enabled) }

        public suspend fun setColors(enabled: Boolean): Unit = update { setFestiveColorsOff(!enabled) }

        private suspend fun update(change: UserPreferences.Builder.() -> Unit) {
            dataStore.updateData { it.toBuilder().apply(change).build() }
        }

        private fun today(): Flow<LocalDate> =
            broadcasts(Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
                .map { LocalDate.now() }
                .distinctUntilChanged()

        private fun powerSaveMode(): Flow<Boolean> {
            val pm = context.getSystemService(PowerManager::class.java)
            return broadcasts(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).map { pm?.isPowerSaveMode == true }.distinctUntilChanged()
        }

        /** Emits once on collection and again on each of the system [actions]. */
        private fun broadcasts(vararg actions: String): Flow<Unit> =
            callbackFlow {
                val receiver =
                    object : BroadcastReceiver() {
                        override fun onReceive(
                            context: Context,
                            intent: Intent,
                        ) {
                            trySend(Unit)
                        }
                    }
                val filter = IntentFilter().apply { actions.forEach(::addAction) }
                ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                trySend(Unit)
                awaitClose { context.unregisterReceiver(receiver) }
            }

        private companion object {
            const val MIN_MEMORY_CLASS_MB = 192
        }
    }
