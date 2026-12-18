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

package com.jabook.app.jabook.compose.data.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.indexing.ForumIndexer
import com.jabook.app.jabook.compose.data.indexing.IndexingInProgressException
import com.jabook.app.jabook.compose.data.indexing.IndexingProgress
import com.jabook.app.jabook.compose.data.indexing.RemoteIndexSync
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.domain.model.RutorTopic
import com.jabook.app.jabook.compose.domain.repository.AuthRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * WorkManager worker for background forum indexing.
 *
 * Features:
 * - Survives app restarts
 * - Respects network constraints (Wi-Fi only)
 * - Reports progress via WorkManager progress API
 * - Chunked + resumable via ForumIndexer
 */
@HiltWorker
public class IndexingWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val forumIndexer: ForumIndexer,
        private val remoteIndexSync: RemoteIndexSync,
        private val offlineSearchDao: com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao,
        private val authRepository: AuthRepository,
        private val settingsRepository: SettingsRepository,
        private val loggerFactory: LoggerFactory,
    ) : CoroutineWorker(context, params) {
        public companion object {
            private const val TAG = "IndexingWorker"

            /** Retries of a failed first snapshot download (WorkManager backs off between them). */
            private const val SNAPSHOT_RETRIES = 5

            // Work names
            public const val WORK_NAME_PERIODIC: String = "jabook_periodic_indexing"

            /** Tag of the daily background run (see JabookApplication). */
            public const val TAG_PERIODIC: String = "periodic_indexing"

            /** Bump whenever the daily request changes (period, constraints, input, delay) so installs pick it up. */
            public const val PERIODIC_SPEC_VERSION: Int = 2

            /** Replace the scheduled daily run only when its spec changed; otherwise keep it (and any run in progress). */
            public fun periodicPolicy(enqueuedSpecVersion: Int): androidx.work.ExistingPeriodicWorkPolicy =
                if (enqueuedSpecVersion == PERIODIC_SPEC_VERSION) {
                    androidx.work.ExistingPeriodicWorkPolicy.KEEP
                } else {
                    androidx.work.ExistingPeriodicWorkPolicy.UPDATE
                }

            public const val WORK_NAME_ONE_TIME: String = "jabook_one_time_indexing"
            private const val NOTIFICATION_ID: Int = 3_104
            private const val NOTIFICATION_CHANNEL_ID: String = "indexing_work"

            // Progress keys
            public const val KEY_PROGRESS_PERCENT: String = "progress_percent"
            public const val KEY_PROGRESS_MESSAGE: String = "progress_message"
            public const val KEY_PROGRESS_PHASE: String = "progress_phase"
            public const val KEY_PROGRESS_TOPICS: String = "progress_topics"
            public const val KEY_PROGRESS_FORUMS_DONE: String = "progress_forums_done"
            public const val KEY_PROGRESS_FORUMS_TOTAL: String = "progress_forums_total"
            public const val KEY_TOPICS_INDEXED: String = "topics_indexed"
            public const val KEY_FORUM_IDS: String = "forumIds"
            public const val KEY_USE_SELECTED_FORUM_IDS: String = "useSelectedForumIds"

            /** Input flag: only apply the shared snapshot (a few MB), never start the forum crawl. */
            public const val KEY_SNAPSHOT_ONLY: String = "snapshotOnly"
            public const val WORK_NAME_SNAPSHOT: String = "jabook_snapshot_sync"

            /** Output of a snapshot-only run: topics changed, or [SNAPSHOT_UP_TO_DATE] / [SNAPSHOT_FAILED]. */
            public const val KEY_SNAPSHOT_CHANGED: String = "snapshotChanged"

            /** Output of a snapshot-only run: topics removed because their forum was turned off. */
            public const val KEY_SNAPSHOT_REMOVED: String = "snapshotRemoved"
            public const val SNAPSHOT_UP_TO_DATE: Int = -1
            public const val SNAPSHOT_FAILED: Int = -2

            /**
             * Legacy input key: cover preloading was removed. Kept so older
             * pending WorkManager jobs carrying it stay readable; the value
             * is ignored.
             */
            public const val KEY_PRELOAD_COVERS: String = "preloadCovers"

            // Quick indexing depth window in days (0 = All). Absent (-1) → read settings.
            public const val KEY_INDEXING_DAYS_WINDOW: String = "indexingDaysWindow"
            private const val DAYS_WINDOW_ABSENT: Int = -1

            // Structured terminal-state key: set on Result.success() output when the
            // run paused because the RuTracker session expired (never Result.retry —
            // no hammering the login page; cursors are preserved for resume).
            public const val KEY_ERROR_REASON: String = "error_reason"
            public const val ERROR_REASON_AUTH_EXPIRED: String = "auth_expired"

            /**
             * RuTracker forum ids to crawl. Rutor ids ("r11") are dropped: Rutor comes from the shared snapshot only, so
             * a choice of just Rutor crawls nothing (blank). Absent or malformed input falls back to every forum.
             */
            internal fun parseForumIds(input: String?): String {
                val forumIds =
                    input
                        ?.split(',')
                        ?.map(String::trim)
                        ?.filter(String::isNotEmpty)

                if (forumIds.isNullOrEmpty()) return RutrackerApi.AUDIOBOOKS_FORUM_IDS
                val rutracker = forumIds.filterNot(RutorTopic::isRutor)
                return if (rutracker.any { !it.all(Char::isDigit) }) {
                    RutrackerApi.AUDIOBOOKS_FORUM_IDS
                } else {
                    rutracker.joinToString(",")
                }
            }

            /** The forum choice as a set for the snapshot (empty = all forums). */
            internal fun selectedForumSet(stored: String?): Set<String> =
                stored
                    ?.split(',')
                    ?.map(String::trim)
                    ?.filter(String::isNotEmpty)
                    ?.toSet()
                    .orEmpty()

            internal fun resolveForumIds(
                inputForumIds: String?,
                selectedForumIds: String?,
                useSelectedForumIds: Boolean,
            ): String = parseForumIds(if (useSelectedForumIds) selectedForumIds else inputForumIds)

            /**
             * Depth window resolution: explicit input wins, otherwise the persisted
             * setting; never negative (negative input would re-crawl everything).
             */

            /**
             * Only a run the user started shows the ongoing "indexing" notification. The daily refresh and the
             * snapshot fetch run quietly in the background: they popped the notification up for minutes at
             * night on the charger and right after a reboot (an overdue daily run starts as soon as it may).
             */
            internal fun showsForegroundNotification(
                snapshotOnly: Boolean,
                tags: Set<String>,
            ): Boolean = !snapshotOnly && TAG_PERIODIC !in tags

            internal fun resolveDaysWindow(
                inputDaysWindow: Int,
                settingsDaysWindow: Int,
            ): Int = if (inputDaysWindow >= 0) inputDaysWindow else settingsDaysWindow.coerceAtLeast(0)
        }

        private val logger = loggerFactory.get(TAG)

        override suspend fun getForegroundInfo(): ForegroundInfo {
            createNotificationChannel()
            val notification =
                NotificationCompat
                    .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(com.jabook.app.jabook.R.drawable.ic_notification_logo)
                    .setContentTitle(applicationContext.getString(com.jabook.app.jabook.R.string.indexingNotificationTitle))
                    .setContentText(applicationContext.getString(com.jabook.app.jabook.R.string.indexingNotificationBody))
                    .setOngoing(true)
                    .build()
            return ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }

        override suspend fun doWork(): Result =
            withContext(Dispatchers.IO) {
                logger.i { "Starting indexing worker (attempt=$runAttemptCount)" }
                com.jabook.app.jabook.crash.CrashBreadcrumbs
                    .add("WORK indexing start attempt=$runAttemptCount")

                var errorOccurred = false
                var authExpired = false
                val progressMutex = Mutex()
                val showsNotification = showsForegroundNotification(inputData.getBoolean(KEY_SNAPSHOT_ONLY, false), tags)

                try {
                    try {
                        if (showsNotification) setForeground(getForegroundInfo())
                    } catch (e: Throwable) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        // Android 12+ FGS start may be denied (or an OEM throws another
                        // runtime/security variant). Degrade to background rather than crash.
                        logger.w { "FGS start not allowed for indexing worker: ${e.message}" }
                    }
                    val useSelectedForumIds = inputData.getBoolean(KEY_USE_SELECTED_FORUM_IDS, false)
                    val selectedForumIds =
                        if (useSelectedForumIds) {
                            try {
                                settingsRepository.userPreferences.first().selectedForumIds
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logger.w { "Could not read selected forums; indexing all forums: ${e.message}" }
                                null
                            }
                        } else {
                            null
                        }
                    val forumIds =
                        resolveForumIds(
                            inputForumIds = inputData.getString(KEY_FORUM_IDS),
                            selectedForumIds = selectedForumIds,
                            useSelectedForumIds = useSelectedForumIds,
                        )
                    if (inputData.getBoolean(KEY_PRELOAD_COVERS, false)) {
                        logger.d { "Legacy preloadCovers input present; cover preloading was removed — ignored" }
                    }
                    val inputDaysWindow = inputData.getInt(KEY_INDEXING_DAYS_WINDOW, DAYS_WINDOW_ABSENT)
                    val settingsDaysWindow =
                        if (inputDaysWindow == DAYS_WINDOW_ABSENT) {
                            try {
                                settingsRepository.userPreferences.first().indexingDaysWindow
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logger.w { "Could not read days window; using 0 (All): ${e.message}" }
                                0
                            }
                        } else {
                            0 // input wins; unused
                        }
                    val daysWindow = resolveDaysWindow(inputDaysWindow, settingsDaysWindow)

                    // Daily snapshot first (no login needed): drops vanished topics and refreshes
                    // seeders; the crawl below only fills what the snapshot can't (titles of new topics).
                    var snapshotFailed = false
                    val snapshotApplied =
                        try {
                            remoteIndexSync.sync(
                                selectedForumSet(
                                    runCatching { settingsRepository.userPreferences.first().selectedForumIds }.getOrNull(),
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logger.w { "Remote snapshot sync skipped: ${e.javaClass.simpleName}: ${e.message}" }
                            snapshotFailed = true
                            null
                        }

                    if (inputData.getBoolean(KEY_SNAPSHOT_ONLY, false)) {
                        // A failed download (timeout on a slow first run) with nothing indexed yet must be retried:
                        // reporting success left a fresh install without search until the next daily run.
                        if (snapshotApplied == null && runAttemptCount < SNAPSHOT_RETRIES && offlineSearchDao.getTopicCount() == 0) {
                            logger.w { "Snapshot download failed with an empty index, retrying (attempt=$runAttemptCount)" }
                            return@withContext Result.retry()
                        }
                        logger.i { "Snapshot-only run done ($snapshotApplied)" }
                        val outcome =
                            when {
                                snapshotApplied != null -> snapshotApplied.changed
                                snapshotFailed -> SNAPSHOT_FAILED
                                else -> SNAPSHOT_UP_TO_DATE
                            }
                        return@withContext Result.success(
                            workDataOf(KEY_SNAPSHOT_CHANGED to outcome, KEY_SNAPSHOT_REMOVED to (snapshotApplied?.removed ?: 0)),
                        )
                    }

                    // Guests search the shared daily snapshot; a RuTracker login only adds the crawl on top of it.
                    if (!authRepository.isLoggedIn()) {
                        if (snapshotApplied != null || offlineSearchDao.getTopicCount() > 0) {
                            logger.i { "Not signed in: index served from the snapshot ($snapshotApplied), crawl skipped" }
                            return@withContext Result.success()
                        }
                        logger.w { "Not signed in and the shared snapshot is unreachable" }
                        return@withContext Result.failure(workDataOf("error_message" to "Shared index snapshot unavailable"))
                    }

                    if (forumIds.isBlank()) {
                        logger.i { "Only Rutor chosen: nothing to crawl on RuTracker" }
                        return@withContext Result.success()
                    }
                    forumIndexer.indexForums(
                        forumIds = forumIds,
                        daysWindow = daysWindow,
                    ) { progress ->
                        when (progress) {
                            is IndexingProgress.InProgress -> {
                                val percent =
                                    if (progress.detail.totalForums > 0) {
                                        (progress.detail.percentComplete * 100).toInt()
                                    } else {
                                        0
                                    }
                                progressMutex.withLock {
                                    setProgress(
                                        Data
                                            .Builder()
                                            .putInt(KEY_PROGRESS_PERCENT, percent)
                                            .putString(KEY_PROGRESS_MESSAGE, progress.detail.currentForumName)
                                            .putString(KEY_PROGRESS_PHASE, progress.detail.phase)
                                            .putInt(KEY_PROGRESS_TOPICS, progress.detail.topicsFound)
                                            .putInt(KEY_PROGRESS_FORUMS_DONE, progress.detail.totalForumsCompleted)
                                            .putInt(KEY_PROGRESS_FORUMS_TOTAL, progress.detail.totalForums)
                                            .build(),
                                    )
                                }
                                // Keep the foreground notification live with real progress —
                                // otherwise it stays on the static "Preparing offline search"
                                // text and looks stuck.
                                if (showsNotification) updateNotification(percent, progress.detail.currentForumName)
                            }
                            is IndexingProgress.Completed -> {
                                progressMutex.withLock {
                                    setProgress(
                                        Data
                                            .Builder()
                                            .putInt(KEY_PROGRESS_PERCENT, 100)
                                            .putLong(KEY_TOPICS_INDEXED, progress.totalTopics.toLong())
                                            .build(),
                                    )
                                }
                                // No manual notify on terminal states: WorkManager owns
                                // this notification id once FGS started and removes it
                                // when the worker finishes.
                            }
                            is IndexingProgress.Error -> {
                                if (progress.errorReason == IndexingProgress.ERROR_REASON_AUTH_EXPIRED) {
                                    // Session expired mid-run: ForumIndexer paused the
                                    // forum(s) with cursors intact. NOT a retryable error.
                                    authExpired = true
                                    logger.w { "Indexing paused: ${progress.message}" }
                                } else {
                                    errorOccurred = true
                                    logger.e({ "Indexing error: ${progress.message}" })
                                }
                            }
                            else -> { /* Idle */ }
                        }
                    }

                    if (authExpired) {
                        // Succeed with a structured reason — Result.retry/failure would
                        // hammer the login page; the user re-authenticates instead and
                        // the next run resumes from the persisted cursors.
                        logger.w { "Session expired mid-run; succeeding with error_reason=$ERROR_REASON_AUTH_EXPIRED" }
                        Result.success(
                            workDataOf(
                                KEY_ERROR_REASON to ERROR_REASON_AUTH_EXPIRED,
                                "error_message" to "RuTracker session expired during indexing",
                            ),
                        )
                    } else if (errorOccurred) {
                        // Errors surfaced via the progress callback (often transient
                        // network issues) deserve the same capped retry as exceptions.
                        if (runAttemptCount < 3) {
                            logger.w { "Indexing error occurred, scheduling retry (attempt=$runAttemptCount)" }
                            Result.retry()
                        } else {
                            Result.failure()
                        }
                    } else {
                        logger.i { "Indexing worker completed successfully" }
                        Result.success()
                    }
                } catch (e: IndexingInProgressException) {
                    // Another indexing run (periodic worker / UI) already owns the mutex.
                    // Nothing to do — succeed so our foreground notification is dismissed
                    // immediately instead of hanging.
                    logger.i { "Indexing already in progress elsewhere; worker skipped" }
                    Result.success()
                } catch (e: CancellationException) {
                    logger.w({ "Indexing worker cancelled" })
                    throw e
                } catch (e: Exception) {
                    logger.e({ "Indexing worker failed" }, e)
                    if (runAttemptCount < 3) {
                        Result.retry()
                    } else {
                        Result.failure(
                            workDataOf(
                                "error_message" to (e.message ?: "Unknown error"),
                            ),
                        )
                    }
                }
            }

        private fun createNotificationChannel() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            applicationContext
                .getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(
                        NOTIFICATION_CHANNEL_ID,
                        applicationContext.getString(com.jabook.app.jabook.R.string.notificationChannelIndexing),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
        }

        /**
         * Re-posts the foreground notification with live progress so it never
         * sits on the static "Preparing offline search" text. `percent < 0`
         * hides the progress bar (error case).
         */
        private fun updateNotification(
            percent: Int,
            text: String,
        ) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    createNotificationChannel()
                }
                val builder =
                    NotificationCompat
                        .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                        .setSmallIcon(com.jabook.app.jabook.R.drawable.ic_notification_logo)
                        .setContentTitle(applicationContext.getString(com.jabook.app.jabook.R.string.indexingNotificationTitle))
                        .setContentText(text)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                if (percent >= 0) {
                    builder.setProgress(100, percent, false)
                }
                applicationContext
                    .getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, builder.build())
            } catch (e: Exception) {
                logger.w({ "Failed to update indexing notification" }, e)
            }
        }
    }
