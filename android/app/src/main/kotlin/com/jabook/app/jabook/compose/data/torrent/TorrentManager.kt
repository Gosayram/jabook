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

package com.jabook.app.jabook.compose.data.torrent

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.network.NetworkMonitor
import com.jabook.app.jabook.compose.data.network.NetworkType
import com.jabook.app.jabook.compose.data.network.TorrentDownloadNetworkPolicy
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.preferences.UserPreferences
import com.jabook.app.jabook.compose.data.worker.WorkConstraintsPolicy
import com.jabook.app.jabook.utils.loggingCoroutineExceptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level coordinator for torrent operations
 * Manages session lifecycle and coordinates between SessionManager and Service
 */
@Singleton
public class TorrentManager
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val session: TorrentSession,
        private val repository: TorrentDownloadRepository,
        private val settingsRepository: SettingsRepository,
        private val networkMonitor: NetworkMonitor,
        private val loggerFactory: LoggerFactory,
    ) {
        private val logger = loggerFactory.get("TorrentManager")

        /** Current downloads */
        public val downloadsFlow: StateFlow<Map<String, TorrentDownload>>
            get() = session.downloadsFlow

        @Volatile
        private var isInitialized = false

        // Lifecycle generation: bumped by every initialize(). A detached shutdown
        // (launched from TorrentDownloadService.onDestroy on a scope that outlives
        // the instance) compares its captured generation against this — if a newer
        // initialize() won the race, the stale shutdown must not tear down the
        // session the new lifecycle just created.
        private val lifecycleGeneration = AtomicLong(0)

        /** Monotonic lifecycle token; captured before launching a detached shutdown. */
        public val currentGeneration: Long
            get() = lifecycleGeneration.get()

        private var scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.IO + loggingCoroutineExceptionHandler("ComposeTorrentManager"),
            )

        // Observation jobs are restarted on every initialize() after a shutdown(),
        // so they must be cancelled first or each service lifecycle would add duplicate collectors.
        private var dbSyncJob: Job? = null
        private var networkConstraintJob: Job? = null

        /**
         * Initialize torrent system. Returns this lifecycle's generation: the owner passes it to [shutdown], so a
         * stop that races the (off-Main) initialization still shuts down exactly what it started.
         */
        @Synchronized
        public fun initialize(): Long {
            // Bump first: any in-flight shutdown for an older generation becomes
            // stale the moment a new lifecycle starts — even if this call is
            // idempotent (session already alive).
            val generation = lifecycleGeneration.incrementAndGet()
            if (isInitialized) {
                logger.w { "Already initialized" }
                return generation
            }

            try {
                session.initSession()
                session.restoreActiveDownloads()
                isInitialized = true
                logger.i { "TorrentManager initialized" }

                // Start observing downloads for DB sync
                dbSyncJob?.cancel()
                dbSyncJob = observeAndSyncToDatabase()

                // Start observing network constraints
                networkConstraintJob?.cancel()
                networkConstraintJob = observeNetworkConstraints()
            } catch (e: NoSuchMethodError) {
                logger.e({ "libtorrent4j version mismatch - native library incompatible" }, e)
                // Don't throw - allow app to continue without torrent functionality
                // User will see error when trying to download
                isInitialized = false
            } catch (e: Exception) {
                logger.e({ "Failed to initialize" }, e)
                // Don't throw - allow app to continue
                isInitialized = false
            }
            return generation
        }

        /**
         * Add torrent and start download service
         */
        public fun addTorrent(
            magnetUri: String,
            savePath: String,
            selectedFileIndices: List<Int>? = null,
            topicId: String? = null,
        ): Result<String> {
            ensureInitialized()

            val result = session.addTorrent(magnetUri, savePath, selectedFileIndices, topicId)

            if (result.isSuccess) {
                // Start foreground service
                startDownloadService()
            }

            return result
        }

        /**
         * Remove torrent
         */
        public fun removeTorrent(
            hash: String,
            deleteFiles: Boolean = false,
        ) {
            session.removeTorrent(hash, deleteFiles)
            // A paused torrent's card outlives the service that posted it.
            context.getSystemService(NotificationManager::class.java)?.cancel(TorrentNotificationIds.forHash(hash))

            // Stop service if no active downloads
            if (downloadsFlow.value.isEmpty()) {
                stopDownloadService()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) TorrentTransferJobService.cancel(context)
            }
        }

        /**
         * Pause torrent
         */
        public fun pauseTorrent(hash: String) {
            // The user's pause wins: the network and seeding rules must not resume it later.
            networkPausedTorrents.remove(hash)
            seedingPausedTorrents.remove(hash)
            session.pauseTorrent(hash)
            scope.launch { repository.setPauseReason(hash, PauseReason.USER_PAUSED) }
        }

        /**
         * Resume torrent
         */
        public fun resumeTorrent(hash: String) {
            if (networkRestricted) holdForNetwork(setOf(hash)) else session.resumeTorrent(hash)
            scope.launch { repository.setPauseReason(hash, null) }
            startDownloadService()
        }

        /** Resumed on mobile data with "Wi-Fi only" on: wait for Wi-Fi instead of downloading now. */
        private fun holdForNetwork(hashes: Set<String>) {
            networkPausedTorrents.addAll(hashes - seedingPausedTorrents) // those follow the seeding rule
            pausedByNetwork = true
        }

        /**
         * Stop torrent (remove from session but keep in DB)
         */
        public fun stopTorrent(
            hash: String,
            deleteFiles: Boolean = false,
        ) {
            session.removeTorrent(hash, deleteFiles)
        }

        /**
         * Pause all torrents
         */
        public fun pauseAll() {
            networkPausedTorrents.clear()
            seedingPausedTorrents.clear()
            session.pauseAll()
            val hashes = downloadsFlow.value.keys
            scope.launch { hashes.forEach { repository.setPauseReason(it, PauseReason.USER_PAUSED) } }
        }

        /**
         * Resume all torrents
         */
        public fun resumeAll() {
            val hashes = downloadsFlow.value.keys
            if (networkRestricted) holdForNetwork(hashes) else session.resumeAll()
            scope.launch { hashes.forEach { repository.setPauseReason(it, null) } }
            startDownloadService()
        }

        /**
         * Retry a torrent that is not in the session (ERROR): requeue it so restore re-adds it
         * and libtorrent re-checks the files already on disk.
         */
        public fun retryTorrent(hash: String) {
            scope.launch {
                // Retry is a user "resume": a stale USER_PAUSED would make restore pause it again.
                repository.setPauseReason(hash, null)
                repository.requeue(hash)
                if (isInitialized) session.restoreActiveDownloads() else startDownloadService()
            }
        }

        /**
         * Bring persisted active downloads back after a process restart. The session is
         * otherwise started only by a new add, so the list showed "Downloading, 0 B/s"
         * while nothing ran. The service initializes, restores and stops itself if idle.
         * A finished book paused by the seeding rule counts too unless seeding is off: the session then watches the
         * network and seeds now or when Wi-Fi returns. Without it, an app started on mobile data never noticed Wi-Fi
         * (nor a change of the seeding setting) and the book stayed paused.
         */
        public suspend fun resumePersistedDownloads(persisted: List<TorrentDownload>) {
            if (isInitialized) return
            val seedWaiting =
                persisted.any { it.pauseReason == PauseReason.SEEDING_NOT_ALLOWED } &&
                    com.jabook.app.jabook.compose.data.network.SeedingMode
                        .fromPreference(settingsRepository.userPreferences.first().seedingMode) !=
                    com.jabook.app.jabook.compose.data.network.SeedingMode.OFF
            // A finished book wrongly left ERROR by older builds: restore re-adds it (see getActiveDownloads).
            val finishedInError = persisted.any { it.state == TorrentState.ERROR && it.progress >= 1f }
            if (seedWaiting || finishedInError || persisted.any { it.isActive }) startDownloadService()
        }

        /**
         * Get specific download
         */
        public fun getDownload(hash: String): TorrentDownload? = session.getDownload(hash)

        /**
         * Enable streaming mode for torrent
         */
        public fun enableStreaming(hash: String) {
            session.setSequentialDownload(hash, true)
        }

        /**
         * Prioritize specific file (e.g. for streaming)
         */
        public fun prioritizeFile(
            hash: String,
            fileIndex: Int,
            priority: Int,
        ) {
            session.prioritizeFile(hash, fileIndex, priority)
        }

        /**
         * Prioritize multiple files
         */
        public fun prioritizeFiles(
            hash: String,
            priorities: List<Int>,
        ) {
            session.setFilePriorities(hash, priorities)
        }

        /**
         * Check if file is ready for streaming
         */
        public fun isFileReadyForStreaming(
            hash: String,
            fileIndex: Int,
        ): Boolean = session.isFileReadyForStreaming(hash, fileIndex)

        /**
         * Get downloaded bytes
         */
        public fun getDownloadedBytes(
            hash: String,
            fileIndex: Int,
        ): Long = session.getDownloadedBytes(hash, fileIndex)

        /** After the user answered the ACCESS_LOCAL_NETWORK prompt (Android 17+). */
        public fun refreshLocalNetworkAccess(): Unit = session.refreshLocalNetworkAccess()

        /**
         * Delete all torrents
         */
        public fun deleteAllTorrents(deleteFiles: Boolean = false) {
            val hashes = downloadsFlow.value.keys.toList()
            hashes.forEach { hash ->
                session.removeTorrent(hash, deleteFiles)
            }
            stopDownloadService()
        }

        /**
         * Shutdown torrent system: persists resume data via [TorrentSession.stopSession]
         * and releases the native session. Safe to call repeatedly; a later
         * [initialize] restarts the session and its observers.
         *
         * @param expectedGeneration Lifecycle token captured by the caller. Callers
         * launching a DETACHED shutdown (service onDestroy) must capture
         * [currentGeneration] BEFORE launching — the coroutine may not start until
         * after Android recreated the service and re-initialized the manager, so a
         * capture inside the coroutine could falsely match the new lifecycle. If
         * [initialize] has since bumped the generation, this shutdown is stale and
         * skips teardown, leaving the live session alone.
         */
        @Synchronized
        public fun shutdown(expectedGeneration: Long = lifecycleGeneration.get()) {
            try {
                // Persist final states synchronously — sampling may still hold
                // the last emission (e.g. COMPLETED/PAUSED) unsaved.
                runBlocking { repository.saveAll(downloadsFlow.value.values.toList()) }
                // Re-check right before the destructive call (capture raced a
                // concurrent initialize up to this monitor boundary).
                if (lifecycleGeneration.get() != expectedGeneration) {
                    logger.i {
                        "Skipping stale shutdown: session re-initialized " +
                            "(generation $expectedGeneration != ${lifecycleGeneration.get()})"
                    }
                    return
                }
                session.stopSession()
                dbSyncJob?.cancel()
                dbSyncJob = null
                networkConstraintJob?.cancel()
                networkConstraintJob = null
                scope.cancel()
                scope =
                    CoroutineScope(
                        SupervisorJob() + Dispatchers.IO + loggingCoroutineExceptionHandler("ComposeTorrentManager"),
                    )
                // The hosts stop themselves. Stopping the service here killed a new one started for a resume or an
                // add while this shutdown was still saving resume data.
                isInitialized = false
                lastSeedingRule = null // a new session starts without an upload limit: apply it again
                logger.i { "TorrentManager shut down" }
            } catch (e: Exception) {
                logger.e({ "Error during shutdown" }, e)
            }
        }

        private fun ensureInitialized() {
            if (!isInitialized) {
                try {
                    initialize()
                    // Check if initialization actually succeeded
                    if (!isInitialized) {
                        throw IllegalStateException(
                            "TorrentManager initialization failed - libtorrent4j may not be available",
                        )
                    }
                } catch (e: Exception) {
                    logger.e({ "Failed to ensure initialization" }, e)
                    throw IllegalStateException("TorrentManager not initialized: ${e.message}", e)
                }
            }
        }

        private fun startDownloadService() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && TorrentTransferJobService.schedule(context)) {
                logger.i { "Downloads hosted by the user-initiated transfer job" }
                return
            }
            try {
                val intent =
                    Intent(context, TorrentDownloadService::class.java).apply {
                        action = TorrentDownloadService.ACTION_START
                    }
                androidx.core.content.ContextCompat
                    .startForegroundService(context, intent)
            } catch (e: android.app.ForegroundServiceStartNotAllowedException) {
                // Android 12+ blocks FGS start from background — reschedule via WorkManager
                logger.w {
                    "Cannot start FGS from background (Android 12+ restriction), " +
                        "falling back to WorkManager: ${e.message}"
                }
                scheduleServiceStartViaWorkManager()
            } catch (e: IllegalStateException) {
                logger.w { "Cannot start foreground service (may already be running): ${e.message}" }
            } catch (e: Exception) {
                logger.e({ "Failed to start download service" }, e)
            }
        }

        private fun scheduleServiceStartViaWorkManager() {
            try {
                val request =
                    OneTimeWorkRequestBuilder<TorrentStartWorker>()
                        .setConstraints(WorkConstraintsPolicy.userInitiatedDownload())
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    TorrentStartWorker.WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
                logger.i { "Scheduled TorrentStartWorker (${TorrentStartWorker.WORK_NAME}) as FGS fallback" }
            } catch (e: Exception) {
                logger.e({ "Failed to schedule TorrentStartWorker fallback" }, e)
            }
        }

        private fun stopDownloadService() {
            try {
                context.stopService(Intent(context, TorrentDownloadService::class.java))
            } catch (e: Exception) {
                logger.e({ "Failed to stop download service" }, e)
            }
        }

        /**
         * Start observing downloads and sync to database
         */
        @OptIn(FlowPreview::class)
        private fun observeAndSyncToDatabase(): Job =
            scope.launch {
                // libtorrent alerts can emit many times/sec during an active
                // transfer; persisting every emission rewrites all active rows
                // each time (write amplification). Sample to ~1 batch/sec —
                // unlike a drop-based throttle, the trailing emission (final
                // COMPLETED/PAUSED state) is always delivered.
                // Resume data is persisted separately via SAVE_RESUME_DATA.
                downloadsFlow
                    .sample(DB_SYNC_THROTTLE_MS)
                    .collect { downloads ->
                        if (downloads.isEmpty()) return@collect
                        // A torrent removed since this sample (delete raced the write) must not be re-inserted.
                        repository.saveAll(downloads.values.toList()) { hash -> hash in downloadsFlow.value }
                    }
            }

        private val networkPausedTorrents: MutableSet<String> = ConcurrentHashMap.newKeySet()

        @Volatile
        private var pausedByNetwork = false

        @Volatile
        private var networkRestricted = false

        /**
         * True while downloads in [downloads] are held back only by the network policy.
         * The download service must stay alive then: stopping it cancels the network
         * observer, and nothing would resume them when Wi-Fi returns.
         */
        public fun isWaitingForNetwork(downloads: Map<String, TorrentDownload>): Boolean =
            (pausedByNetwork && networkPausedTorrents.any { it in downloads }) ||
                // Seeding paused on mobile data: without this the host stopped, its network observer with it, and
                // seeding never came back on Wi-Fi (seen on the S23 FE emulator).
                (
                    lastSeedingRule?.first == com.jabook.app.jabook.compose.data.network.SeedingMode.WIFI_ONLY &&
                        seedingPausedTorrents.any { it in downloads }
                )

        private fun observeNetworkConstraints(): Job =
            scope.launch {
                combine(
                    settingsRepository.userPreferences,
                    networkMonitor.networkType,
                    // Re-check on added/restored torrents too, not only on network changes.
                    // Keys and finished ones: a torrent that finishes must be checked against the seeding rule.
                    downloadsFlow
                        .map { map ->
                            map.keys +
                                map.values.filter { it.state == TorrentState.SEEDING || it.state == TorrentState.COMPLETED }.map {
                                    "done:" +
                                        it.hash
                                }
                        }.distinctUntilChanged(),
                ) { prefs: UserPreferences, net: NetworkType, _: Set<String> ->
                    Triple(prefs.wifiOnlyDownload, net, prefs.seedingMode)
                }.collect { (wifiOnly, net, seedingMode) ->
                    handleNetworkChange(wifiOnly, net)
                    applySeedingPolicy(
                        com.jabook.app.jabook.compose.data.network.SeedingMode
                            .fromPreference(seedingMode),
                        net,
                    )
                }
            }

        // Finished torrents this manager paused because seeding is not allowed now (resumed when it is again).
        // Read by the download host's observer thread via isWaitingForNetwork().
        private val seedingPausedTorrents: MutableSet<String> = ConcurrentHashMap.newKeySet()

        @Volatile
        private var lastSeedingRule: Pair<com.jabook.app.jabook.compose.data.network.SeedingMode, NetworkType>? = null

        /**
         * Seeding follows its own setting, apart from downloads: Wi-Fi only by default, always, or never. Finished
         * books are paused while seeding is not allowed, and the session's upload is capped to a trickle so a
         * download in progress on mobile data does not upload in bulk.
         */
        private fun applySeedingPolicy(
            mode: com.jabook.app.jabook.compose.data.network.SeedingMode,
            net: NetworkType,
        ) {
            val policy = com.jabook.app.jabook.compose.data.network.TorrentSeedingPolicy
            if (lastSeedingRule != mode to net) {
                session.setUploadRateLimit(policy.uploadLimitBytesPerSecond(mode, net))
                lastSeedingRule = mode to net
            }
            val downloads = downloadsFlow.value
            seedingPausedTorrents.retainAll(downloads.keys)
            if (policy.allowsSeeding(mode, net)) {
                // Also the ones paused by the rule before a restart: the pause is persisted with its reason.
                scope.launch {
                    val toResume =
                        (seedingPausedTorrents + repository.hashesPausedFor(PauseReason.SEEDING_NOT_ALLOWED))
                            .filter { it in downloadsFlow.value }
                    if (toResume.isEmpty()) return@launch
                    logger.i { "Seeding allowed again: resuming ${toResume.size} finished torrents" }
                    // Session only: seeding alone does not start the download service.
                    toResume.forEach {
                        session.resumeTorrent(it)
                        repository.setPauseReason(it, null)
                    }
                    seedingPausedTorrents.removeAll(toResume.toSet())
                }
            } else {
                val seeding =
                    downloads.values
                        .filter {
                            it.state == TorrentState.SEEDING ||
                                it.state == TorrentState.COMPLETED
                        }.map { it.hash }
                        .filter { it !in seedingPausedTorrents }
                if (seeding.isNotEmpty()) {
                    logger.i { "Seeding not allowed ($mode on $net): pausing ${seeding.size} finished torrents" }
                    seedingPausedTorrents.addAll(seeding)
                    seeding.forEach { session.pauseTorrent(it) }
                    scope.launch { seeding.forEach { repository.setPauseReason(it, PauseReason.SEEDING_NOT_ALLOWED) } }
                }
            }
        }

        private fun handleNetworkChange(
            wifiOnly: Boolean,
            net: NetworkType,
        ) {
            val isRestricted =
                TorrentDownloadNetworkPolicy.shouldPauseForNetwork(
                    wifiOnlyEnabled = wifiOnly,
                    networkType = net,
                )

            networkRestricted = isRestricted
            if (isRestricted) {
                val currentDownloads = downloadsFlow.value
                // Forget removed torrents so they can't keep the service waiting forever.
                networkPausedTorrents.retainAll(currentDownloads.keys)

                // Active downloads not yet held back — includes ones added or restored
                // after the restriction started (they are resumed on add).
                val active =
                    currentDownloads.values
                        .filter {
                            it.state != TorrentState.PAUSED &&
                                it.state != TorrentState.ERROR &&
                                it.state != TorrentState.STOPPED &&
                                it.hash !in networkPausedTorrents
                        }.map { it.hash }

                if (active.isNotEmpty()) {
                    networkPausedTorrents.addAll(active)

                    // Before the pauses: each one publishes state, and a host that sees nothing active and nothing
                    // waiting shuts down.
                    val firstPause = !pausedByNetwork
                    pausedByNetwork = true
                    logger.i { "Pausing ${active.size} torrents (network restricted)" }
                    active.forEach { session.pauseTorrent(it) }

                    // Debounce toasts: on flappy networks the pause/resume toggles
                    // repeatedly — don't spam the user with one toast per transition.
                    if (firstPause) showNetworkToast(context, R.string.downloadsPausedWifiRequired)
                }
            } else {
                // WiFi, Ethernet, or restriction disabled
                if (pausedByNetwork) {
                    logger.i { "Resuming ${networkPausedTorrents.size} torrents (Restored from Network pause)" }
                    networkPausedTorrents.forEach { resumeTorrent(it) }
                    networkPausedTorrents.clear()
                    pausedByNetwork = false

                    // Debounce toasts: one per transition burst, not per network flap.
                    showNetworkToast(context, R.string.downloadsResumed)
                }
            }
        }

        // Debounce helper: at most one network-restriction toast every 10s.
        private var lastNetworkToastMs = 0L

        private fun showNetworkToast(
            context: android.content.Context,
            resId: Int,
        ) {
            val now = System.currentTimeMillis()
            if (now - lastNetworkToastMs < NETWORK_TOAST_DEBOUNCE_MS) return
            lastNetworkToastMs = now
            // Toast requires a Looper thread; this is called from the
            // Dispatchers.IO collector — post to the main looper.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    Toast
                        .makeText(context, context.getString(resId), Toast.LENGTH_SHORT)
                        .show()
                } catch (e: Exception) {
                    logger.w({ "Failed to show network toast" }, e)
                }
            }
        }

        public companion object {
            private const val NETWORK_TOAST_DEBOUNCE_MS = 10_000L
            private const val DB_SYNC_THROTTLE_MS = 1_000L
        }
    }
