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

package com.jabook.app.jabook.compose.data.preferences

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.jabook.app.jabook.core.datastore.DataStoreCorruptionPolicy
import com.jabook.app.jabook.util.LogUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * One-time migration from the legacy Preferences DataStore ("jabook_preferences")
 * into the Proto DataStore ("user_preferences.pb").
 *
 * Runs before any read of [UserPreferences] (guaranteed by the DataMigration contract),
 * copies every known legacy key into the proto builder, then deletes the legacy file so
 * the migration never runs twice and no second live preference store remains.
 *
 * Absence of the legacy file is a graceful no-op (fresh installs).
 */
public class LegacyPreferencesDataMigration
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : DataMigration<UserPreferences> {
        public companion object {
            public const val LEGACY_STORE_NAME: String = "jabook_preferences"

            // Keys mirror DataStoreUserPreferencesRepository (removed in favor of this store).
            private val THEME = stringPreferencesKey("theme")
            private val SORT_ORDER = stringPreferencesKey("sort_order")
            private val VIEW_MODE = stringPreferencesKey("view_mode")
            private val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
            private val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
            private val PITCH_CORRECTION_ENABLED = booleanPreferencesKey("pitch_correction_enabled")
            private val FONT = stringPreferencesKey("font")
            private val NORMALIZE_CHAPTER_TITLES = booleanPreferencesKey("normalize_chapter_titles")
            private val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
            private val STORAGE_FALLBACK_ENABLED = booleanPreferencesKey("storage_fallback_enabled")
            private val SPOTLIGHT_COMPLETED = booleanPreferencesKey("spotlight_completed")
            private val LANGUAGE_CODE = stringPreferencesKey("language_code")
        }

        private fun legacyFile(): File = context.preferencesDataStoreFile(LEGACY_STORE_NAME)

        override suspend fun shouldMigrate(currentData: UserPreferences): Boolean = legacyFile().exists()

        override suspend fun migrate(currentData: UserPreferences): UserPreferences {
            val file = legacyFile()
            if (!file.exists()) return currentData

            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.IO + job)
            val store =
                PreferenceDataStoreFactory.create(
                    corruptionHandler =
                        DataStoreCorruptionPolicy.preferencesHandler(LEGACY_STORE_NAME),
                    scope = scope,
                    produceFile = { file },
                )
            // The legacy store lives only for this read. Left open until cleanUp() (which DataStore skips when the
            // commit fails), a retry hit "multiple DataStores active for the same file", was taken for a corrupt
            // file, and cleanUp() then deleted the user's settings. A corrupt file is handled by the corruption
            // handler (empty preferences); any other read error propagates, so the migration retries and the file stays.
            val preferences: Preferences =
                try {
                    store.data.first()
                } catch (e: Exception) {
                    LogUtils.e("LegacyPrefsMigration", "Failed to read legacy preferences", e)
                    throw e
                } finally {
                    // Join: the file is released when the job completes, not when it is cancelled; a retry came earlier.
                    withContext(NonCancellable) { job.cancelAndJoin() }
                }

            return currentData
                .toBuilder()
                .apply {
                    preferences[THEME]?.let { name ->
                        runCatching { themeMode = ThemeMode.valueOf(name) }
                            .onFailure { LogUtils.e("LegacyPrefsMigration", "Unknown legacy theme value: $name", it) }
                    }
                    preferences[SORT_ORDER]?.let { librarySortOrder = it }
                    preferences[VIEW_MODE]?.let { viewMode = it }
                    // Legacy store defaulted these to true; proto3 can't distinguish an
                    // absent key from an explicit `false`, so default only when absent.
                    autoPlayNext = preferences[AUTO_PLAY_NEXT] ?: true
                    preferences[PLAYBACK_SPEED]?.takeIf { it > 0f }?.let { playbackSpeed = it }
                    pitchCorrectionEnabled = preferences[PITCH_CORRECTION_ENABLED] ?: true
                    preferences[FONT]?.let { font = it }
                    preferences[NORMALIZE_CHAPTER_TITLES]?.let { normalizeChapterTitles = it }
                    preferences[ONBOARDING_COMPLETED]?.let { onboardingCompleted = it }
                    preferences[STORAGE_FALLBACK_ENABLED]?.let { storageFallbackEnabled = it }
                    preferences[SPOTLIGHT_COMPLETED]?.let { spotlightCompleted = it }
                    preferences[LANGUAGE_CODE]?.takeIf { it.isNotBlank() }?.let { languageCode = it }
                    // Fresh copy = fields 66/67 above already carry explicit values (possibly
                    // `false`). Stamp schema 8 so the v8 default-true migration step skips this
                    // store instead of clobbering them; later steps (v9+) still run normally.
                    schemaVersion = 8
                }.build()
        }

        override suspend fun cleanUp() {
            try {
                legacyFile().delete()
            } catch (e: Exception) {
                if (e !is CorruptionException && e !is kotlinx.coroutines.CancellationException) {
                    LogUtils.e("LegacyPrefsMigration", "Failed to clean up legacy preferences", e)
                }
            }
        }
    }
