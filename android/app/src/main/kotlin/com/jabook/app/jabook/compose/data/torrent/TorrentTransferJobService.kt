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

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.utils.loggingCoroutineExceptionHandler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Android 14+ host for torrent downloads: a user-initiated data transfer (UIDT) job instead of
 * the `dataSync` foreground service. The system keeps the CPU awake for it (no app wake lock,
 * not counted as excessive wake locks), it has no 6-hour `dataSync` limit, it waits for a network
 * by itself and shows up in the Task Manager. Older Android and a failed schedule (app not
 * visible) fall back to [TorrentDownloadService].
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
public class TorrentTransferJobService : JobService() {
    @Inject
    public lateinit var torrentManager: TorrentManager

    @Inject
    public lateinit var notificationManager: TorrentNotificationManager

    @Inject
    public lateinit var loggerFactory: LoggerFactory

    private val logger by lazy { loggerFactory.get("TorrentTransferJob") }
    private val notifications by lazy { TorrentNotificationPoster(this, notificationManager) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + loggingCoroutineExceptionHandler("TorrentTransferJob"))
    private var transfer: Job? = null
    private var finished = false
    private var initGeneration: Deferred<Long?>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        logger.i { "Transfer job started" }
        setNotification(
            params,
            TorrentNotificationPoster.NOTIFICATION_ID_HOST,
            notifications.hostNotification(),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        transfer?.cancel()
        finished = false
        // Off Main (initialize() is @Synchronized with a shutdown that can hold the lock for seconds) and detached:
        // a stop during initialization must shut down the generation it produces, not the one before it.
        val init =
            CoroutineScope(Dispatchers.IO + loggingCoroutineExceptionHandler("TorrentTransferInit")).async {
                runCatching { torrentManager.initialize() }.onFailure { logger.e({ "Torrent init failed" }, it) }.getOrNull()
            }
        initGeneration = init
        transfer =
            scope.launch {
                init.await()
                var observedActive = false
                // first {} ends the collection once nothing is left to transfer.
                torrentManager.downloadsFlow.first { downloads ->
                    notifications.update(downloads)
                    val active = downloads.values.any(TorrentDownload::isActive)
                    observedActive = observedActive || active
                    // Network-paused downloads still need the session to resume them when Wi-Fi returns.
                    observedActive && !active && !torrentManager.isWaitingForNetwork(downloads)
                }
                logger.i { "No active downloads, finishing transfer job" }
                finish()
                jobFinished(params, false)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val downloads = torrentManager.downloadsFlow.value
        val reschedule = downloads.values.any(TorrentDownload::isActive) || torrentManager.isWaitingForNetwork(downloads)
        logger.w { "Transfer job stopped by the system: reason=${params.stopReason} reschedule=$reschedule" }
        transfer?.cancel()
        finish()
        return reschedule
    }

    // libtorrent follows interface changes itself; TorrentManager applies the Wi-Fi-only policy.
    override fun onNetworkChanged(params: JobParameters): Unit = Unit

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Saves resume data and stops the session, like [TorrentDownloadService.onDestroy]. */
    private fun finish() {
        // Both the end of the transfer and a cancel (last download removed) can get here.
        if (finished) return
        finished = true
        notifications.cancelAll()
        // This lifecycle's generation: a later initialize() (job restarted) bumps it and the stale shutdown skips.
        val init = initGeneration
        val fallbackGeneration = torrentManager.currentGeneration
        CoroutineScope(Dispatchers.IO + loggingCoroutineExceptionHandler("TorrentTransferShutdown")).launch {
            torrentManager.shutdown(init?.await() ?: fallbackGeneration)
        }
    }

    public companion object {
        private const val JOB_ID = 0x7A_B00C

        /**
         * Schedules the transfer job. False when it cannot run as UIDT here (app not
         * visible, the FGS already hosts downloads) — the caller then uses the FGS.
         */
        public fun schedule(context: Context): Boolean {
            if (TorrentDownloadService.isRunning) return false
            val jobScheduler = context.getSystemService(JobScheduler::class.java) ?: return false
            // Re-scheduling the same id would stop a running transfer.
            if (jobScheduler.getPendingJob(JOB_ID) != null) return true
            val info =
                JobInfo
                    .Builder(JOB_ID, ComponentName(context, TorrentTransferJobService::class.java))
                    .setUserInitiated(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(JobInfo.DEFAULT_INITIAL_BACKOFF_MILLIS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
            return runCatching { jobScheduler.schedule(info) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
        }

        /** Cancels the job (its onStopJob shuts the session down). */
        public fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
