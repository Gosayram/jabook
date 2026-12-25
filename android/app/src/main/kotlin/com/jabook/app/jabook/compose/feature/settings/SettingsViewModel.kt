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

package com.jabook.app.jabook.compose.feature.settings

import android.content.Context
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.domain.usecase.ListeningStatsUseCase
import com.jabook.app.jabook.audio.processors.SpeedDialPolicy
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.backup.BackupService
import com.jabook.app.jabook.compose.data.backup.ImportStats
import com.jabook.app.jabook.compose.data.cache.CacheManager
import com.jabook.app.jabook.compose.data.cache.CacheStatistics
import com.jabook.app.jabook.compose.data.model.ScanProgress
import com.jabook.app.jabook.compose.data.network.MirrorHealth
import com.jabook.app.jabook.compose.data.network.MirrorManager
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.preferences.UserPreferences
import com.jabook.app.jabook.compose.data.preferences.UserPreferencesSerializer
import com.jabook.app.jabook.compose.data.repository.BooksRepository
import com.jabook.app.jabook.compose.data.repository.UserEqPresetRepository
import com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.data.torrent.TorrentState
import com.jabook.app.jabook.compose.data.worker.LibraryScanWorker
import com.jabook.app.jabook.compose.domain.usecase.library.GetLibraryUseCase
import com.jabook.app.jabook.compose.feature.library.ProductivePeriod
import com.jabook.app.jabook.compose.feature.library.WeeklyRecapState
import com.jabook.app.jabook.compose.feature.library.YearRecapState
import com.jabook.app.jabook.compose.feature.library.recapMinutes
import com.jabook.app.jabook.compose.feature.player.controller.AudioPlayerController
import com.jabook.app.jabook.util.FileUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * ViewModel for the Settings screen.
 *
 * Manages both old preferences (UserPreferencesRepository) and new Proto DataStore settings.
 * Gradually migrating to Proto DataStore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
