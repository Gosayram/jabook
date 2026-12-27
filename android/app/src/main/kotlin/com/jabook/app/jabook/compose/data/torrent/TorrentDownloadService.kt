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

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import com.jabook.app.jabook.audio.ForegroundServiceStartPolicy
import com.jabook.app.jabook.audio.ForegroundStartOutcome
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.utils.loggingCoroutineExceptionHandler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service for torrent downloads
 */
@AndroidEntryPoint
public class TorrentDownloadService : Service() {
    @Inject
    public lateinit var torrentManager: TorrentManager

    @Inject
    public lateinit var notificationManager: TorrentNotificationManager

    @Inject
    public lateinit var loggerFactory: LoggerFactory

    private val logger by lazy { loggerFactory.get("TorrentDownloadService") }
    private val serviceScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main + loggingCoroutineExceptionHandler("TorrentDownloadService"),
        )
    private var wakeLock: PowerManager.WakeLock? = null
    private var hasObservedActiveDownload: Boolean = false
    private val notifications by lazy { TorrentNotificationPoster(this, notificationManager) }
    private var shutdownScope: CoroutineScope? = null
    private var shutdownJob: Job? = null
    private var initGeneration: Deferred<Long?>? = null

    private val foregroundStartPolicy =
        ForegroundServiceStartPolicy(
            logDebug = { message -> logger.i { message } },
            logWarn = { message, throwable -> logger.e({ message }, throwable) },
        )
    private var currentForegroundServiceType: Int = -1

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        logger.i { "Service created" }
        startForeground()

        // If the service was destroyed and is immediately recreated, a still-pending
        // async shutdown from the previous onDestroy is neutralized by the manager's
        // generation guard (see onDestroy) — it self-skips on generation mismatch.
        shutdownJob?.cancel()
        shutdownJob = null

        // Off the main thread: initialize() is @Synchronized with a shutdown that can hold the lock for seconds
        // (resume data, alert thread), and starts the native session itself - onCreate blocked input (ANR).
        // Detached from serviceScope: onDestroy waits for this lifecycle's generation. Captured before the init
        // ran, a stop during initialization shut down a stale generation and left the session running.
        initGeneration =
            CoroutineScope(Dispatchers.IO + loggingCoroutineExceptionHandler("TorrentServiceInit")).async {
                // Initialize torrent manager with error handling
                // Wrap in try-catch to prevent crashes from libtorrent4j initialization errors
                try {
                    torrentManager.initialize()
                } catch (e: NoSuchMethodError) {
                    logger.e({ "libtorrent4j version mismatch - native library incompatible" }, e)
                    // Don't crash - allow service to continue without torrent functionality
                    // User will see error when trying to download
                    null
                } catch (e: NoClassDefFoundError) {
                    logger.e({ "libtorrent4j classes not available - version mismatch" }, e)
                    // Don't crash - allow service to continue
                    null
                } catch (e: UnsatisfiedLinkError) {
                    logger.e({ "Failed to load libtorrent4j native library" }, e)
                    // Don't crash - allow service to continue
                    null
                } catch (e: LinkageError) {
                    logger.e({ "libtorrent4j linkage error - version mismatch" }, e)
                    // Don't crash - allow service to continue
                    null
                } catch (e: Exception) {
                    logger.e({ "Failed to initialize TorrentManager" }, e)
                    // Don't crash - allow service to continue
                    null
                }
            }

        // Observe downloads for notification updates
        observeDownloads()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        logger.i { "onStartCommand: ${intent?.action}" }

        when (intent?.action) {
            ACTION_START -> {
                // Already started in onCreate
            }
            ACTION_STOP -> {
                stopSelf(startId)
            }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        logger.i { "Service destroyed" }

        serviceScope.cancel()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifications.cancelAll()

        // Run shutdown on a detached scope so it can complete even as the service
        // tears down — torrentManager.shutdown() saves resume data. Capture the
        // generation BEFORE launching: the coroutine may not start until after
        // Android recreated this service and its onCreate re-initialized the
        // manager, so capturing inside the coroutine could falsely match the NEW
        // lifecycle and tear down the fresh session. A generation mismatch makes
        // the stale shutdown skip teardown instead.
        // Locals, or the coroutine keeps the destroyed service in memory until the session has stopped.
        val torrentManager = torrentManager
        val logger = logger
        val init = initGeneration
        val fallbackGeneration = torrentManager.currentGeneration
        shutdownScope?.cancel()
        shutdownScope =
            CoroutineScope(Dispatchers.IO + loggingCoroutineExceptionHandler("TorrentServiceShutdown"))
        shutdownJob =
            shutdownScope?.launch {
                try {
                    torrentManager.shutdown(init?.await() ?: fallbackGeneration)
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    logger.e({ "Torrent shutdown failed" }, e)
                }
            }
    }

    private fun startForeground() {
        val notification = notifications.hostNotification()
        val hasStreamingWork =
            torrentManager.downloadsFlow.value.values
                .any { it.state == TorrentState.STREAMING }
        val serviceType = TorrentForegroundServiceTypePolicy.resolveType(hasStreamingWork)
        currentForegroundServiceType = serviceType

        val outcome =
            foregroundStartPolicy.startForeground(
                this,
                TorrentNotificationPoster.NOTIFICATION_ID_HOST,
                notification,
                serviceType,
                "torrent-onCreate",
            )

        if (outcome == ForegroundStartOutcome.SUCCESS) {
            acquireWakeLock()
        } else {
            logger.e { "startForeground() failed with outcome=$outcome; stopping service" }
            stopSelf()
        }
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        logger.w { "Foreground service timed out (type=$fgsType); stopping download service" }
        // ponytail: plain stopSelf() — startId here may be stale if later deliveries bumped it
        stopSelf()
    }

    private fun observeDownloads() {
        torrentManager.downloadsFlow
            .onEach { downloads ->
                if (downloads.isNotEmpty()) updateForegroundServiceTypeIfNeeded(downloads)
                notifications.update(downloads)

                // Completed and paused entries stay in the manager for history.
                val hasActiveDownloads = downloads.values.any(TorrentDownload::isActive)
                hasObservedActiveDownload = hasObservedActiveDownload || hasActiveDownloads
                if (hasActiveDownloads) {
                    // Renew the 10-minute wake lock window while work remains
                    // (Doze would otherwise stall long downloads mid-FGS).
                    acquireWakeLock()
                } else {
                    // Paused, done or waiting for Wi-Fi: nothing needs the CPU awake.
                    releaseWakeLock()
                }
                // Network-paused downloads still need us: stopping cancels the network
                // observer, and nothing would resume them when Wi-Fi returns.
                if (hasObservedActiveDownload && !hasActiveDownloads && !torrentManager.isWaitingForNetwork(downloads)) {
                    logger.i { "No active downloads, stopping service" }
                    stopSelf()
                }
            }.launchIn(serviceScope)
    }

    private fun updateForegroundServiceTypeIfNeeded(downloads: Map<String, TorrentDownload>) {
        val hasStreamingWork = downloads.values.any { it.state == TorrentState.STREAMING }
        val serviceType = TorrentForegroundServiceTypePolicy.resolveType(hasStreamingWork)
        if (serviceType == currentForegroundServiceType) return
        currentForegroundServiceType = serviceType

        val outcome =
            foregroundStartPolicy.startForeground(
                this,
                TorrentNotificationPoster.NOTIFICATION_ID_HOST,
                notifications.hostNotification(),
                serviceType,
                "torrent-updateForegroundType",
            )
        if (outcome != ForegroundStartOutcome.SUCCESS) {
            logger.e { "Failed to update foreground service type outcome=$outcome type=$serviceType; stopping service" }
            stopSelf()
        } else {
            logger.i { "Updated foreground service type to $serviceType (streaming=$hasStreamingWork)" }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock =
                powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "Jabook::TorrentDownload",
                )
        }

        wakeLock?.takeIf { !it.isHeld }?.acquire(10 * 60 * 1000L) // 10 minutes
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    public companion object {
        public const val ACTION_START: String = "org.jabook.ACTION_START_DOWNLOAD_SERVICE"
        public const val ACTION_STOP: String = "org.jabook.ACTION_STOP_DOWNLOAD_SERVICE"

        /** True between onCreate and onDestroy; the UIDT job is not scheduled while the FGS hosts downloads. */
        @Volatile
        public var isRunning: Boolean = false
            private set
    }
}
