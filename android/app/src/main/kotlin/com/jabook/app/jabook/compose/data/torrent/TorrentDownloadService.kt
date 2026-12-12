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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.ForegroundServiceStartPolicy
import com.jabook.app.jabook.audio.ForegroundStartOutcome
import com.jabook.app.jabook.compose.ComposeMainActivity
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.utils.loggingCoroutineExceptionHandler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private val postedNotificationIds = mutableSetOf<Int>()
    private var shutdownScope: CoroutineScope? = null
    private var shutdownJob: Job? = null

    private val foregroundStartPolicy =
        ForegroundServiceStartPolicy(
            logDebug = { message -> logger.i { message } },
            logWarn = { message, throwable -> logger.e({ message }, throwable) },
        )
    private var currentForegroundServiceType: Int = -1

    override fun onCreate() {
        super.onCreate()
        logger.i { "Service created" }
        startForeground()

        // If the service was destroyed and is immediately recreated, a still-pending
        // async shutdown from the previous onDestroy is neutralized by the manager's
        // generation guard (see onDestroy) — it self-skips on generation mismatch.
        shutdownJob?.cancel()
        shutdownJob = null

        // Off the main thread: initialize() is @Synchronized with a shutdown that can hold the lock for seconds
        // (resume data, alert thread), and starts the native session itself - onCreate blocked input (ANR).
        serviceScope.launch(Dispatchers.IO) {
            // Initialize torrent manager with error handling
            // Wrap in try-catch to prevent crashes from libtorrent4j initialization errors
            try {
                torrentManager.initialize()
            } catch (e: NoSuchMethodError) {
                logger.e({ "libtorrent4j version mismatch - native library incompatible" }, e)
                // Don't crash - allow service to continue without torrent functionality
                // User will see error when trying to download
            } catch (e: NoClassDefFoundError) {
                logger.e({ "libtorrent4j classes not available - version mismatch" }, e)
                // Don't crash - allow service to continue
            } catch (e: UnsatisfiedLinkError) {
                logger.e({ "Failed to load libtorrent4j native library" }, e)
                // Don't crash - allow service to continue
            } catch (e: LinkageError) {
                logger.e({ "libtorrent4j linkage error - version mismatch" }, e)
                // Don't crash - allow service to continue
            } catch (e: Exception) {
                logger.e({ "Failed to initialize TorrentManager" }, e)
                // Don't crash - allow service to continue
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
        logger.i { "Service destroyed" }

        serviceScope.cancel()
        releaseWakeLock()
        cancelPostedNotifications()

        // Run shutdown on a detached scope so it can complete even as the service
        // tears down — torrentManager.shutdown() saves resume data. Capture the
        // generation BEFORE launching: the coroutine may not start until after
        // Android recreated this service and its onCreate re-initialized the
        // manager, so capturing inside the coroutine could falsely match the NEW
        // lifecycle and tear down the fresh session. A generation mismatch makes
        // the stale shutdown skip teardown instead.
        val generation = torrentManager.currentGeneration
        shutdownScope?.cancel()
        shutdownScope =
            CoroutineScope(Dispatchers.IO + loggingCoroutineExceptionHandler("TorrentServiceShutdown"))
        shutdownJob =
            shutdownScope?.launch {
                try {
                    torrentManager.shutdown(generation)
                } catch (e: Exception) {
                    logger.e({ "Torrent shutdown failed" }, e)
                }
            }
    }

    private fun startForeground() {
        createNotificationChannel()

        val notification = createForegroundNotification()
        val hasStreamingWork =
            torrentManager.downloadsFlow.value.values
                .any { it.state == TorrentState.STREAMING }
        val serviceType = TorrentForegroundServiceTypePolicy.resolveType(hasStreamingWork)
        currentForegroundServiceType = serviceType

        val outcome =
            foregroundStartPolicy.startForeground(
                this,
                NOTIFICATION_ID_FOREGROUND,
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

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID_DOWNLOADS,
                getString(R.string.torrent_downloads),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.torrent_downloads_channel_description)
                setShowBadge(false)
            }

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun createForegroundNotification(): Notification {
        val intent =
            Intent(this, ComposeMainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }

        val pendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        return NotificationCompat
            .Builder(this, CHANNEL_ID_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.torrent_service_running))
            .setContentText(getString(R.string.tap_to_manage_downloads))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun observeDownloads() {
        torrentManager.downloadsFlow
            .onEach { downloads ->
                updateNotifications(downloads)

                // Completed and paused entries stay in the manager for history.
                val hasActiveDownloads = downloads.values.any(TorrentDownload::isActive)
                hasObservedActiveDownload = hasObservedActiveDownload || hasActiveDownloads
                if (hasActiveDownloads) {
                    // Renew the 10-minute wake lock window while work remains
                    // (Doze would otherwise stall long downloads mid-FGS).
                    acquireWakeLock()
                }
                // Network-paused downloads still need us: stopping cancels the network
                // observer, and nothing would resume them when Wi-Fi returns.
                if (hasObservedActiveDownload && !hasActiveDownloads && !torrentManager.isWaitingForNetwork(downloads)) {
                    logger.i { "No active downloads, stopping service" }
                    stopSelf()
                }
            }.launchIn(serviceScope)
    }

    private fun updateNotifications(downloads: Map<String, TorrentDownload>) {
        // The last download removed: its ongoing (undismissable) notification and the group summary must go too.
        if (downloads.isEmpty()) {
            cancelPostedNotifications()
            return
        }

        updateForegroundServiceTypeIfNeeded(downloads)

        // Update summary notification
        val summaryNotification =
            notificationManager.createSummaryNotification(
                downloads.values.toList(),
            )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID_SUMMARY, summaryNotification)

        val currentIds = mutableSetOf(NOTIFICATION_ID_SUMMARY)

        // Update individual notifications
        downloads.forEach { (hash, download) ->
            val notification = notificationManager.createProgressNotification(download)
            val id = TorrentNotificationIds.forHash(hash)
            nm.notify(id, notification)
            currentIds.add(id)
        }

        // Cancel notifications for removed/completed torrents
        val staleIds = postedNotificationIds - currentIds
        staleIds.forEach { nm.cancel(it) }
        postedNotificationIds.clear()
        postedNotificationIds.addAll(currentIds)
    }

    private fun cancelPostedNotifications() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        postedNotificationIds.forEach { nm.cancel(it) }
        postedNotificationIds.clear()
    }

    private fun updateForegroundServiceTypeIfNeeded(downloads: Map<String, TorrentDownload>) {
        val hasStreamingWork = downloads.values.any { it.state == TorrentState.STREAMING }
        val serviceType = TorrentForegroundServiceTypePolicy.resolveType(hasStreamingWork)
        if (serviceType == currentForegroundServiceType) return
        currentForegroundServiceType = serviceType

        val outcome =
            foregroundStartPolicy.startForeground(
                this,
                NOTIFICATION_ID_FOREGROUND,
                createForegroundNotification(),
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
        public const val CHANNEL_ID_DOWNLOADS: String = "torrent_downloads"
        private const val NOTIFICATION_ID_FOREGROUND = 1000
        private const val NOTIFICATION_ID_SUMMARY = 1001
    }
}