public class SettingsViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val settingsRepository: SettingsRepository,
        private val userPreferencesRepository: UserPreferencesRepository, // Keep for migration
        private val authRepository: com.jabook.app.jabook.compose.domain.repository.AuthRepository,
        private val booksRepository: BooksRepository,
        private val mirrorManager: MirrorManager,
        private val backupService: BackupService,
        private val cacheManager: CacheManager,
        private val updateBookSettingsUseCase: com.jabook.app.jabook.compose.domain.usecase.library.UpdateBookSettingsUseCase,
        private val workManager: WorkManager,
        private val userEqPresetRepository: UserEqPresetRepository,
        private val torrentManager: TorrentManager,
        private val forumCatalog: com.jabook.app.jabook.compose.data.indexing.ForumCatalog,
        private val loggerFactory: LoggerFactory,
        private val getLibraryUseCase: GetLibraryUseCase,
        private val listeningStatsUseCase: ListeningStatsUseCase,
        private val audioPlayerController: AudioPlayerController,
    ) : ViewModel() {
        private val logger = loggerFactory.get("SettingsViewModel")

        init {
            // System per-app language (Android 13+) can drift from the picker's stored value —
            // appcompat auto-stores it, so mirror it back into the app's source of truth.
            viewModelScope.launch {
                val appLocales = AppCompatDelegate.getApplicationLocales()
                if (!appLocales.isEmpty) {
                    val tags = appLocales.toLanguageTags()
                    val stored = settingsRepository.userPreferences.first().languageCode
                    if (stored != tags) userPreferencesRepository.setLanguage(tags)
                }
            }

            // Eager forum-name refresh: the indexing forum selector shows the
            // "Форум {id}" fallback until the catalog table is populated, and
            // the only prior writers were the periodic SyncWorker (hours away)
            // and an explicit indexing run. Refresh once on this screen's first
            // entry when signed in and the table is still cold; unauthenticated
            // users keep the fallback labels (categories require a session).
            viewModelScope.launch {
                val authenticated =
                    withTimeoutOrNull(15_000L) {
                        authRepository.authStatus.first { it is com.jabook.app.jabook.compose.domain.model.AuthStatus.Authenticated }
                    }
                if (authenticated != null) {
                    runCatching {
                        if (forumCatalog.namesById().isEmpty()) forumCatalog.refresh()
                    }.onFailure { it.rethrowCancellation() }
                }
            }
        }

        // Expose active downloads for the settings UI
        public val activeDownloads: StateFlow<List<TorrentDownload>> =
            torrentManager.downloadsFlow
                .map { downloadMap ->
                    downloadMap.values
                        .filter { download ->
                            download.state in
                                setOf(
                                    TorrentState.DOWNLOADING,
                                    TorrentState.SEEDING,
                                    TorrentState.QUEUED,
                                    TorrentState.CHECKING,
                                    TorrentState.DOWNLOADING_METADATA,
                                    TorrentState.PAUSED,
                                )
                        }.sortedByDescending { it.addedTime }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )
        public val activeDownloadsCount: StateFlow<Int> =
            activeDownloads
                // Badge = what still downloads: a paused or seeding book is not work in progress.
                .map { list ->
                    com.jabook.app.jabook.compose.feature.torrent.TorrentActivitySummary
                        .of(list)
                        .let { it.downloading + it.queued }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = 0,
                )
        public val scanProgress: StateFlow<ScanProgress> =
            booksRepository.getScanProgress().stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = ScanProgress.Idle,
            )

        public val weeklyRecapState: StateFlow<WeeklyRecapState?> =
            // Open upper bound: a fixed "now" left out every session started after the screen was opened.
            getLibraryUseCase(com.jabook.app.jabook.compose.data.model.BookSortOrder.BY_ACTIVITY)
                .flatMapLatest { books ->
                    listeningStatsUseCase
                        .observeSummary(
                            fromEpochMs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7),
                            toEpochMs = Long.MAX_VALUE,
                        ).combine(
                            listeningStatsUseCase.observePeakListeningHour(
                                fromEpochMs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7),
                                toEpochMs = Long.MAX_VALUE,
                            ),
                        ) { summary, peakHour ->
                            val weeklyCompletedBooks =
                                books.count {
                                    it.isCompleted &&
                                        (it.lastPlayedDate ?: 0L) >= System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
                                }
                            WeeklyRecapState(
                                minutesListened = recapMinutes(summary.totalContentTimeMs),
                                booksCompleted = weeklyCompletedBooks,
                                productivePeriod = resolveProductivePeriodFromHour(peakHour),
                                streakDays = summary.activeDays.coerceAtLeast(0),
                            )
                        }
                }.catch {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    // Recap is optional — keep last known state on upstream failure
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = null,
                )

        public val yearRecapState: StateFlow<YearRecapState?> =
            getLibraryUseCase(com.jabook.app.jabook.compose.data.model.BookSortOrder.BY_ACTIVITY)
                .flatMapLatest { books ->
                    listeningStatsUseCase
                        .observeSummary(
                            fromEpochMs = resolveYearStartEpochMs(),
                            toEpochMs = Long.MAX_VALUE,
                        ).map { summary ->
                            val yearStartEpochMs = resolveYearStartEpochMs()
                            val completedBooks =
                                books.count { it.isCompleted && (it.lastPlayedDate ?: 0L) >= yearStartEpochMs }
                            val topAuthor =
                                books
                                    .groupingBy { it.author.ifBlank { context.getString(R.string.unknownAuthor) } }
                                    .eachCount()
                                    .maxByOrNull { it.value }
                                    ?.key
                                    ?: context.getString(R.string.unknownAuthor)

                            YearRecapState(
                                year =
                                    java.time.LocalDate
                                        .now()
                                        .year,
                                totalMinutesListened = recapMinutes(summary.totalContentTimeMs),
                                booksCompleted = completedBooks.coerceAtLeast(0),
                                activeDays = summary.activeDays.coerceAtLeast(0),
                                sessions = summary.totalSessions.coerceAtLeast(0),
                                topAuthor = topAuthor,
                            )
                        }
                }.catch {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    // Recap is optional — keep last known state on upstream failure
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = null,
                )

        /** Real minutes listened per day (from listening_sessions), feeding the settings heatmap. */
        public val dailyListeningMinutes: StateFlow<Map<java.time.LocalDate, Int>> =
            listeningStatsUseCase
                .observeDayStats(
                    fromEpochMs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(26 * 7),
                    toEpochMs = Long.MAX_VALUE,
                ).map { dayStats ->
                    dayStats.associate { stat ->
                        java.time.LocalDate.parse(stat.day) to (stat.contentTimeMs / 60000L).toInt().coerceAtLeast(1)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyMap(),
                )

        /**
         * Same scan as pulling the library down: without folders of the user's own it reads the default ones
         * (Audiobooks, Books, Podcasts, JabookAudio). It used to do nothing then while reporting "0 books added".
         */
        public fun scanLibrary() {
            LibraryScanWorker.enqueue(workManager)
        }

        public fun cancelScan() {
            workManager.cancelUniqueWork(LibraryScanWorker.WORK_NAME)
        }

        // Exposure of auth status for UI
        public val authStatus: StateFlow<com.jabook.app.jabook.compose.domain.model.AuthStatus> =
            authRepository.authStatus.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = com.jabook.app.jabook.compose.domain.model.AuthStatus.Unauthenticated,
            )

        public fun logout() {
            viewModelScope.launch {
                authRepository.logout()
            }
        }

        /**
         * Old user preferences - for backward compatibility.
         */
        public val userPreferences: StateFlow<com.jabook.app.jabook.compose.data.model.UserData?> =
            userPreferencesRepository.userData.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null,
            )

        /**
         * New Proto DataStore settings.
         */
        public val protoSettings: StateFlow<UserPreferences> =
            settingsRepository.userPreferences.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue =
                    com.jabook.app.jabook.compose.data.preferences
                        .UserPreferencesSerializer.defaultValue,
            )

        public val customEqBands: StateFlow<List<Int>> =
            settingsRepository.customEqBands.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = List(10) { 0 },
            )

        /** User layout-mode override (0 adaptive, 1 compact, 2 expanded). */
        public val layoutMode: StateFlow<Int> =
            settingsRepository.userPreferences
                .map { it.layoutMode }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = 0,
                )

        // ===== Old preferences API (kept for compatibility) =====

        public fun updateTheme(theme: com.jabook.app.jabook.compose.data.model.AppTheme) {
            viewModelScope.launch {
                userPreferencesRepository.setTheme(theme)
            }
        }

        public fun updateAutoPlayNext(enabled: Boolean) {
            viewModelScope.launch {
                userPreferencesRepository.setAutoPlayNext(enabled)
            }
        }

        public fun updateFont(font: com.jabook.app.jabook.compose.data.model.AppFont) {
            viewModelScope.launch {
                userPreferencesRepository.setFont(font)
            }
        }

        public fun updateNormalizeChapterTitles(enabled: Boolean) {
            viewModelScope.launch {
                userPreferencesRepository.setNormalizeChapterTitles(enabled)
            }
        }

        public fun updatePlaybackSpeed(speed: Float) {
            viewModelScope.launch {
                val stepped = SpeedDialPolicy.snapToStep(speed)
                userPreferencesRepository.setPlaybackSpeed(stepped)
                // As in the player: the open book remembers it too, or its old speed would come back on the next open
                val bookId = audioPlayerController.currentBookId.value ?: return@launch
                booksRepository.updatePreferredPlaybackSpeed(bookId, stepped)
            }
        }

        public fun updatePitchCorrection(enabled: Boolean) {
            viewModelScope.launch {
                userPreferencesRepository.setPitchCorrectionEnabled(enabled)
            }
        }

        public fun updateVisualizerMode(mode: Int) {
            viewModelScope.launch {
                settingsRepository.updateAudioVisualizerMode(mode)
            }
        }

        // ===== New Proto DataStore API =====

        public fun updateDynamicColors(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.updateDynamicColors(enabled)
            }
        }

        public fun updateAccentSwatchIndex(index: Int) {
            viewModelScope.launch {
                settingsRepository.updateAccentSwatchIndex(index)
            }
        }

        public fun updatePlayerCoverMode(mode: Int) {
            viewModelScope.launch {
                settingsRepository.updatePlayerCoverMode(mode)
            }
        }

        public fun updateLayoutMode(mode: Int) {
            viewModelScope.launch {
                settingsRepository.updateLayoutMode(mode)
            }
        }

        public fun updateAudioSettings(
            rewindSeconds: Int? = null,
            forwardSeconds: Int? = null,
            resumeRewindSeconds: Int? = null,
            resumeRewindMode: com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode? = null,
            resumeRewindAggressiveness: Float? = null,
            sleepTimerShakeExtendEnabled: Boolean? = null,
            holdToBoostSpeed: Float? = null,
            autoPipEnabled: Boolean? = null,
            headsetAutoplayEnabled: Boolean? = null,
            headsetButtonsChangeChapter: Boolean? = null,
            volumeBoost: String? = null,
            drcLevel: String? = null,
            speechCompressorLevel: String? = null,
            noiseGateLevel: String? = null,
            speechEnhancer: Boolean? = null,
            normalizeVolume: Boolean? = null,
            autoVolumeLeveling: Boolean? = null,
            skipSilence: Boolean? = null,
            skipSilenceThresholdDb: Float? = null,
            skipSilenceMinMs: Int? = null,
            skipSilenceMode: com.jabook.app.jabook.compose.data.preferences.SkipSilenceMode? = null,
            crossfadeEnabled: Boolean? = null,
            crossfadeDurationMs: Long? = null,
            crossfadeBetweenBooksMs: Long? = null,
            notificationActionSlots: List<Int>? = null,
            notificationLockscreenPrivate: Boolean? = null,
            autoSleepTimerEnabled: Boolean? = null,
            autoSleepTimerMinutes: Int? = null,
            autoRewindOnPause: Boolean? = null,
            autoRewindSeconds: Int? = null,
            noiseReductionLevel: String? = null,
            crossfeed: Boolean? = null,
            seedingMode: String? = null,
        ) {
            viewModelScope.launch {
                settingsRepository.updateAudioSettings(
                    rewindSeconds = rewindSeconds,
                    forwardSeconds = forwardSeconds,
                    resumeRewindSeconds = resumeRewindSeconds,
                    resumeRewindMode = resumeRewindMode,
                    resumeRewindAggressiveness = resumeRewindAggressiveness,
                    sleepTimerShakeExtendEnabled = sleepTimerShakeExtendEnabled,
                    holdToBoostSpeed = holdToBoostSpeed,
                    autoPipEnabled = autoPipEnabled,
                    headsetAutoplayEnabled = headsetAutoplayEnabled,
                    headsetButtonsChangeChapter = headsetButtonsChangeChapter,
                    volumeBoost = volumeBoost,
                    drcLevel = drcLevel,
                    speechCompressorLevel = speechCompressorLevel,
                    noiseGateLevel = noiseGateLevel,
                    noiseReductionLevel = noiseReductionLevel,
                    crossfeed = crossfeed,
                    seedingMode = seedingMode,
                    speechEnhancer = speechEnhancer,
                    normalizeVolume = normalizeVolume,
                    autoVolumeLeveling = autoVolumeLeveling,
                    skipSilence = skipSilence,
                    skipSilenceThresholdDb = skipSilenceThresholdDb,
                    skipSilenceMinMs = skipSilenceMinMs,
                    skipSilenceMode = skipSilenceMode,
                    crossfadeEnabled = crossfadeEnabled,
                    crossfadeDurationMs = crossfadeDurationMs,
                    crossfadeBetweenBooksMs = crossfadeBetweenBooksMs,
                    notificationActionSlots = notificationActionSlots,
                    notificationLockscreenPrivate = notificationLockscreenPrivate,
                    autoSleepTimerEnabled = autoSleepTimerEnabled,
                    autoSleepTimerMinutes = autoSleepTimerMinutes,
                    autoRewindOnPause = autoRewindOnPause,
                    autoRewindSeconds = autoRewindSeconds,
                )
            }
        }

        public fun updateLanguage(languageCode: String) {
            viewModelScope.launch {
                userPreferencesRepository.setLanguage(languageCode)
                withContext(Dispatchers.Main) {
                    AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(languageCode),
                    )
                }
            }
        }

        public fun updateEqualizerPreset(presetName: String) {
            viewModelScope.launch {
                settingsRepository.updateEqualizerPreset(presetName)
            }
        }

        public fun updateCustomEqBands(bands: List<Int>) {
            viewModelScope.launch {
                settingsRepository.updateCustomEqBands(bands)
            }
        }

        public fun saveEqPreset(
            name: String,
            bands: List<Int>,
            preampMillibels: Int,
        ) {
            viewModelScope.launch {
                userEqPresetRepository.savePreset(
                    name = name,
                    bands = bands,
                    preampMillibels = preampMillibels,
                )
            }
        }

        // ===== Mirror Management =====

        /**
         * Current mirror domain from MirrorManager.
         */
        public val currentMirror: StateFlow<String> = mirrorManager.currentMirror

        /**
         * Available mirrors (default + custom).
         */
        public val availableMirrors: StateFlow<List<String>> = mirrorManager.availableMirrors

        /**
         * Update the selected mirror.
         */
        public fun updateMirror(domain: String) {
            viewModelScope.launch {
                mirrorManager.setMirror(domain)
            }
        }

        /**
         * Check mirror health and invoke callback with result.
         */
        public fun checkMirrorHealth(
            domain: String,
            onResult: (MirrorHealth) -> Unit,
        ) {
            viewModelScope.launch {
                val health = mirrorManager.checkMirrorHealth(domain)
                onResult(health)
            }
        }

        /**
         * Add a custom mirror domain.
         */
        public fun addCustomMirror(domain: String) {
            viewModelScope.launch {
                mirrorManager.addCustomMirror(domain)
            }
        }

        /**
         * Remove a custom mirror domain.
         */
        public fun removeCustomMirror(domain: String) {
            viewModelScope.launch {
                mirrorManager.removeCustomMirror(domain)
            }
        }

        /**
         * Update auto-switch mirror setting.
         */
        public fun updateAutoSwitch(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.updateAutoSwitchMirror(enabled)
            }
        }

        // ===== Download Settings =====

        public fun updateDownloadPath(uriString: String) {
            val path = FileUtils.resolvePathFromUri(uriString)
            viewModelScope.launch {
                settingsRepository.updateDownloadPath(path)
            }
        }

        public fun updateWifiOnly(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.updateWifiOnly(enabled)
            }
        }

        public fun updateAutoLoadCoversOnCellular(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.updateAutoLoadCoversOnCellular(enabled)
            }
        }

        private val _torrentStorageSize = MutableStateFlow<Long>(0L)
        public val torrentStorageSize: StateFlow<Long> = _torrentStorageSize.asStateFlow()

        /**
         * Forum display labels (forum ID → real name, optionally prefixed with
         * its parent category) for the indexing forum selector. Empty until
         * [ForumCatalog.refresh] has succeeded at least once — UI falls back to
         * "Forum {id}" strings while empty. The init block eagerly refreshes
         * the catalog when the table is cold and the user is signed in.
         */
        public val forumNameLabels: StateFlow<Map<String, String>> =
            forumCatalog
                .observeAll()
                .map { forums ->
                    // Bare names: the parent section prefix made every row two lines and broke the genre order.
                    forums.associate { forum -> forum.forumId to forum.name }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyMap(),
                )

        public fun loadTorrentStorageSize() {
            viewModelScope.launch {
                // Empty = default; downloads then land in public Downloads/JabookAudio (TopicViewModel)
                val path =
                    protoSettings.value.downloadPath.ifEmpty {
                        File(
                            android.os.Environment.getExternalStoragePublicDirectory(
                                android.os.Environment.DIRECTORY_DOWNLOADS,
                            ),
                            "JabookAudio",
                        ).absolutePath
                    }
                if (path.isNotEmpty()) {
                    // getDirectorySize throws if the dir vanishes mid-walk (ejected SD card):
                    // IO dispatcher + swallow, or an uncaught error kills the process.
                    val size =
                        withContext(Dispatchers.IO) {
                            runCatching { FileUtils.getDirectorySize(File(path)) }.getOrDefault(0L)
                        }
                    _torrentStorageSize.value = size
                }
            }
        }

        public fun refreshLocalNetworkAccess(): Unit = torrentManager.refreshLocalNetworkAccess()

        public fun deleteAllTorrents(deleteFiles: Boolean) {
            if (_cacheOperation.value == CacheOperationState.Clearing) return
            viewModelScope.launch {
                _cacheOperation.value = CacheOperationState.Clearing
                try {
                    torrentManager.deleteAllTorrents(deleteFiles)
                    // Refresh size after a short delay to allow file system ops
                    kotlinx.coroutines.delay(500L)
                    loadTorrentStorageSize()
                } finally {
                    _cacheOperation.value = CacheOperationState.Idle
                }
            }
        }

        // ===== Backup & Restore =====

        private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
        public val backupState: StateFlow<BackupUiState> = _backupState.asStateFlow()

        /**
         * Export app data to JSON backup file; the screen then saves it where the user picks, or shares it.
         */
        public fun exportData(share: Boolean) {
            if (_backupState.value is BackupUiState.Exporting || _backupState.value is BackupUiState.Importing) return
            viewModelScope.launch {
                try {
                    _backupState.value = BackupUiState.Exporting
                    val uri = backupService.exportToFile()
                    _backupState.value = BackupUiState.ExportReady(uri, share)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Backup export failed" }
                    _backupState.value = BackupUiState.Error(context.getString(R.string.export_failed))
                }
            }
        }

        /** Copies the exported backup to the document the user created. */
        public fun saveBackupTo(
            source: Uri,
            target: Uri,
        ) {
            viewModelScope.launch {
                _backupState.value =
                    try {
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            checkNotNull(resolver.openInputStream(source)).use { input ->
                                checkNotNull(resolver.openOutputStream(target, "wt")).use { input.copyTo(it) }
                            }
                        }
                        BackupUiState.ExportSaved
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e(e) { "Saving the backup failed" }
                        BackupUiState.Error(context.getString(R.string.export_failed))
                    }
            }
        }

        /**
         * Import app data from JSON backup file.
         */
        public fun importData(uri: android.net.Uri) {
            if (_backupState.value is BackupUiState.Exporting || _backupState.value is BackupUiState.Importing) return
            viewModelScope.launch {
                try {
                    _backupState.value = BackupUiState.Importing
                    val stats = backupService.importFromFile(uri)
                    _backupState.value = BackupUiState.ImportComplete(stats)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Backup import failed" }
                    _backupState.value = BackupUiState.Error(context.getString(R.string.import_failed))
                }
            }
        }

        /**
         * Reset backup state to Idle.
         */
        public fun resetBackupState() {
            _backupState.value = BackupUiState.Idle
        }

        // ===== Cache Management =====

        private val _cacheStats = MutableStateFlow<CacheStatistics?>(null)
        public val cacheStats: StateFlow<CacheStatistics?> = _cacheStats.asStateFlow()

        private val _cacheOperation = MutableStateFlow<CacheOperationState>(CacheOperationState.Idle)
        public val cacheOperation: StateFlow<CacheOperationState> = _cacheOperation.asStateFlow()

        /**
         * Load cache statistics.
         *
         * @param markLoading When false, refreshes stats silently without touching
         *   [CacheOperationState] — used after a clear so the terminal Success/Error
         *   state isn't clobbered by the refresh.
         */
        public fun loadCacheStatistics(markLoading: Boolean = true) {
            viewModelScope.launch {
                try {
                    if (markLoading) _cacheOperation.value = CacheOperationState.Loading
                    val stats = cacheManager.getCacheStatistics()
                    _cacheStats.value = stats
                    if (markLoading && _cacheOperation.value == CacheOperationState.Loading) {
                        _cacheOperation.value = CacheOperationState.Idle
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Loading cache stats failed" }
                    _cacheOperation.value = CacheOperationState.Error(context.getString(R.string.failed_to_load_cache_stats))
                }
            }
        }

        /**
         * Clear cache (all or specific type).
         *
         * A full clear (type == null) also ends the RuTracker session via
         * [AuthRepository.clearSession] — remembered credentials survive, so
         * auto-relogin restores the session on next use.
         */
        public fun clearCache(type: String? = null) {
            if (_cacheOperation.value == CacheOperationState.Clearing) return
            viewModelScope.launch {
                try {
                    _cacheOperation.value = CacheOperationState.Clearing
                    val success =
                        if (type != null) {
                            try {
                                val cacheType =
                                    com.jabook.app.jabook.compose.data.cache.CacheType
                                        .valueOf(type.uppercase())
                                cacheManager.clearCacheType(cacheType)
                            } catch (e: IllegalArgumentException) {
                                logger.e(e) { "Invalid cache type: $type" }
                                false
                            }
                        } else {
                            cacheManager.clearAllCache()
                        }

                    if (success) {
                        if (type == null) {
                            runCatching { authRepository.clearSession() }
                                .onFailure {
                                    it.rethrowCancellation()
                                    logger.e(it) { "Failed to clear auth session" }
                                }
                        }
                        loadCacheStatistics(markLoading = false) // Reload stats silently
                        _cacheOperation.value = CacheOperationState.Success
                    } else {
                        _cacheOperation.value = CacheOperationState.Error(context.getString(R.string.failed_to_clear_cache))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Clearing cache failed" }
                    _cacheOperation.value = CacheOperationState.Error(context.getString(R.string.failed_to_clear_cache))
                }
            }
        }

        /**
         * Reset cache operation state.
         */
        public fun resetCacheOperation() {
            _cacheOperation.value = CacheOperationState.Idle
        }

        /**
         * Toggle download speed limiting.
         */
        public fun updateLimitDownloadSpeed(enabled: Boolean) {
            viewModelScope.launch {
                settingsRepository.updateLimitDownloadSpeed(enabled)
            }
        }

        /**
         * Update max download speed in KB/s.
         */
        public fun updateMaxDownloadSpeed(speedKb: Int) {
            viewModelScope.launch {
                settingsRepository.updateMaxDownloadSpeed(speedKb)
            }
        }

        /**
         * Update max concurrent downloads.
         */
        public fun updateMaxConcurrentDownloads(count: Int) {
            viewModelScope.launch {
                settingsRepository.updateMaxConcurrentDownloads(count)
            }
        }

        /** Quick indexing depth window in days (0 = All). */
        public fun updateIndexingDaysWindow(days: Int) {
            viewModelScope.launch {
                settingsRepository.updateIndexingDaysWindow(days)
            }
        }

        /**
         * Resets all per-book custom seek settings to global defaults.
         */
        public fun resetAllBookSettings() {
            viewModelScope.launch {
                updateBookSettingsUseCase.resetAll()
            }
        }
    }

internal fun resolveProductivePeriodFromHour(peakHour: Int): ProductivePeriod {
    if (peakHour < 0) return ProductivePeriod.UNKNOWN
    return when (peakHour) {
        in 5..11 -> ProductivePeriod.MORNING
        in 12..16 -> ProductivePeriod.DAY
        in 17..22 -> ProductivePeriod.EVENING
        else -> ProductivePeriod.NIGHT
    }
}

private fun resolveYearStartEpochMs(): Long =
    java.time.LocalDate
        .now()
        .withDayOfYear(1)
        .atStartOfDay(java.time.ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

/**
 * UI state for backup/restore operations.
 */
public sealed class BackupUiState {
    public data object Idle : BackupUiState()

    public data object Exporting : BackupUiState()

    public data class ExportReady(
        val uri: Uri,
        val share: Boolean,
    ) : BackupUiState()

    public data object ExportSaved : BackupUiState()

    public data object Importing : BackupUiState()

    public data class ImportComplete(
        val stats: ImportStats,
    ) : BackupUiState()

    public data class Error(
        val message: String,
    ) : BackupUiState()
}

/**
 * UI state for cache operations.
 */
public sealed class CacheOperationState {
    public data object Idle : CacheOperationState()

    public data object Loading : CacheOperationState()

    public data object Clearing : CacheOperationState()

    public data object Success : CacheOperationState()

    public data class Error(
        val message: String,
    ) : CacheOperationState()
}
