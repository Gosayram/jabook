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

import android.content.Context
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.storage.AtomicFileWriter
import com.jabook.app.jabook.compose.data.worker.LibraryScanWorker
import com.jabook.app.jabook.compose.data.worker.WorkConstraintsPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.LibTorrent
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.BlockFinishedAlert
import org.libtorrent4j.alerts.DhtErrorAlert
import org.libtorrent4j.alerts.ListenFailedAlert
import org.libtorrent4j.alerts.MetadataFailedAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PerformanceAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.SaveResumeDataFailedAlert
import org.libtorrent4j.alerts.StateChangedAlert
import org.libtorrent4j.alerts.StateUpdateAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.alerts.TrackerAnnounceAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages libtorrent4j session and torrent operations
 */
@Singleton
public class TorrentSessionManager
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val loggerFactory: LoggerFactory,
        private val torrentDownloadDao: TorrentDownloadDao,
        private val torrentResumeDao: TorrentResumeDao,
        private val stateBuilder: TorrentStateBuilder,
    ) {
        private val logger = loggerFactory.get("TorrentSessionManager")

        // Use SessionManager(false) like libretorrent to avoid automatic alert listener issues
        // @Volatile: initSession() is @Synchronized, but the field is also read from
        // alert/IO threads without the monitor, so writes must be visible without it.
        @Volatile
        private var session: SessionManager? = null
        private val torrents = ConcurrentHashMap<String, TorrentHandle>()
        private val topicIds = ConcurrentHashMap<String, String>()

        /** Removals with files whose cleanup (file deletion, row delete) is still running, by hash. */
        private val pendingDeletions = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

        // Hashes added via addTorrent() whose ADD_TORRENT alert has not fired yet.
        // Guards restoreActiveDownloads() (running concurrently after session init)
        // from re-adding a just-added torrent via a second code path.
        private val pendingAdds = ConcurrentHashMap.newKeySet<String>()

        // Restored hashes the user had paused; handleAddTorrent keeps them paused.
        private val restoreAsPaused = ConcurrentHashMap.newKeySet<String>()

        // Names to show until metadata arrives (magnet dn= or the stored row). Untrusted text: display only, never a path.
        private val knownNames = ConcurrentHashMap<String, String>()

        // File selections stashed by addTorrent() until metadata arrives — priorities
        // cannot be applied earlier because a magnet has no file list. Cleared on
        // removal and on application so failed magnets don't leak entries.
        private val selectedFileIndicesByHash = ConcurrentHashMap<String, Set<Int>>()

        // Ensures handleSaveResumeDataFailed retries at most once per failure burst:
        // a repeated failure alert (from the retry itself) means the retry failed too.
        private val resumeDataRetriesInFlight = ConcurrentHashMap.newKeySet<String>()
        private var lastLibrarySyncTriggerAtMs: Long = 0L

        private val _downloadsFlow = MutableStateFlow<Map<String, TorrentDownload>>(emptyMap())
        public val downloadsFlow: StateFlow<Map<String, TorrentDownload>> = _downloadsFlow.asStateFlow()

        private var sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Kept separate from sessionScope: stopSession() cancels alert processing, but must not
        // cancel a state snapshot already requested by a memory-pressure callback.
        private val statePersistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Tracks pending SaveResumeDataAlerts so stopSession() can await them before shutting down.
        // @Volatile: set under the class monitor, counted down from the libtorrent alert thread.
        @Volatile
        private var pendingResumeDataLatch: CountDownLatch? = null

        // The hashes stopSession() is waiting for: alerts from earlier pause/checkpoint requests must not open the
        // latch before the shutdown saves are answered (and persisted).
        @Volatile
        private var pendingResumeHashes: MutableSet<String>? = null

        /** Counts the stop wait down once per hash stopSession() asked for; other saves are ignored. */
        private fun releaseStopWait(hash: String) {
            if (pendingResumeHashes?.remove(hash) == true) pendingResumeDataLatch?.countDown()
        }

        internal companion object {
            private const val LIBRARY_SYNC_TRIGGER_COOLDOWN_MS = 3_000L
            private const val SESSION_STATE_DIRECTORY = "torrent"
            private const val SESSION_STATE_FILE = "session.state"

            // METADATA_FAILED never fires for dead DHT / no peers — without a timeout a
            // magnet-less-metadata torrent sits in DOWNLOADING_METADATA forever and is
            // re-added as a zombie on every session restore.
            private const val METADATA_TIMEOUT_MS = 90_000L
            private const val METADATA_CHECK_STEP_MS = 5_000L

            // Event-driven resume saves (pause/finish/stop) lose everything since the
            // last event on a crash — a periodic checkpoint bounds that loss to 5 min.
            private const val RESUME_CHECKPOINT_INTERVAL_MS = 300_000L

            // One retry for SaveResumeData failures; retrying longer masks a real
            // disk problem instead of surfacing it.
            private const val RESUME_DATA_RETRY_DELAY_MS = 5_000L

            // Added to every magnet. Each one answered a real announce twice, a minute apart, on 2026-12-13
            // (ngosang/trackerslist candidates + RuTracker's own); slow (>1 s) and unverifiable ones were left out.
            // HTTP(S) first: some users in Russia have UDP filtered (all UDP announces failed in a 1.3.2 log).
            // RuTracker's tracker answers magnet announces without a passkey and knows its swarms best.
            internal val FALLBACK_TRACKERS =
                listOf(
                    "http://bt.t-ru.org/ann?magnet",
                    "http://bt4.t-ru.org/ann?magnet",
                    "http://tracker.opentrackr.org:1337/announce",
                    "https://tracker.7471.top:443/announce",
                    "https://tracker.aburaya.live:443/announce",
                    "https://1.tracker.eu.org:443/announce",
                    "http://tracker.qu.ax:6969/announce",
                    "http://tracker.renfei.net:8080/announce",
                    "http://bt1.archive.org:6969/announce",
                    "http://tracker.dler.org:6969/announce",
                    "udp://tracker.opentrackr.org:1337/announce",
                    "udp://open.stealth.si:80/announce",
                    "udp://tracker-udp.gbitt.info:80/announce",
                    "udp://tracker.torrent.eu.org:451/announce",
                    "udp://open.demonii.com:1337/announce",
                    // Russian retrackers: Beeline/Corbina's public one, and the ISP-local name that resolves only
                    // inside Russian ISPs that run one (fails harmlessly elsewhere).
                    "udp://retracker01-msk-virt.corbina.net:80/announce",
                    "http://retracker.local/announce",
                )

            private val TRACKER_PARAM = Regex("[?&]tr=([^&]*)")

            /**
             * Appends the [FALLBACK_TRACKERS] a magnet does not list yet, so a release still finds peers when its own
             * tracker (RuTracker's, for page magnets) is down or blocked. Shared by the add path and the restore fallback.
             */
            internal fun withFallbackTrackers(magnetUri: String): String {
                val present =
                    TRACKER_PARAM
                        .findAll(magnetUri)
                        .map { runCatching { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrDefault(it.groupValues[1]) }
                        .toSet()
                val missing = FALLBACK_TRACKERS.filterNot { it in present }
                return magnetUri + missing.joinToString("") { "&tr=" + java.net.URLEncoder.encode(it, "UTF-8") }
            }
        }

        private val alertListener =
            object : AlertListener {
                override fun types(): IntArray? {
                    // Specify alert types explicitly like libretorrent does
                    // This is more efficient and avoids potential issues with null.
                    // Log alerts (PeerLog/TorrentLog/DhtLog) are excluded — SessionManager(false)
                    // already removes log categories from the alert mask, so registering them
                    // here would be dead code that can never fire.
                    return intArrayOf(
                        AlertType.ADD_TORRENT.swig(),
                        AlertType.METADATA_RECEIVED.swig(),
                        AlertType.METADATA_FAILED.swig(),
                        AlertType.STATE_CHANGED.swig(),
                        AlertType.TORRENT_FINISHED.swig(),
                        AlertType.TORRENT_ERROR.swig(),
                        AlertType.BLOCK_FINISHED.swig(),
                        AlertType.PIECE_FINISHED.swig(),
                        AlertType.DHT_ERROR.swig(),
                        AlertType.STATE_UPDATE.swig(),
                        AlertType.SAVE_RESUME_DATA.swig(),
                        AlertType.SAVE_RESUME_DATA_FAILED.swig(),
                        AlertType.TRACKER_REPLY.swig(),
                        AlertType.TRACKER_ERROR.swig(),
                        AlertType.TRACKER_ANNOUNCE.swig(),
                        AlertType.LISTEN_FAILED.swig(),
                        AlertType.PERFORMANCE.swig(),
                    )
                }

                override fun alert(alert: Alert<*>) {
                    try {
                        val alertType = alert.type()

                        // Handle specific alert types
                        when (alert) {
                            is AddTorrentAlert -> handleAddTorrent(alert)
                            is StateChangedAlert -> handleStateChanged(alert)
                            is TorrentFinishedAlert -> handleTorrentFinished(alert)
                            is TorrentErrorAlert -> handleTorrentError(alert)
                            is MetadataReceivedAlert -> handleMetadataReceived(alert)
                            is MetadataFailedAlert -> handleMetadataFailed(alert)
                            is ListenFailedAlert -> {
                                logger.e { "LISTEN_FAILED: ${alert.message()}" }
                            }
                            is PerformanceAlert -> {
                                logger.d { "PERFORMANCE: ${alert.message()}" }
                            }
                            is BlockFinishedAlert -> handleBlockFinished(alert)
                            is PieceFinishedAlert -> handlePieceFinished(alert)
                            is DhtErrorAlert -> handleDhtError(alert)
                            is StateUpdateAlert -> handleStateUpdate(alert)
                            is SaveResumeDataAlert -> handleSaveResumeData(alert)
                            is SaveResumeDataFailedAlert -> handleSaveResumeDataFailed(alert)
                            is TrackerReplyAlert -> {
                                val hash = alert.handle().infoHash().toHex()
                                logger.i { "TRACKER_REPLY for $hash: ${alert.numPeers()} peers from ${alert.trackerUrl()}" }
                            }
                            is TrackerErrorAlert -> {
                                val hash = alert.handle().infoHash().toHex()
                                logger.w { "TRACKER_ERROR for $hash: ${alert.errorMessage()} from ${alert.trackerUrl()}" }
                            }
                            is TrackerAnnounceAlert -> {
                                val hash = alert.handle().infoHash().toHex()
                                logger.d { "TRACKER_ANNOUNCE for $hash: ${alert.trackerUrl()}" }
                            }
                            else -> {
                                // Log unhandled alerts for debugging (use debug to avoid spam)
                                logger.d { "Unhandled alert: ${alertType.name} - ${alert.message()}" }
                            }
                        }
                    } catch (e: Exception) {
                        // Catch any exceptions in alert handling to prevent crashes
                        logger.e({ "Error handling alert: ${alert.type().name}" }, e)
                    }
                }
            }

        /**
         * Initialize libtorrent session.
         *
         * @Synchronized: without it, two concurrent callers can both pass the
         * null-check and leak one native session. stopSession()'s teardown phase
         * uses the same monitor, so init and teardown cannot interleave.
         */
        @Synchronized
        public fun initSession() {
            if (session != null) {
                logger.w { "Session already initialized" }
                return
            }
            if (!sessionScope.isActive) {
                sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            }

            try {
                // CRITICAL: Check if libtorrent4j classes are available before creating SessionManager
                // This helps catch NoSuchMethodError early, before static initialization
                try {
                    // Try to access a class that will trigger static initialization
                    // This will fail early if native library is incompatible
                    Class.forName("org.libtorrent4j.swig.alert")
                    logger.d { "libtorrent4j classes are available" }
                } catch (e: NoClassDefFoundError) {
                    logger.e({ "libtorrent4j classes not available - version mismatch" }, e)
                    session = null
                    return
                } catch (e: NoSuchMethodError) {
                    logger.e({ "libtorrent4j native method not found - version mismatch" }, e)
                    session = null
                    return
                } catch (e: LinkageError) {
                    logger.e({ "libtorrent4j linkage error during class check" }, e)
                    session = null
                    return
                } catch (e: Exception) {
                    logger.e({ "Could not verify libtorrent4j classes, proceeding anyway" }, e)
                }

                // Log libtorrent version for debugging (as shown in examples)
                try {
                    val version = LibTorrent.version()
                    logger.i { "Using libtorrent version: $version" }
                } catch (e: Exception) {
                    logger.e({ "Could not get libtorrent version" }, e)
                }

                val settings =
                    SettingsPack().apply {
                        // Connection settings
                        connectionsLimit(200)
                        downloadRateLimit(0) // Unlimited by default
                        uploadRateLimit(0) // Unlimited by default

                        // Listen on a port range to avoid ISP blocks on default port.
                        // IPv6 listener included: IPv6-only peers are otherwise invisible.
                        listenInterfaces("0.0.0.0:6881-6889,[::]:6881-6889")

                        // DHT and other settings are enabled by default in libtorrent4j
                        // Just keeping defaults

                        // Performance settings
                        activeDownloads(4)
                        activeSeeds(4)
                        activeLimit(8)

                        // Memory guardrails — prevent unbounded memory growth during long sessions
                        sendBufferWatermark(1024 * 1024) // 1 MiB send buffer watermark
                        activeDhtLimit(80) // cap DHT routing-table peers
                        try {
                            setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), 100)
                        } catch (_: NoSuchMethodError) {
                            // older libtorrent4j versions lack max_out_request_queue — safe to skip
                        }

                        // Best practices (libtorrent4j): improve peer discovery and resist
                        // ISP throttling without forcing encryption (which would shrink
                        // the reachable peer pool).
                        try {
                            setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
                            setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), true)
                            setBoolean(settings_pack.bool_types.announce_crypto_support.swigValue(), true)
                            setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), true)
                        } catch (_: NoSuchMethodError) {
                            // older libtorrent4j versions lack these flags — safe to skip
                        }
                        localNetworkAccess(LocalNetworkAccess.isGranted(context))
                    }

                val params = createSessionParams(settings)
                // Android 17: libtorrent's multi-threaded file I/O aborts the system MediaProvider (FUSE),
                // which kills this app too.
                // shortcut: single-threaded disk I/O, drop it when a fixed MediaProvider ships
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) params.setPosixDiskIO()
                // Use SessionManager(false) like libretorrent - this prevents automatic alert listener
                // which can cause NoSuchMethodError with some libtorrent4j versions
                session =
                    SessionManager(false).apply {
                        // Add listener BEFORE start() to ensure all alerts are captured
                        // This matches the pattern from libtorrent4j examples
                        addListener(alertListener)
                        start(params)
                    }

                // Verify session is running before proceeding
                // Note: isRunning() may not be available in all libtorrent4j versions
                try {
                    val isRunning = session?.isRunning() ?: false
                    if (!isRunning) {
                        logger.e { "Session failed to start - isRunning() returned false" }
                        throw IllegalStateException("Session failed to start")
                    }
                } catch (e: NoSuchMethodError) {
                    // isRunning() not available in this version, assume session started if no exception
                    logger.d { "isRunning() not available, assuming session started successfully" }
                }

                logger.i { "Torrent session initialized successfully" }
            } catch (e: NoClassDefFoundError) {
                logger.e({ "libtorrent4j classes not available - version mismatch" }, e)
                session = null // Ensure session is null on error
                // Don't throw - allow app to continue without torrent functionality
                // User will see error when trying to download
            } catch (e: NoSuchMethodError) {
                logger.e({ "libtorrent4j version mismatch - native library incompatible" }, e)
                session = null // Ensure session is null on error
                // Don't throw - allow app to continue without torrent functionality
                // User will see error when trying to download
            } catch (e: UnsatisfiedLinkError) {
                logger.e({ "Failed to load libtorrent4j native library" }, e)
                session = null // Ensure session is null on error
                // Don't throw - allow app to continue
            } catch (e: LinkageError) {
                logger.e({ "libtorrent4j linkage error - version mismatch" }, e)
                session = null // Ensure session is null on error
                // Don't throw - allow app to continue without torrent functionality
                // User will see error when trying to download
            } catch (e: Exception) {
                logger.e({ "Failed to initialize torrent session" }, e)
                session = null // Ensure session is null on error
                // Don't throw - allow app to continue
            }

            // Only checkpoint when a session is actually live. The ticker lives on
            // sessionScope, so stopSession()'s cancel() tears it down and the next
            // initSession() starts a fresh one.
            if (session != null) {
                startResumeDataCheckpointTicker()
            }
        }

        /**
         * Add torrent from magnet URI
         */
        public fun addTorrent(
            magnetUri: String,
            savePath: String,
            selectedFileIndices: List<Int>? = null,
            topicId: String? = null,
        ): Result<String> {
            val session =
                this.session ?: run {
                    // Try to initialize if not already done
                    try {
                        initSession()
                    } catch (e: Exception) {
                        logger.e({ "Failed to initialize session for addTorrent" }, e)
                    }
                    return@run this.session
                } ?: return Result.failure(
                    IllegalStateException("Session not initialized - libtorrent4j may not be available"),
                )

            return try {
                logger.d {
                    "addTorrent called: magnetUri=${magnetUri.take(
                        100,
                    )}..., savePath=$savePath, topicId=$topicId"
                }

                // Validate magnet URI format
                if (!MagnetUriValidationPolicy.isValidMagnetUri(magnetUri)) {
                    logger.e { "Invalid magnet URI format: $magnetUri" }
                    return Result.failure(
                        IllegalArgumentException("Invalid magnet URI format. Expected magnet:?xt=urn:btih:<hash>"),
                    )
                }

                // Parse magnet URI to get info hash
                val hash =
                    parseMagnetHash(magnetUri)
                        ?: return Result.failure(IllegalArgumentException("Invalid magnet URI: cannot parse info hash"))

                logger.d { "Parsed magnet URI: hash=$hash" }

                // The same torrent removed with its files a moment ago: its cleanup deletes these paths and this hash's
                // rows, so adding it now would lose the new download's files and row.
                if (pendingDeletions[hash]?.isActive == true) {
                    logger.w { "Torrent $hash is still being deleted" }
                    return Result.failure(IllegalStateException("The previous copy of this torrent is still being deleted, try again"))
                }

                // Check if already added
                if (torrents.containsKey(hash)) {
                    logger.w { "Torrent already added: $hash" }
                    return Result.failure(TorrentAlreadyAddedException())
                }

                // Store topicId if provided
                if (topicId != null) {
                    topicIds[hash] = topicId
                }

                magnetDisplayName(magnetUri)?.let { knownNames[hash] = it }

                // Stash the selection for applySelectedFilePriorities() — file
                // priorities need metadata, which a magnet only gets later.
                if (!selectedFileIndices.isNullOrEmpty()) {
                    selectedFileIndicesByHash[hash] = selectedFileIndices.toSet()
                }

                // Create save directory
                val saveDir = File(savePath)
                if (!saveDir.exists()) {
                    val created = saveDir.mkdirs()
                    if (!created && !saveDir.exists()) {
                        logger.e { "Failed to create save directory: $savePath" }
                        return Result.failure(IllegalStateException("Failed to create save directory: $savePath"))
                    }
                }

                // Verify directory is writable
                if (!saveDir.canWrite()) {
                    logger.e { "Save directory is not writable: $savePath" }
                    return Result.failure(IllegalStateException("Save directory is not writable: $savePath"))
                }

                // Verify session is running before adding torrent
                // Note: isRunning() may not be available in all libtorrent4j versions
                try {
                    val isRunning = session.isRunning()
                    if (!isRunning) {
                        logger.e { "Cannot add torrent: session is not running" }
                        return Result.failure(IllegalStateException("Session is not running"))
                    }
                    logger.d { "Session is running: $isRunning" }
                } catch (e: NoClassDefFoundError) {
                    logger.e({ "libtorrent4j classes not available when checking session" }, e)
                    return Result.failure(IllegalStateException("libtorrent4j not available: ${e.message}", e))
                } catch (e: NoSuchMethodError) {
                    // isRunning() not available, assume session is running if no exception
                    logger.d { "isRunning() not available, assuming session is running" }
                } catch (e: LinkageError) {
                    logger.e({ "libtorrent4j linkage error when checking session" }, e)
                    return Result.failure(IllegalStateException("libtorrent4j linkage error: ${e.message}", e))
                }

                // Add torrent - download(String magnetUri, File saveDir, torrent_flags_t flags)
                // Using empty flags (defaults) - SessionManager will handle magnet URI parsing
                // Wrap in try-catch to handle any native exceptions
                try {
                    // Append fallback trackers if magnet has no tracker URLs
                    val effectiveMagnetUri = withFallbackTrackers(magnetUri)

                    logger.d { "Calling session.download() for hash=$hash, savePath=$savePath" }

                    // Create flags - this may fail if libtorrent4j classes are not available
                    val flags =
                        try {
                            org.libtorrent4j.swig.torrent_flags_t()
                        } catch (e: NoClassDefFoundError) {
                            logger.e({ "libtorrent4j classes not available - version mismatch" }, e)
                            return Result.failure(IllegalStateException("libtorrent4j not available: ${e.message}", e))
                        } catch (e: LinkageError) {
                            logger.e({ "libtorrent4j linkage error - version mismatch" }, e)
                            return Result.failure(IllegalStateException("libtorrent4j linkage error: ${e.message}", e))
                        }

                    // Monitor-held native add: cannot race stopSession()'s native delete.
                    val added =
                        nativeAddTorrent { live ->
                            live.download(effectiveMagnetUri, saveDir, flags)
                        }
                    if (!added) {
                        logger.w { "Session stopped while adding torrent $hash — skipping native add" }
                        return Result.failure(IllegalStateException("Session stopped during add"))
                    }
                    // Track as pending until ADD_TORRENT fires, so a concurrent
                    // restoreActiveDownloads() doesn't re-add it via a second path.
                    pendingAdds.add(hash)
                    logger.i {
                        "Successfully called session.download() for hash=$hash. Waiting for ADD_TORRENT alert..."
                    }
                    // Persist a placeholder row immediately so a process death before the
                    // ADD_TORRENT alert cannot lose the download (the alert overwrites it).
                    sessionScope.launch {
                        try {
                            torrentDownloadDao.insertPendingRow(
                                hash = hash,
                                savePath = savePath,
                                topicId = topicId,
                                now = System.currentTimeMillis(),
                            )
                        } catch (e: Exception) {
                            e.rethrowCancellation()
                            logger.e({ "Failed to persist pending torrent row for $hash" }, e)
                        }
                    }
                    // Note: The actual torrent handle will be available in ADD_TORRENT alert
                    // We return the hash now, but the torrent won't be in torrents map until alert fires
                    Result.success(hash)
                } catch (e: NoClassDefFoundError) {
                    logger.e({ "Class not found error while adding torrent: hash=$hash" }, e)
                    Result.failure(IllegalStateException("libtorrent4j not available: ${e.message}", e))
                } catch (e: UnsatisfiedLinkError) {
                    logger.e({ "Native library error while adding torrent: hash=$hash" }, e)
                    Result.failure(IllegalStateException("Native library error: ${e.message}", e))
                } catch (e: NoSuchMethodError) {
                    logger.e({ "Method not found error while adding torrent: hash=$hash" }, e)
                    Result.failure(IllegalStateException("Library version mismatch: ${e.message}", e))
                } catch (e: LinkageError) {
                    logger.e({ "Linkage error while adding torrent: hash=$hash" }, e)
                    Result.failure(IllegalStateException("libtorrent4j linkage error: ${e.message}", e))
                } catch (e: RuntimeException) {
                    // libtorrent4j may throw RuntimeException for various errors
                    logger.e({ "Runtime error while adding torrent: hash=$hash, error=${e.message}" }, e)
                    Result.failure(IllegalStateException("Failed to add torrent: ${e.message}", e))
                }
            } catch (e: NoClassDefFoundError) {
                logger.e({ "Class not found error while adding torrent" }, e)
                Result.failure(IllegalStateException("libtorrent4j not available: ${e.message}", e))
            } catch (e: LinkageError) {
                logger.e({ "Linkage error while adding torrent" }, e)
                Result.failure(IllegalStateException("libtorrent4j linkage error: ${e.message}", e))
            } catch (e: IllegalStateException) {
                logger.e({ "Illegal state while adding torrent" }, e)
                Result.failure(e)
            } catch (e: IllegalArgumentException) {
                logger.e({ "Invalid argument while adding torrent" }, e)
                Result.failure(e)
            } catch (e: Exception) {
                logger.e({ "Unexpected error while adding torrent" }, e)
                Result.failure(e)
            }
        }

        /**
         * Remove torrent
         */
        @Synchronized
        public fun removeTorrent(
            hash: String,
            deleteFiles: Boolean = false,
        ) {
            val handle = torrents[hash]
            if (handle == null) {
                // Not in the live session (finished + session stopped, or app restarted):
                // the DB row is the only record of where the payload lives.
                if (deleteFiles) removeStoredTorrent(hash)
                return
            }

            try {
                // Capture the save path and per-file paths BEFORE removing: after
                // session.remove(handle) the handle is invalid and its accessors throw.
                var savePath: String? = null
                var torrentFilePaths: List<String> = emptyList()
                if (deleteFiles) {
                    savePath = runCatching { handle.savePath() }.getOrNull()
                    val storage = runCatching { handle.torrentFile()?.files() }.getOrNull()
                    if (storage != null) {
                        torrentFilePaths =
                            (0 until storage.numFiles())
                                .filterNot { storage.padFileAt(it) }
                                .mapNotNull { index -> runCatching { storage.filePath(index) }.getOrNull() }
                    }
                }

                // Remove natively first: if that throws, the handle stays in the map so
                // stopSession() can still request its resume data and session.stop() cleans it up.
                session?.remove(handle)

                torrents.remove(hash)
                topicIds.remove(hash)
                knownNames.remove(hash)
                pendingAdds.remove(hash)
                selectedFileIndicesByHash.remove(hash)
                resumeDataRetriesInFlight.remove(hash)
                // Publish the list without it before its row is deleted: the DB sync skips torrents
                // missing from the list, so a sync that raced this removal cannot re-insert the row.
                updateDownloads()

                // Persist the terminal state so restoreActiveDownloads() on the next
                // start doesn't silently re-add this torrent:
                //  - deleteFiles=true  -> the torrent is gone, delete the row (+resume).
                //  - deleteFiles=false -> stopped, keep files/history, mark STOPPED.
                // Uses statePersistenceScope: it survives stopSession()/shutdown(), which
                // cancels sessionScope (e.g. deleteAllTorrents() -> stopDownloadService()).
                // Files are deleted here, on IO and outside the session lock: callers run on Main
                // (delete download, delete all) and hundreds of files froze the UI while every other
                // session call (pause/resume receiver, trim memory, alerts) waited on the lock.
                val filesRoot = savePath
                val cleanup =
                    statePersistenceScope.launch {
                        if (deleteFiles && filesRoot != null) {
                            // NEVER delete the save root itself — it is shared by all torrents
                            // (deleting it would wipe every other download in the directory).
                            runCatching { deleteTorrentFiles(filesRoot, torrentFilePaths) }
                                .onFailure { logger.w({ "Failed to delete files for $hash" }, it) }
                        }
                        try {
                            if (deleteFiles) {
                                torrentResumeDao.deleteTorrent(torrentDownloadDao, hash)
                            } else {
                                torrentDownloadDao.updateState(hash, TorrentState.STOPPED)
                            }
                        } catch (e: Exception) {
                            e.rethrowCancellation()
                            logger.w({ "Failed to persist terminal state for $hash" }, e)
                        }
                    }
                if (deleteFiles) {
                    pendingDeletions[hash] = cleanup
                    cleanup.invokeOnCompletion { pendingDeletions.remove(hash, cleanup) }
                }

                logger.i { "Removed torrent: $hash (deleteFiles=$deleteFiles)" }
            } catch (e: Exception) {
                logger.e({ "Failed to remove torrent" }, e)
            }
        }

        private fun removeStoredTorrent(hash: String) {
            statePersistenceScope.launch {
                try {
                    val row = torrentDownloadDao.getByHash(hash)
                    if (row != null) deleteTorrentFiles(row.savePath, row.files.map { it.path })
                    torrentResumeDao.deleteTorrent(torrentDownloadDao, hash)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.w({ "Failed to delete stored torrent $hash" }, e)
                }
            }
        }

        /**
         * Deletes only this torrent's files from disk.
         *
         * The save root is shared by all torrents and is NEVER deleted: with known file
         * paths only the leaf files are removed (plus now-empty parent directories up
         * to, but never including, the root). Without metadata nothing was written yet,
         * and the name is whatever the magnet link claims (it could be another book's
         * folder), so nothing is deleted. Every resolved path is guarded against escape
         * (symlinks, "..", absolute paths) — it must resolve strictly under the root.
         */
        private fun deleteTorrentFiles(
            savePath: String,
            filePaths: List<String>,
        ) {
            val root =
                runCatching { File(savePath).canonicalFile }.getOrNull()
                    ?: run {
                        logger.w { "Cannot resolve save root for file deletion: $savePath" }
                        return
                    }
            val rootPrefix = root.path + File.separator
            val fs = FileSystem.SYSTEM

            if (filePaths.isNotEmpty()) {
                for (path in filePaths) {
                    val raw = File(path)
                    val file = if (raw.isAbsolute) raw else File(root, path)
                    // canonicalFile resolves ".." and symlinks, so a torrent with
                    // crafted paths cannot make us delete outside the save root.
                    val resolved = runCatching { file.canonicalFile }.getOrNull() ?: continue
                    if (!resolved.path.startsWith(rootPrefix)) continue

                    try {
                        // okio: throws on failure, symlink-safe.
                        fs.delete(resolved.toOkioPath(), mustExist = false)
                        // Clean up now-empty parent dirs up to (never including) the root.
                        var dir = resolved.parentFile
                        while (dir != null && dir != root && dir.path.startsWith(rootPrefix)) {
                            if (!dir.delete()) break // not empty (or IO error) — stop climbing
                            dir = dir.parentFile
                        }
                    } catch (e: Exception) {
                        logger.w({ "Failed to delete torrent file ${resolved.path}" }, e)
                    }
                }
            }

            // The per-topic folder JaBook creates under JabookAudio ("<topicId>_<title>") is this
            // torrent's own; once empty it was left behind. delete() is a no-op on a non-empty dir,
            // and only that wrapper (never a user-chosen root) is eligible.
            if (root.parentFile?.name == "JabookAudio" && root.list()?.isEmpty() == true) {
                root.delete()
            }
        }

        /** Re-reads ACCESS_LOCAL_NETWORK (Android 17+) and turns port mapping and local discovery on or off. */
        @Synchronized
        public fun refreshLocalNetworkAccess() {
            val current = session ?: return
            try {
                current.applySettings(SettingsPack().localNetworkAccess(LocalNetworkAccess.isGranted(context)))
            } catch (e: Exception) {
                logger.w({ "Failed to apply local network access" }, e)
            }
        }

        // Without LAN access these only fail (EPERM / timeouts) on every retry, so they are off until it is granted.
        private fun SettingsPack.localNetworkAccess(allowed: Boolean): SettingsPack =
            apply {
                setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), allowed)
                setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), allowed)
                setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), allowed)
            }

        /** Session-wide upload cap (0 = unlimited), applied to the running session at once. */
        @Synchronized
        public fun setUploadRateLimit(bytesPerSecond: Int) {
            val current = session ?: return
            try {
                current.applySettings(SettingsPack().uploadRateLimit(bytesPerSecond))
            } catch (e: Exception) {
                logger.w({ "Failed to set the upload limit" }, e)
            }
        }

        /**
         * Pause torrent
         */
        @Synchronized
        public fun pauseTorrent(hash: String) {
            val handle = torrents[hash] ?: return

            try {
                handle.pauseManually()
                // Request resume data: pause alone never persists progress, so a process
                // death after pause (or FGS timeout) would lose all pieces since the last
                // stop. need_save_resume is auto-set by libtorrent on state change.
                runCatching { handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT) }
                updateDownloads()
                logger.i { "Paused torrent: $hash" }
            } catch (e: Exception) {
                logger.e({ "Failed to pause torrent" }, e)
            }
        }

        /**
         * Resume torrent
         */
        @Synchronized
        public fun resumeTorrent(hash: String) {
            val handle = torrents[hash] ?: return

            try {
                handle.resumeManaged()
                updateDownloads()
                logger.i { "Resumed torrent: $hash" }
            } catch (e: Exception) {
                logger.e({ "Failed to resume torrent" }, e)
            }
        }

        /**
         * Enable sequential download for streaming
         */
        public fun setSequentialDownload(
            hash: String,
            enabled: Boolean,
        ) {
            val handle = torrents[hash] ?: return

            try {
                // setFlags(flags, mask) - use TorrentFlags
                val flags =
                    if (enabled) {
                        org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD
                    } else {
                        org.libtorrent4j.swig
                            .torrent_flags_t()
                    }
                val mask = org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD
                handle.setFlags(flags, mask)
                logger.i { "Set sequential download for $hash: $enabled" }
            } catch (e: Exception) {
                logger.e({ "Failed to set sequential download" }, e)
            }
        }

        /**
         * Pause all torrents
         */
        @Synchronized
        public fun pauseAll() {
            torrents.values.toList().forEach {
                it.pauseManually()
                runCatching { it.saveResumeData(TorrentHandle.SAVE_INFO_DICT) }
            }
            updateDownloads()
        }

        /**
         * Resume all torrents
         */
        @Synchronized
        public fun resumeAll() {
            torrents.values.toList().forEach { it.resumeManaged() }
            updateDownloads()
        }

        /**
         * Pauses libtorrent's native session and snapshots its session state when Android
         * reports critical memory pressure. This is deliberately session-level: pausing
         * individual handles leaves native networking and DHT buffers allocated.
         *
         * The operation is synchronized with other lifecycle work so a trim callback cannot
         * race session shutdown or a second trim callback.
         */
        @Synchronized
        public fun saveStateForMemoryPressure() {
            val activeSession = session ?: return

            try {
                // No SessionManager.pause(): nothing resumes the session, so every download stood still until the
                // app was restarted.
                val state = activeSession.saveState()
                statePersistenceScope.launch {
                    persistSessionState(state)
                }
                logger.w { "Saved native torrent session state after critical memory pressure" }
            } catch (e: Exception) {
                logger.e({ "Failed to guard torrent session after critical memory pressure" }, e)
            }
        }

        /**
         * Get current download info
         */
        public fun getDownload(hash: String): TorrentDownload? = _downloadsFlow.value[hash]

        /**
         * Stop session and cleanup.
         *
         * Requests resume data for all active torrents before stopping so that
         * downloads can be resumed on next session start without re-downloading
         * already-completed pieces.
         *
         * Structured as three phases: the up-to-5s wait for SaveResumeDataAlerts
         * happens OUTSIDE the class monitor — holding it for the full wait would
         * block main-thread callers of sibling synchronized methods
         * (pause/resume/pauseAll from TorrentActionReceiver) and risk an ANR.
         *
         * Phase 3 also runs `SessionManager.stop()` OUTSIDE the class monitor:
         * vendored SessionManager.stop() nulls its session, sleeps ~750ms, then
         * joins the alert loop WITHOUT a timeout, and the alert handlers call the
         * @Synchronized updateDownloads() — holding our monitor across stop()
         * would circular-wait on the joined alert thread (deadlock/ANR).
         *
         * LOCKING CONTRACT: the class monitor is the only guard against native
         * use-after-free. SessionManager.stop() deletes the native session via
         * s.delete(), while download()/swig() read its session field with no
         * internal lock — so EVERY native session call on the add path must go
         * through [nativeAddTorrent] (monitor-held), and this method must null
         * `session` under the monitor BEFORE releasing it, so a native add can
         * never observe a non-null dying session.
         */
        public fun stopSession() {
            // Phase 1 (short, under lock): request resume data for all active handles.
            // saveResumeData is async — alerts arrive via the alert queue.
            val latch =
                synchronized(this) {
                    val handles = torrents.values.filter { it.isValid }
                    if (handles.isEmpty()) {
                        null
                    } else {
                        val newLatch = CountDownLatch(handles.size)
                        pendingResumeDataLatch = newLatch
                        pendingResumeHashes = ConcurrentHashMap.newKeySet<String>().apply { handles.forEach { add(it.infoHash().toHex()) } }
                        handles.forEach { handle ->
                            try {
                                // FLUSH_DISK_CACHE: process may die right after stop — unflushed
                                // pieces must not sit in the page cache when the BLOB claims them done.
                                handle.saveResumeData(
                                    TorrentHandle.SAVE_INFO_DICT.or_(
                                        TorrentHandle.FLUSH_DISK_CACHE,
                                    ),
                                )
                            } catch (e: Exception) {
                                releaseStopWait(handle.infoHash().toHex())
                                logger.w {
                                    "Could not request resume data for ${handle.infoHash().toHex()}: ${e.message}"
                                }
                            }
                        }
                        newLatch
                    }
                }

            // Phase 2 (no lock): wait up to 5 seconds for all SaveResumeDataAlerts
            // to arrive. The alert thread counts the latch down without needing the
            // monitor, and other session operations stay responsive meanwhile.
            if (latch != null && !latch.await(5, TimeUnit.SECONDS)) {
                logger.w { "Timeout waiting for save resume data alerts (${latch.count} remaining)" }
            }

            // Phase 3a (short, under lock): snapshot session state, capture the
            // local session ref and null the field + cancel scope. The monitor is
            // released BEFORE the (potentially multi-second) native stop below so
            // the joined alert thread can still acquire it via updateDownloads().
            val dyingSession: SessionManager? =
                synchronized(this) {
                    try {
                        // Save session-level state (DHT routing table, peer lists) BEFORE stopping
                        // so the next start boots with a warm DHT — libtorrent4j best practice.
                        // Written on statePersistenceScope, which stopSession() does NOT cancel.
                        try {
                            val state = session?.saveState()
                            if (state != null) {
                                statePersistenceScope.launch {
                                    persistSessionState(state)
                                }
                                logger.i { "Saved torrent session state (${state.size} bytes)" }
                            }
                        } catch (e: Exception) {
                            logger.w({ "Failed to save session state on shutdown" }, e)
                        }

                        torrents.clear()
                        // Drop the last live snapshot too (TorrentManager.shutdown persisted it):
                        // the UI merges it over DB rows, so a stale entry kept deleted torrents
                        // on screen and could be re-saved by the next session's first sync.
                        _downloadsFlow.value = emptyMap()
                        val captured = session
                        // Null under the monitor BEFORE releasing it: pairs with
                        // nativeAddTorrent() so no native add can start after this
                        // point (the native delete happens in stop() below).
                        session = null
                        sessionScope.cancel()
                        logger.i { "Session stopped" }
                        captured
                    } catch (e: Exception) {
                        logger.e({ "Error stopping session" }, e)
                        null
                    } finally {
                        pendingResumeDataLatch = null
                        pendingResumeHashes = null
                    }
                }

            // Phase 3b (no lock): stop() sleeps ~750ms and joins the alert loop
            // without a timeout; the alert handlers need the class monitor, so
            // this MUST stay outside it (see LOCKING CONTRACT above).
            try {
                dyingSession?.stop()
            } catch (e: Exception) {
                logger.e({ "Error stopping native session" }, e)
            }
        }

        /**
         * Runs a raw native session add under the class monitor.
         *
         * libtorrent4j's SessionManager.download()/swig() read its session field
         * with no internal lock, so a call that passes a null-check just before
         * stopSession() nulls the field can execute JNI after SessionManager.stop()
         * has run s.delete() — a native use-after-free (SIGSEGV). Holding the class
         * monitor across the field read + add call, paired with stopSession()'s
         * monitor-held field-nulling, closes that window: either the add completes
         * before the field is nulled, or it observes null and is skipped.
         *
         * ALL native session calls on the add path must go through this wrapper —
         * both [addTorrent] and [restoreActiveDownloads] do.
         *
         * @return false if the session was already torn down (add skipped).
         */
        @Synchronized
        private fun nativeAddTorrent(add: (SessionManager) -> Unit): Boolean {
            val live = session ?: return false
            add(live)
            return true
        }

        @Synchronized
        private fun persistSessionState(state: ByteArray) {
            try {
                val stateDirectory = File(context.filesDir, SESSION_STATE_DIRECTORY)
                if (!stateDirectory.exists() && !stateDirectory.mkdirs()) {
                    logger.w { "Unable to create torrent session state directory" }
                    return
                }

                val stateFile = File(stateDirectory, SESSION_STATE_FILE)
                AtomicFileWriter.writeAtomically(stateFile) { output ->
                    output.write(state)
                    state.size.toLong()
                }
            } catch (e: Exception) {
                logger.e({ "Failed to persist torrent session state" }, e)
            }
        }

        private fun createSessionParams(settings: SettingsPack): SessionParams {
            val stateFile = File(File(context.filesDir, SESSION_STATE_DIRECTORY), SESSION_STATE_FILE)
            if (!stateFile.exists()) return SessionParams(settings)

            return try {
                SessionParams(stateFile.readBytes()).apply {
                    // Current application limits take precedence over an older snapshot.
                    setSettings(settings)
                }
            } catch (e: Exception) {
                logger.w { "Ignoring invalid persisted torrent session state: ${e.message}" }
                stateFile.delete()
                SessionParams(settings)
            }
        }

        /**
         * Restores non-completed downloads from the database after a fresh session init.
         *
         * Downloads with persisted resume data are re-added using that data so libtorrent
         * can skip already-downloaded pieces. Downloads without resume data fall back to
         * re-adding via their magnet URI (they restart from scratch).
         */
        public fun restoreActiveDownloads() {
            sessionScope.launch {
                try {
                    val active = torrentDownloadDao.getActiveDownloads()
                    if (active.isEmpty()) return@launch
                    logger.i { "Restoring ${active.size} active torrent downloads" }
                    // Resume BLOBs are read in a single query (not on the list path).
                    val resumeDataByHash = torrentResumeDao.getAllResumeData().associate { it.hash to it.resumeData }
                    active.forEach { row ->
                        try {
                            if (torrents.containsKey(row.hash) || pendingAdds.contains(row.hash)) return@forEach
                            if (row.pauseReason == PauseReason.USER_PAUSED) restoreAsPaused.add(row.hash)
                            if (row.name != row.hash) knownNames[row.hash] = row.name
                            val resumeBytes = resumeDataByHash[row.hash]
                            if (resumeBytes != null) {
                                val byteVector = Vectors.bytes2byte_vector(resumeBytes)
                                val errorCode = error_code()
                                val swigParams = libtorrent.read_resume_data_ex(byteVector, errorCode)
                                if (errorCode.failed()) {
                                    logger.w { "Resume data rejected for ${row.hash}: ${errorCode.message()}" }
                                    return@forEach
                                }
                                val params =
                                    AddTorrentParams(swigParams).apply {
                                        setSavePath(row.savePath)
                                    }
                                // Monitor-held native add: cannot race stopSession()'s native delete.
                                if (!nativeAddTorrent { live ->
                                        live.swig().async_add_torrent(params.swig())
                                    }
                                ) {
                                    logger.w { "Session stopped while restoring ${row.hash} — skipping" }
                                    return@forEach
                                }
                                logger.d { "Restored torrent with resume data: ${row.hash}" }
                            } else {
                                // Restore path has no stored magnet URI (entity keeps hash only),
                                // so reuse the same fallback trackers as the add path — a bare
                                // hash restores DHT-only and stalls where DHT is blocked.
                                val magnetUri = withFallbackTrackers("magnet:?xt=urn:btih:" + row.hash)
                                val params = AddTorrentParams.parseMagnetUri(magnetUri)
                                params.setSavePath(row.savePath)
                                // Monitor-held native add: cannot race stopSession()'s native delete.
                                if (!nativeAddTorrent { live ->
                                        live.swig().async_add_torrent(params.swig())
                                    }
                                ) {
                                    logger.w { "Session stopped while restoring ${row.hash} — skipping" }
                                    return@forEach
                                }
                                logger.d { "Restored torrent via magnet URI fallback: ${row.hash}" }
                            }
                        } catch (e: Exception) {
                            e.rethrowCancellation()
                            logger.e({ "Failed to restore torrent ${row.hash}" }, e)
                        }
                    }
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    logger.e({ "Failed to restore active downloads" }, e)
                }
            }
        }

        // Alert handlers

        private fun handleSaveResumeData(alert: SaveResumeDataAlert) {
            try {
                val handle = alert.handle()
                if (!handle.isValid) return
                val hash = handle.infoHash().toHex()
                // A successful save resets the retry guard so a later failure can retry again.
                resumeDataRetriesInFlight.remove(hash)
                val resumeBytes = AddTorrentParams.writeResumeDataBuf(alert.params())
                // Write on statePersistenceScope: it is NEVER cancelled (not even by
                // stopSession()), so the BLOB always lands — while the libtorrent alert
                // thread stays responsive instead of blocking on the DB write.
                // The stop wait is released only after the BLOB is in the DB: the process may die right after stop.
                statePersistenceScope.launch {
                    try {
                        torrentResumeDao.updateResumeData(hash, resumeBytes)
                        logger.d { "Resume data saved for $hash (${resumeBytes.size} bytes)" }
                    } catch (e: Exception) {
                        logger.e({ "Failed to persist resume data for $hash" }, e)
                    } finally {
                        releaseStopWait(hash)
                    }
                }
            } catch (e: Exception) {
                logger.e({ "Error handling SaveResumeDataAlert" }, e)
                runCatching { releaseStopWait(alert.handle().infoHash().toHex()) }
            }
        }

        /**
         * Periodically checkpoints resume data for active torrents.
         *
         * Event-driven saves alone leave an unbounded crash window — a process death
         * between events loses every piece since the last save. [TorrentHandle.ONLY_IF_MODIFIED]
         * keeps the ticker cheap: libtorrent skips handles that have nothing new to save.
         * Cancelled implicitly when stopSession() cancels sessionScope.
         */
        private fun startResumeDataCheckpointTicker() {
            sessionScope.launch {
                while (isActive) {
                    delay(RESUME_CHECKPOINT_INTERVAL_MS)
                    // Skip early: no torrents means no alert churn and no wake-ups.
                    if (torrents.isEmpty()) continue
                    for (handle in torrents.values) {
                        try {
                            // force: map handles cache their add-time status (see TorrentStateBuilder)
                            val state = handle.status(true).state()
                            if (
                                state == TorrentStatus.State.DOWNLOADING ||
                                state == TorrentStatus.State.SEEDING
                            ) {
                                handle.saveResumeData(
                                    TorrentHandle.SAVE_INFO_DICT.or_(TorrentHandle.ONLY_IF_MODIFIED),
                                )
                            }
                        } catch (e: Exception) {
                            // One bad handle must not starve the others' checkpoints.
                            logger.w({ "Periodic resume checkpoint failed" }, e)
                        }
                    }
                }
            }
        }

        /**
         * Applies the file selection stashed by addTorrent() once metadata is available:
         * unselected files get [Priority.IGNORE] so their data is never downloaded.
         * A null/empty selection means "download everything" — the historical default.
         */
        private fun applySelectedFilePriorities(
            hash: String,
            handle: TorrentHandle,
            numFiles: Int,
        ) {
            val selected = selectedFileIndicesByHash.remove(hash) ?: return
            if (selected.isEmpty()) return
            try {
                val priorities =
                    Array(numFiles) { index ->
                        if (index in selected) Priority.DEFAULT else Priority.IGNORE
                    }
                handle.prioritizeFiles(priorities)
                logger.i { "Applied file selection for $hash: ${selected.size}/$numFiles files" }
            } catch (e: Exception) {
                // Priority API failure must not abort the download — fall back to
                // the default "download everything" behavior.
                logger.w({ "Failed to apply file selection for $hash, downloading all files" }, e)
            }
        }

        /**
         * SaveResumeData failure path.
         *
         * Mirrors handleSaveResumeData's latch handling — a stuck latch makes
         * stopSession() wait its full 5s timeout. One retry after 5s bounds transient
         * failures (disk flush timing); if it fails too, the row is marked ERROR so
         * the next restore re-checks files instead of trusting a stale resume BLOB.
         */
        private fun handleSaveResumeDataFailed(alert: SaveResumeDataFailedAlert) {
            try {
                val handle = alert.handle()
                if (!handle.isValid) return
                val hash = handle.infoHash().toHex()
                // Release the stop wait on every failure path: the retry below
                // runs on statePersistenceScope, which survives stopSession().
                releaseStopWait(hash)

                // ONLY_IF_MODIFIED saves answer "not modified" through this alert when nothing changed (an idle
                // seeding book). The stored BLOB is current; treating it as a failure marked finished books ERROR,
                // so after a reboot they showed an error until tapped.
                if (alert.error().value ==
                    org.libtorrent4j.swig.libtorrent_errors.resume_data_not_modified
                        .swigValue()
                ) {
                    resumeDataRetriesInFlight.remove(hash)
                    return
                }

                val firstFailure = resumeDataRetriesInFlight.add(hash)
                if (!firstFailure) {
                    // This failure came from the retry itself — no more retries,
                    // surface the problem instead of silently looping.
                    logger.e { "Resume data retry failed for $hash — marking ERROR" }
                    persistTorrentErrorState(hash)
                    return
                }

                logger.w { "Save resume data failed for $hash — retrying once" }
                statePersistenceScope.launch {
                    delay(RESUME_DATA_RETRY_DELAY_MS)
                    // Re-fetch the handle: the captured one may be stale after the delay.
                    val retryHandle = torrents[hash]
                    if (retryHandle == null) {
                        // Torrent gone; its terminal state was already persisted elsewhere.
                        resumeDataRetriesInFlight.remove(hash)
                        return@launch
                    }
                    val requested =
                        runCatching {
                            retryHandle.saveResumeData(TorrentHandle.SAVE_INFO_DICT.or_(TorrentHandle.ONLY_IF_MODIFIED))
                        }
                    if (requested.isFailure) {
                        // The retry request itself threw — no alert will follow, fail now.
                        resumeDataRetriesInFlight.remove(hash)
                        logger.e({ "Resume data retry request failed for $hash — marking ERROR" }, requested.exceptionOrNull())
                        persistTorrentErrorState(hash)
                    }
                    // On a successful request the outcome arrives as an alert: success
                    // clears the retry flag in handleSaveResumeData, failure re-enters
                    // this handler and marks ERROR.
                }
            } catch (e: Exception) {
                logger.e({ "Error handling SaveResumeDataFailedAlert" }, e)
                runCatching { releaseStopWait(alert.handle().infoHash().toHex()) }
            }
        }

        /**
         * Persists ERROR for a hash on the un-cancellable persistence scope, so
         * restoreActiveDownloads() re-checks the torrent next session.
         */
        private fun persistTorrentErrorState(hash: String) {
            statePersistenceScope.launch {
                try {
                    torrentDownloadDao.updateState(hash, TorrentState.ERROR)
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    logger.w({ "Failed to persist ERROR state for $hash" }, e)
                }
            }
        }

        private fun handleAddTorrent(alert: AddTorrentAlert) {
            try {
                val handle = alert.handle()
                if (!handle.isValid) {
                    logger.e { "Invalid torrent handle in ADD_TORRENT alert" }
                    return
                }

                val hash = handle.infoHash().toHex()
                val status = handle.status()
                val torrentInfo = handle.torrentFile()

                logger.i {
                    "Torrent added: hash=$hash, " +
                        "name='${torrentInfo?.name() ?: "unknown"}', " +
                        "state=${status.state()}, " +
                        "files=${torrentInfo?.numFiles() ?: 0}, " +
                        "size=${torrentInfo?.totalSize() ?: 0} bytes"
                }

                // alert.handle() points into the alert's memory, freed once the alert is popped:
                // the stored copy later reported invalid (session stopped as "no active downloads")
                // and then SIGSEGV'd inside isValid(). Keep a session-owned handle instead.
                torrents[hash] = session?.find(Sha1Hash.parseHex(hash))?.takeIf { it.isValid } ?: handle
                pendingAdds.remove(hash)

                // Metadata timeout guard: magnet added without metadata must not linger forever.
                if (torrentInfo == null) {
                    sessionScope.launch {
                        // Only time spent running counts: a magnet held for Wi-Fi, queued or paused by the user
                        // cannot get its metadata and must not fail for it.
                        var remainingMs = METADATA_TIMEOUT_MS
                        while (remainingMs > 0) {
                            kotlinx.coroutines.delay(METADATA_CHECK_STEP_MS)
                            val current = torrents[hash] ?: return@launch
                            val paused =
                                runCatching {
                                    current
                                        .getFlags()
                                        .and_(org.libtorrent4j.TorrentFlags.PAUSED)
                                        .non_zero()
                                }.getOrDefault(false)
                            if (!paused) remainingMs -= METADATA_CHECK_STEP_MS
                        }
                        val h = torrents[hash]
                        if (h != null && h.isValid) {
                            val hasMetadata =
                                runCatching { h.torrentFile() != null }.getOrDefault(false)
                            if (!hasMetadata) {
                                logger.w { "Metadata timeout for $hash after ${METADATA_TIMEOUT_MS / 1000}s — failing torrent" }
                                synchronized(this@TorrentSessionManager) {
                                    if (torrents.remove(hash) === h) {
                                        runCatching { session?.remove(h) }
                                    }
                                }
                                // Metadata never arrived, so the stash will never apply — drop it.
                                selectedFileIndicesByHash.remove(hash)
                                statePersistenceScope.launch {
                                    try {
                                        torrentDownloadDao.updateState(hash, TorrentState.ERROR)
                                    } catch (e: Exception) {
                                        e.rethrowCancellation()
                                        logger.w({ "Failed to persist ERROR state for $hash" }, e)
                                    }
                                }
                                updateDownloads()
                            }
                        }
                    }
                }

                // Resume torrent to start downloading (required by libtorrent4j)
                // According to libtorrent4j examples, handle.resume() must be called after adding
                // But we need to be careful - if handle is invalid or session is not running, this will crash
                try {
                    // Double-check handle is still valid before resuming
                    if (handle.isValid) {
                        // Check if session is running (if method available)
                        val sessionRunning =
                            try {
                                session?.isRunning() ?: true
                            } catch (e: NoSuchMethodError) {
                                true // Assume running if method not available
                            }

                        if (restoreAsPaused.contains(hash)) {
                            // The user paused it before the restart. Pausing right away skips the
                            // resume-data check, so the row showed 0% / 0 B; let the check run and
                            // pause in handleStateChanged once it is done.
                            handle.resume()
                        } else if (sessionRunning) {
                            handle.resume()
                            logger.d { "Torrent resumed after add: $hash" }
                        } else {
                            logger.w { "Cannot resume torrent: session is not running" }
                        }
                    } else {
                        logger.w { "Cannot resume torrent: handle is invalid" }
                    }
                } catch (e: UnsatisfiedLinkError) {
                    logger.e({ "Native library error resuming torrent: $hash" }, e)
                } catch (e: NoSuchMethodError) {
                    logger.e({ "Method not found error resuming torrent: $hash" }, e)
                } catch (e: RuntimeException) {
                    logger.e({ "Runtime error resuming torrent: $hash, error=${e.message}" }, e)
                } catch (e: Exception) {
                    logger.e({ "Failed to resume torrent after add: $hash, error=${e.message}" }, e)
                }

                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error in handleAddTorrent: ${e.message}" }, e)
            }
        }

        private fun handleStateChanged(alert: StateChangedAlert) {
            try {
                val handle = alert.handle()
                if (handle.isValid) {
                    val hash = handle.infoHash().toHex()
                    val status = handle.status()
                    val oldState = alert.prevState
                    val newState = status.state()

                    val checking =
                        newState == org.libtorrent4j.TorrentStatus.State.CHECKING_FILES ||
                            newState == org.libtorrent4j.TorrentStatus.State.CHECKING_RESUME_DATA
                    if (!checking && restoreAsPaused.remove(hash)) {
                        handle.pauseManually()
                    }
                    if (oldState != newState) {
                        logger.d {
                            "State changed for $hash: " +
                                "$oldState -> $newState, " +
                                "progress=${(status.progress() * 100).toInt()}%"
                        }
                    }
                }
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling state changed alert" }, e)
            }
        }

        private fun handleTorrentFinished(alert: TorrentFinishedAlert) {
            try {
                val handle = alert.handle()
                if (handle.isValid) {
                    val hash = handle.infoHash().toHex()
                    val status = handle.status()
                    logger.i {
                        "Torrent finished: hash=$hash, " +
                            "downloaded=${status.totalDone()} bytes, " +
                            "uploaded=${status.totalUpload()} bytes, " +
                            "downloadRate=${status.downloadRate()} bytes/s"
                    }
                    // Persist the final resume state so a completed torrent restores
                    // with piece hashes (SEEDING) instead of re-checking from scratch.
                    try {
                        handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
                    } catch (e: Exception) {
                        logger.w({ "Failed to request final resume data for $hash" }, e)
                    }
                    val contentRoot =
                        runCatching { File(handle.savePath(), handle.torrentFile()?.name().orEmpty()) }.getOrNull()
                    indexInMediaStoreThenSync(hash, contentRoot)
                }
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling torrent finished alert" }, e)
            }
        }

        /**
         * The library scanner reads MediaStore, which never learns about files libtorrent writes
         * directly, so finished books stayed invisible (scan found 0). Index them first.
         */
        private fun indexInMediaStoreThenSync(
            torrentHash: String,
            contentRoot: File?,
        ) {
            sessionScope.launch {
                val paths =
                    runCatching {
                        contentRoot
                            ?.takeIf { it.exists() }
                            ?.walkTopDown()
                            ?.filter { it.isFile }
                            ?.map { it.absolutePath }
                            ?.toList()
                    }.getOrNull().orEmpty()
                if (paths.isEmpty()) {
                    scheduleImmediateLibrarySync(torrentHash)
                    return@launch
                }
                val remaining =
                    java.util.concurrent.atomic
                        .AtomicInteger(paths.size)
                android.media.MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    if (remaining.decrementAndGet() == 0) scheduleImmediateLibrarySync(torrentHash)
                }
            }
        }

        private fun scheduleImmediateLibrarySync(torrentHash: String) {
            try {
                val nowMs = System.currentTimeMillis()
                if (
                    !TorrentLibrarySyncTriggerPolicy.shouldTrigger(
                        lastTriggeredAtMs = lastLibrarySyncTriggerAtMs,
                        nowMs = nowMs,
                        cooldownMs = LIBRARY_SYNC_TRIGGER_COOLDOWN_MS,
                    )
                ) {
                    logger.d { "Skip immediate library sync for $torrentHash: cooldown active" }
                    return
                }

                val workRequest =
                    OneTimeWorkRequestBuilder<LibraryScanWorker>()
                        .setConstraints(WorkConstraintsPolicy.libraryScan())
                        .addTag(LibraryScanWorker.WORK_TAG)
                        .addTag("torrent-finished-sync")
                        .build()

                WorkManager.getInstance(context).enqueueUniqueWork(
                    LibraryScanWorker.WORK_NAME,
                    // Not KEEP: a scan already running may have passed this folder, and the book would be missing.
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    workRequest,
                )
                lastLibrarySyncTriggerAtMs = nowMs
                logger.i { "Scheduled immediate library sync after torrent finish: hash=$torrentHash" }
            } catch (e: Exception) {
                logger.e({ "Failed to schedule immediate library sync for hash=$torrentHash" }, e)
            }
        }

        private fun handleTorrentError(alert: TorrentErrorAlert) {
            try {
                val handle = alert.handle()
                if (!handle.isValid) {
                    logger.e { "Torrent error alert with invalid handle" }
                    return
                }

                val hash = handle.infoHash().toHex()
                val error = alert.error()
                val status = handle.status()

                logger.e {
                    "Torrent error for $hash: " +
                        "error='${error.message}', " +
                        "state=${status.state()}, " +
                        "progress=${(status.progress() * 100).toInt()}%, " +
                        "downloadRate=${status.downloadRate()} bytes/s, " +
                        "uploadRate=${status.uploadRate()} bytes/s, " +
                        "numPeers=${status.numPeers()}, " +
                        "numSeeds=${status.numSeeds()}"
                }
                // Persist ERROR so restoreActiveDownloads() doesn't re-add a torrent
                // that can never complete (e.g. disk failure) — same as handleMetadataFailed.
                statePersistenceScope.launch {
                    try {
                        torrentDownloadDao.updateState(hash, TorrentState.ERROR)
                    } catch (e: Exception) {
                        e.rethrowCancellation()
                        logger.w({ "Failed to persist ERROR state for $hash" }, e)
                    }
                }
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling torrent error alert" }, e)
            }
        }

        private fun handleMetadataFailed(alert: MetadataFailedAlert) {
            try {
                val handle = alert.handle()
                if (!handle.isValid) {
                    logger.e { "Metadata failed alert with invalid handle" }
                    return
                }
                val hash = handle.infoHash().toHex()
                val error = runCatching { alert.error.message }.getOrNull()
                logger.e { "Metadata failed for $hash: error='$error'" }
                // Persist ERROR so restoreActiveDownloads() doesn't re-add a magnet that
                // can never fetch metadata (otherwise stuck in DOWNLOADING_METADATA forever
                // with no UI feedback). Same scope pattern as STOPPED terminal state above.
                statePersistenceScope.launch {
                    try {
                        torrentDownloadDao.updateState(hash, TorrentState.ERROR)
                    } catch (e: Exception) {
                        e.rethrowCancellation()
                        logger.w({ "Failed to persist ERROR state for $hash" }, e)
                    }
                }
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling metadata failed alert" }, e)
            }
        }

        private fun handleMetadataReceived(alert: MetadataReceivedAlert) {
            try {
                val handle = alert.handle()
                if (handle.isValid) {
                    val hash = handle.infoHash().toHex()
                    val torrentInfo = handle.torrentFile()
                    if (torrentInfo != null) {
                        logger.i {
                            "Metadata received for $hash: name='${torrentInfo.name()}', files=${torrentInfo.numFiles()}, size=${torrentInfo.totalSize()} bytes"
                        }
                        // Metadata is the first point where the file list exists, so
                        // this is the earliest a stashed file selection can be applied.
                        applySelectedFilePriorities(hash, handle, torrentInfo.numFiles())
                        // Persist metadata into the resume BLOB now: a BLOB written before
                        // metadata arrived (e.g. stopSession path) restores as metadata-less
                        // and re-enters DOWNLOADING_METADATA. saveResumeData is latch-safe;
                        // handleSaveResumeData does the DB write.
                        try {
                            handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
                        } catch (e: Exception) {
                            logger.w({ "Failed to request resume data on metadata for $hash" }, e)
                        }
                    } else {
                        logger.i { "Metadata received for $hash (torrent info not yet available)" }
                    }
                }
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling metadata received alert" }, e)
            }
        }

        private var lastBlockFinishedUpdateTimeMs: Long = 0L
        private var lastPieceFinishedUpdateTimeMs: Long = 0L

        private fun handleBlockFinished(alert: BlockFinishedAlert) {
            val now = System.currentTimeMillis()
            if (now - lastBlockFinishedUpdateTimeMs < 1000L) return
            lastBlockFinishedUpdateTimeMs = now
            updateDownloads()
        }

        private fun handlePieceFinished(alert: PieceFinishedAlert) {
            try {
                val handle = alert.handle()
                if (handle.isValid) {
                    val hash = handle.infoHash().toHex()
                    val progress = (handle.status().progress() * 100).toInt()
                    val pieceIndex = alert.pieceIndex()
                    logger.d { "Piece finished: hash=$hash, piece=$pieceIndex, progress=$progress%" }
                }
                val now = System.currentTimeMillis()
                if (now - lastPieceFinishedUpdateTimeMs < 2000L) return
                lastPieceFinishedUpdateTimeMs = now
                updateDownloads()
            } catch (e: Exception) {
                logger.e({ "Error handling piece finished alert" }, e)
            }
        }

        private fun handleDhtError(alert: DhtErrorAlert) {
            val error = alert.error()
            logger.w { "DHT error: ${error.message}" }
            // DHT errors are usually non-critical, just log them
        }

        private fun handleStateUpdate(alert: StateUpdateAlert) {
            try {
                val message = alert.message()
                logger.d { "State update: $message" }
                // State updates can be frequent, so we don't update downloads on every one
                // The state changed alert will handle that
            } catch (e: Exception) {
                logger.e({ "Error handling state update alert" }, e)
            }
        }

        // Helper methods

        @Synchronized
        private fun updateDownloads() {
            try {
                val downloads =
                    torrents
                        .mapNotNull { (hash, handle) ->
                            try {
                                // Verify handle is still valid before creating download info
                                if (!handle.isValid) {
                                    logger.w { "Handle invalid for torrent $hash, skipping update" }
                                    null
                                } else {
                                    hash to stateBuilder.buildTorrentDownload(hash, handle, topicIds[hash], knownNames[hash])
                                }
                            } catch (e: Exception) {
                                logger.e({ "Failed to create download info for torrent $hash" }, e)
                                null
                            }
                        }.toMap()
                _downloadsFlow.value = downloads
            } catch (e: Exception) {
                logger.e({ "Critical error updating downloads" }, e)
                // Don't clear downloads on error, keep last known state
            }
        }

        /**
         * Prioritize specific file
         */
        public fun prioritizeFile(
            hash: String,
            fileIndex: Int,
            priority: Int,
        ) {
            val handle = torrents[hash] ?: return
            try {
                handle.filePriority(fileIndex, org.libtorrent4j.Priority.fromSwig(priority))
                updateDownloads()
            } catch (e: Exception) {
                logger.e(e) { "Failed to prioritize file" }
            }
        }

        /**
         * Set priorities for multiple files
         */
        public fun setFilePriorities(
            hash: String,
            priorities: List<Int>,
        ) {
            val handle = torrents[hash] ?: return
            val torrentInfo = handle.torrentFile() ?: return
            val numFiles = torrentInfo.numFiles()

            if (priorities.size != numFiles) {
                logger.w { "Priority list size mismatch: ${priorities.size} != $numFiles" }
                return
            }

            try {
                // Priority.fromSwig expects int
                val priorityArray = priorities.map { org.libtorrent4j.Priority.fromSwig(it) }.toTypedArray()
                handle.prioritizeFiles(priorityArray)
                updateDownloads()
            } catch (e: Exception) {
                logger.e(e) { "Failed to set file priorities" }
            }
        }

        /**
         * Check if file is ready for streaming (first chunk downloaded)
         * @param bufferSize bytes to check (default 10MB)
         */
        public fun isFileReadyForStreaming(
            hash: String,
            fileIndex: Int,
            bufferSize: Int = 10 * 1024 * 1024, // 10MB
        ): Boolean {
            val handle = torrents[hash] ?: return false
            val torrentInfo = handle.torrentFile() ?: return false
            val fileStorage = torrentInfo.files() ?: return false

            if (fileIndex < 0 || fileIndex >= fileStorage.numFiles()) return false

            val fileSize = fileStorage.fileSize(fileIndex)
            val checkSize = minOf(fileSize, bufferSize.toLong())

            // If file is very small or fully downloaded, it's ready
            val progress = handle.fileProgress(org.libtorrent4j.swig.file_progress_flags_t())
            val downloadedBytes = if (fileIndex < progress.size) progress[fileIndex] else 0L

            if (downloadedBytes >= fileSize) return true

            // Check specific pieces
            // We need to map file offset to pieces
            val fileOffset = fileStorage.fileOffset(fileIndex)
            val startPiece = torrentInfo.mapFile(fileIndex, 0, 0).piece()
            // We only check the beginning of the file for "start" capability
            val endOffsetInFile = minOf(fileSize, bufferSize.toLong())
            val endPiece = torrentInfo.mapFile(fileIndex, endOffsetInFile, 0).piece()

            // Check if all pieces in range are having pieces
            for (piece in startPiece..endPiece) {
                if (!handle.havePiece(piece)) {
                    return false
                }
            }

            return true
        }

        /**
         * Get exact downloaded bytes for a file
         */
        public fun getDownloadedBytes(
            hash: String,
            fileIndex: Int,
        ): Long {
            val handle = torrents[hash] ?: return 0L
            val progress = handle.fileProgress(org.libtorrent4j.swig.file_progress_flags_t())
            return if (fileIndex < progress.size) progress[fileIndex] else 0L
        }

        private fun parseMagnetHash(magnetUri: String): String? =
            try {
                MagnetUriValidationPolicy.extractInfoHash(magnetUri)
            } catch (e: Exception) {
                logger.e({ "Failed to parse magnet hash from: $magnetUri" }, e)
                null
            }
    }

/**
 * Pause that stays paused. Torrents are added auto-managed, and libtorrent's queue resumes a paused auto-managed
 * torrent whenever it re-evaluates (adding another torrent, a slot freeing up): a user's pause came undone as soon
 * as the next download was added, and the pause applied after a restart was undone right away.
 */
private fun org.libtorrent4j.TorrentHandle.pauseManually() {
    unsetFlags(org.libtorrent4j.TorrentFlags.AUTO_MANAGED)
    pause()
}

/** Back under the queue (it may still wait for a slot), then running. */
private fun org.libtorrent4j.TorrentHandle.resumeManaged() {
    setFlags(org.libtorrent4j.TorrentFlags.AUTO_MANAGED)
    resume()
}

/** The torrent is in the download list already; not an error for the user. */
public class TorrentAlreadyAddedException : IllegalStateException("Torrent already added")
