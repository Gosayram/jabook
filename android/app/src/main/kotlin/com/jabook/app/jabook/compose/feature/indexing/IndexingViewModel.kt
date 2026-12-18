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

package com.jabook.app.jabook.compose.feature.indexing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.indexing.ForumIndexer
import com.jabook.app.jabook.compose.data.indexing.IndexProgress
import com.jabook.app.jabook.compose.data.indexing.IndexingProgress
import com.jabook.app.jabook.compose.data.local.dao.IndexMetadata
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.remote.RuTrackerError
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository
import com.jabook.app.jabook.compose.data.worker.IndexingWorkScheduler
import com.jabook.app.jabook.compose.data.worker.IndexingWorker
import com.jabook.app.jabook.compose.domain.repository.AuthRepository
import com.jabook.app.jabook.compose.domain.usecase.auth.WithAuthorisedCheckUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for managing forum indexing operations.
 */
@HiltViewModel
public class IndexingViewModel
    @Inject
    constructor(
        private val forumIndexer: ForumIndexer,
        private val authRepository: AuthRepository,
        private val withAuthorisedCheckUseCase: WithAuthorisedCheckUseCase,
        private val indexingWorkScheduler: IndexingWorkScheduler,
        private val remoteIndexSync: com.jabook.app.jabook.compose.data.indexing.RemoteIndexSync,
        private val dispatchers: com.jabook.app.jabook.compose.core.di.AppDispatchers,
        private val settingsRepository: SettingsRepository,
        private val userPreferencesRepository: UserPreferencesRepository,
        private val loggerFactory: LoggerFactory,
    ) : ViewModel() {
        private companion object {
            const val FORUM_SELECTION_DEBOUNCE_MS = 1_500L
            const val POST_COMPLETION_VERIFY_ATTEMPTS = 6
            const val POST_COMPLETION_VERIFY_DELAY_MS = 750L
        }

        private val logger = loggerFactory.get("IndexingViewModel")

        private val _indexingProgress = MutableStateFlow<IndexingProgress>(IndexingProgress.Idle)
        public val indexingProgress: StateFlow<IndexingProgress> = _indexingProgress.asStateFlow()

        // Timing state
        private val _indexingStartTime = MutableStateFlow<Long?>(null)
        public val indexingStartTime: StateFlow<Long?> = _indexingStartTime.asStateFlow()

        private val _clearingInProgress = MutableStateFlow(false)
        public val clearingInProgress: StateFlow<Boolean> = _clearingInProgress.asStateFlow()

        private val _isIndexing = MutableStateFlow(false)
        public val isIndexing: StateFlow<Boolean> = _isIndexing.asStateFlow()
        private val _indexSize = MutableStateFlow(0)
        public val indexSize: StateFlow<Int> = _indexSize.asStateFlow()

        // False until the first count arrives: a 0 before that is "unknown", not "empty" (the empty-index
        // banner used to flash on every visit to Search).
        private val _indexSizeKnown = MutableStateFlow(false)
        public val indexSizeKnown: StateFlow<Boolean> = _indexSizeKnown.asStateFlow()

        /** Outcome of a shared-snapshot check started from Settings; null until one runs this session. */
        public sealed interface SnapshotCheck {
            public data object Running : SnapshotCheck

            /** [topics] added or refreshed, [removed] dropped with the forums turned off. */
            public data class Updated(
                val topics: Int,
                val removed: Int = 0,
            ) : SnapshotCheck

            public data object UpToDate : SnapshotCheck

            public data object Failed : SnapshotCheck
        }

        private val _snapshotCheck = MutableStateFlow<SnapshotCheck?>(null)
        public val snapshotCheck: StateFlow<SnapshotCheck?> = _snapshotCheck.asStateFlow()

        private val _snapshotGeneratedSec = MutableStateFlow(0L)

        /** When the shared snapshot applied last was built (epoch seconds, 0 = never). */
        public val snapshotGeneratedSec: StateFlow<Long> = _snapshotGeneratedSec.asStateFlow()

        /** Forum names from the last shared snapshot, by id, so the picker shows names even for guests. */
        public suspend fun snapshotForumNames(): Map<String, String> =
            kotlinx.coroutines.withContext(dispatchers.io) { remoteIndexSync.forumNames() }

        private var selectionJob: Job? = null
        private var snapshotObserveJob: Job? = null

        /**
         * Saves the forum choice and applies it to the index: only the chosen forums are downloaded and the others are
         * removed from the phone. Waits briefly so ticking several boxes in a row starts one update, not one per tap.
         */
        public fun applyForumSelection(ids: String) {
            selectionJob?.cancel()
            selectionJob =
                viewModelScope.launch {
                    settingsRepository.updateSelectedForumIds(ids)
                    kotlinx.coroutines.delay(FORUM_SELECTION_DEBOUNCE_MS)
                    runSnapshotSync()
                }
        }

        /** Fetches the shared snapshot now (no forum crawl), for users who do not want to wait for the next sync. */
        public fun checkSnapshotNow() {
            if (_snapshotCheck.value == SnapshotCheck.Running) return
            runSnapshotSync()
        }

        /** Starts a snapshot run (replacing one in flight) and reports its outcome in [snapshotCheck]. */
        private fun runSnapshotSync() {
            _snapshotCheck.value = SnapshotCheck.Running
            val id = indexingWorkScheduler.enqueueSnapshotSync(replace = true)
            snapshotObserveJob?.cancel()
            snapshotObserveJob =
                viewModelScope.launch {
                    val info = indexingWorkScheduler.observeWork(id).first { it?.state?.isFinished == true }
                    val changed =
                        info?.outputData?.getInt(
                            com.jabook.app.jabook.compose.data.worker.IndexingWorker.KEY_SNAPSHOT_CHANGED,
                            com.jabook.app.jabook.compose.data.worker.IndexingWorker.SNAPSHOT_FAILED,
                        ) ?: com.jabook.app.jabook.compose.data.worker.IndexingWorker.SNAPSHOT_FAILED
                    _snapshotCheck.value =
                        when {
                            changed >= 0 ->
                                SnapshotCheck.Updated(
                                    changed,
                                    info?.outputData?.getInt(
                                        com.jabook.app.jabook.compose.data.worker.IndexingWorker.KEY_SNAPSHOT_REMOVED,
                                        0,
                                    ) ?: 0,
                                )
                            changed == com.jabook.app.jabook.compose.data.worker.IndexingWorker.SNAPSHOT_UP_TO_DATE ->
                                SnapshotCheck.UpToDate
                            else -> SnapshotCheck.Failed
                        }
                    _snapshotGeneratedSec.value =
                        kotlinx.coroutines.withContext(dispatchers.io) { remoteIndexSync.appliedSnapshotGeneratedSec() }
                    refreshIndexSize()
                }
        }

        // Per-forum statuses — collected by UI
        public val forumStatuses: StateFlow<List<com.jabook.app.jabook.compose.data.indexing.ForumStatus>>
            get() = forumIndexer.forumStatuses
        private var indexingMonitorJob: Job? = null
        private var indexingJob: Job? = null

        /** Set by [pauseIndexing]; consumed by the monitor when the work terminates. */
        @Volatile
        private var pauseRequested: Boolean = false

        init {
            startIndexingWorkMonitor()
            viewModelScope.launch {
                refreshIndexSize()
            }
            viewModelScope.launch(dispatchers.io) {
                _snapshotGeneratedSec.value = remoteIndexSync.appliedSnapshotGeneratedSec()
            }
        }

        /**
         * Start full indexing of all audiobook forums using Foreground Service.
         * This allows indexing to continue in background with notification progress.
         * Checks authentication before starting - RuTracker requires login for forum access.
         *
         * @param context Context needed to start foreground service
         */
        public fun startIndexing(context: android.content.Context?) {
            if (_isIndexing.value) {
                logger.w { "Indexing already in progress" }
                return
            }

            // If context is provided, use foreground service for background indexing
            if (context != null) {
                logger.d { "Starting indexing via WorkManager" }
                pauseRequested = false
                _isIndexing.value = true
                _indexingStartTime.value = System.currentTimeMillis()
                _indexingProgress.value = IndexingProgress.Idle
                viewModelScope.launch {
                    indexingWorkScheduler.enqueue(
                        forumIds = resolveSelectedForumIdsOrNull(),
                        daysWindow = resolveDaysWindowOrNull(),
                    )
                }
                startIndexingWorkMonitor()
                // Progress will be updated from service via broadcast or we can observe service state
                // For now, we'll update state when service completes
                return
            }

            // Fallback: direct indexing (for testing or when context is not available)
            logger.d { "Starting indexing directly (no context provided)" }
            indexingJob =
                viewModelScope.launch {
                    _isIndexing.value = true
                    _indexingStartTime.value = System.currentTimeMillis()
                    _indexingProgress.value = IndexingProgress.Idle

                    try {
                        // Use WithAuthorisedCheckUseCase to ensure authentication before indexing
                        // RuTracker requires authentication to access forum pages
                        val forumIds = resolveSelectedForumIdsOrAll()
                        val daysWindow = resolveDaysWindowOrZero()
                        withAuthorisedCheckUseCase(operationId = "indexing") {
                            forumIndexer.indexForums(
                                forumIds = forumIds,
                                daysWindow = daysWindow,
                            ) { progress ->
                                _indexingProgress.value = progress
                            }
                        }
                    } catch (e: RuTrackerError.Unauthorized) {
                        logger.w { "Indexing requires authentication" }
                        _indexingProgress.value =
                            IndexingProgress.Error(
                                message = "Authentication required",
                                errorReason = IndexingProgress.ERROR_REASON_AUTH_EXPIRED,
                            )
                    } catch (e: com.jabook.app.jabook.compose.data.indexing.IndexingInProgressException) {
                        logger.i { "Indexing already in progress elsewhere; direct run skipped" }
                        _indexingProgress.value = IndexingProgress.Idle
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e({ "Indexing failed" }, e)
                        _indexingProgress.value =
                            IndexingProgress.Error(message = "")
                    } finally {
                        _isIndexing.value = false
                        indexingJob = null
                    }
                }
        }

        /**
         * Cancel indexing (if possible).
         */
        public fun cancelIndexing() {
            pauseRequested = false
            indexingWorkScheduler.cancel()
            _isIndexing.value = false
            _indexingProgress.value = IndexingProgress.Idle
        }

        /**
         * Pause indexing: cancels the WorkManager run; page cursors already
         * persisted by ForumIndexer survive, so the run is resumable via
         * [startIndexing]. When the cancelled terminal state arrives and
         * cursors exist, the progress becomes [IndexingProgress.Paused].
         */
        public fun pauseIndexing() {
            if (!_isIndexing.value) return
            logger.d { "Pausing indexing (work will be cancelled; cursors preserved)" }
            pauseRequested = true
            indexingWorkScheduler.cancel()
        }

        /**
         * Get current index size.
         */
        public suspend fun getIndexSize(): Int = refreshIndexSize()

        private suspend fun refreshIndexSize(): Int = retryingIndexSizeRead()

        private var snapshotSyncJob: kotlinx.coroutines.Job? = null

        /**
         * With an empty index, quietly pulls the shared daily snapshot (no login, no crawl) and refreshes the
         * index size when it lands, so search works without pressing "Start indexing".
         */
        public fun refreshSnapshotIfEmpty() {
            if (snapshotSyncJob?.isActive == true) return
            snapshotSyncJob =
                viewModelScope.launch {
                    if (refreshIndexSize() > 0 || _isIndexing.value) return@launch
                    indexingWorkScheduler.enqueueSnapshotSync()
                    indexingWorkScheduler
                        .observeSnapshotSync()
                        .first { infos -> infos.isNotEmpty() && infos.all { it.state.isFinished } }
                    refreshIndexSize()
                }
        }

        private suspend fun resolveIndexSizeAfterServiceCompletion(): Int {
            var size = refreshIndexSize()
            if (size > 0) return size

            repeat(POST_COMPLETION_VERIFY_ATTEMPTS) {
                delay(POST_COMPLETION_VERIFY_DELAY_MS)
                size = refreshIndexSize()
                if (size > 0) {
                    logger.d { "Index materialized after service stop on attempt ${it + 1}" }
                    return size
                }
            }

            return size
        }

        private suspend fun retryingIndexSizeRead(): Int {
            var attempt = 0
            var lastError: Exception? = null
            while (attempt < 3) {
                try {
                    val size = forumIndexer.getIndexSize()
                    _indexSize.value = size
                    _indexSizeKnown.value = true
                    return size
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    attempt += 1
                    if (attempt < 3) {
                        delay(150L * attempt)
                    }
                }
            }
            logger.e({ "Failed to refresh index size after retries, using cached value" }, lastError)
            return _indexSize.value
        }

        /**
         * Check if index needs update.
         */
        public suspend fun needsUpdate(): Boolean = forumIndexer.needsUpdate()

        /**
         * Get index metadata (statistics).
         */
        public suspend fun getIndexMetadata(): IndexMetadata? = forumIndexer.getIndexMetadata()

        /**
         * Start indexing in foreground service (for background operation).
         * This allows indexing to continue even when dialog is closed.
         * Stops current indexing in ViewModel (if running) and transfers control to service.
         *
         * @param context Context needed to start foreground service
         */
        public fun startIndexingInBackground(context: android.content.Context) {
            logger.d { "Transferring indexing to WorkManager" }

            // Stop current indexing in ViewModel if running
            if (_isIndexing.value) {
                logger.d { "Stopping ViewModel indexing, transferring to service" }
                indexingJob?.cancel()
                indexingJob = null
                _isIndexing.value = false
            }

            // Start foreground service
            viewModelScope.launch {
                indexingWorkScheduler.enqueue(
                    forumIds = resolveSelectedForumIdsOrNull(),
                    daysWindow = resolveDaysWindowOrNull(),
                )
            }
            pauseRequested = false
            _isIndexing.value = true
            // Hiding the dialog must not restart the clock — only set when unset
            // (i.e. direct indexing handed over to the background service).
            if (_indexingStartTime.value == null) {
                _indexingStartTime.value = System.currentTimeMillis()
            }
            startIndexingWorkMonitor()
        }

        /**
         * Clear the entire index (delete all indexed topics).
         * Useful for rebuilding index from scratch.
         */
        public suspend fun clearIndex(): Boolean =
            try {
                logger.i { "Clearing index..." }
                _clearingInProgress.value = true
                val startTime = System.currentTimeMillis()
                forumIndexer.clearIndex()
                val duration = System.currentTimeMillis() - startTime
                logger.i { "Index cleared successfully in ${duration}ms (${duration / 1000}s)" }
                _indexSize.value = 0
                _isIndexing.value = false
                _indexingProgress.value = IndexingProgress.Idle
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e({ "Failed to clear index" }, e)
                false
            } finally {
                _clearingInProgress.value = false
            }

        // ponytail: blank selection = all forums; null skips KEY_FORUM_IDS entirely
        @Suppress("RedundantSuspendModifier") // Flow.first() is suspend; detekt misses generated Proto types.
        private suspend fun resolveSelectedForumIdsOrNull(): String? {
            val selected =
                try {
                    settingsRepository.userPreferences.first().selectedForumIds
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
            return selected.ifBlank { null }
        }

        private suspend fun resolveSelectedForumIdsOrAll(): String = resolveSelectedForumIdsOrNull() ?: RutrackerApi.AUDIOBOOKS_FORUM_IDS

        // ponytail: window flows via scheduler input or worker's own settings read; 0 = All legacy crawl
        @Suppress("RedundantSuspendModifier") // Flow.first() is suspend; detekt misses generated Proto types.
        private suspend fun resolveDaysWindowOrNull(): Int? =
            try {
                settingsRepository.userPreferences.first().indexingDaysWindow
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

        private suspend fun resolveDaysWindowOrZero(): Int = resolveDaysWindowOrNull() ?: 0

        private fun startIndexingWorkMonitor() {
            if (indexingMonitorJob?.isActive == true) {
                return
            }
            indexingMonitorJob =
                viewModelScope.launch {
                    var workWasActive = false
                    indexingWorkScheduler.observe().collect { workInfos ->
                        val activeWork = workInfos.firstOrNull { !it.state.isFinished }
                        if (activeWork != null) {
                            workWasActive = true
                            _isIndexing.value = true
                            _indexingProgress.value = activeWork.toIndexingProgress()
                        } else if (workWasActive) {
                            workWasActive = false
                            _isIndexing.value = false
                            // KEEP policy keeps rows from every attempt; any{SUCCEEDED}
                            // would let a historical success mask a fresh FAILED run.
                            // DAO returns insertion order (no ORDER BY) — newest last.
                            val latestTerminal = workInfos.lastOrNull { it.state.isFinished }
                            if (pauseRequested && latestTerminal?.state == WorkInfo.State.CANCELLED) {
                                pauseRequested = false
                                val cursors =
                                    runCatching { userPreferencesRepository.getIndexingPageCursors() }
                                        .onFailure {
                                            it.rethrowCancellation()
                                            logger.w { "Could not read indexing page cursors: ${it.message}" }
                                        }.getOrDefault(emptyMap())
                                if (cursors.isNotEmpty()) {
                                    logger.d { "Indexing paused with ${cursors.size} forum cursor(s); resumable" }
                                    _indexingProgress.value = IndexingProgress.Paused
                                    return@collect
                                }
                                logger.d { "Indexing cancelled without persisted cursors; nothing to resume" }
                            }
                            pauseRequested = false
                            val sizeAfterFinish = resolveIndexSizeAfterServiceCompletion()
                            val durationMs =
                                _indexingStartTime.value
                                    ?.let { start -> System.currentTimeMillis() - start }
                                    ?: 0L
                            _indexingProgress.value =
                                when {
                                    latestTerminal?.state == WorkInfo.State.SUCCEEDED &&
                                        latestTerminal.outputData.getString(IndexingWorker.KEY_ERROR_REASON) ==
                                        IndexingWorker.ERROR_REASON_AUTH_EXPIRED -> {
                                        // Message is resolved to the localized string by
                                        // IndexingProgressDialog via errorReason.
                                        IndexingProgress.Error(
                                            message = "RuTracker session expired",
                                            errorReason = IndexingProgress.ERROR_REASON_AUTH_EXPIRED,
                                        )
                                    }
                                    latestTerminal?.state == WorkInfo.State.SUCCEEDED && sizeAfterFinish > 0 -> {
                                        IndexingProgress.Completed(
                                            totalTopics = sizeAfterFinish,
                                            durationMs = durationMs,
                                        )
                                    }
                                    latestTerminal?.state == WorkInfo.State.FAILED -> {
                                        val errorMsg = latestTerminal.outputData.getString("error_message").orEmpty()
                                        IndexingProgress.Error(
                                            errorMsg,
                                            errorReason = latestTerminal.outputData.getString(IndexingWorker.KEY_ERROR_REASON),
                                        )
                                    }
                                    else -> {
                                        IndexingProgress.Error("")
                                    }
                                }
                        }
                    }
                }
        }

        private fun WorkInfo.toIndexingProgress(): IndexingProgress =
            IndexingProgress.InProgress(
                IndexProgress(
                    currentForumName = progress.getString(IndexingWorker.KEY_PROGRESS_MESSAGE).orEmpty(),
                    phase = progress.getString(IndexingWorker.KEY_PROGRESS_PHASE),
                    topicsFound = progress.getInt(IndexingWorker.KEY_PROGRESS_TOPICS, 0),
                    totalForumsCompleted = progress.getInt(IndexingWorker.KEY_PROGRESS_FORUMS_DONE, 0),
                    totalForums = progress.getInt(IndexingWorker.KEY_PROGRESS_FORUMS_TOTAL, 0),
                    reportedPercent =
                        progress
                            .getInt(IndexingWorker.KEY_PROGRESS_PERCENT, -1)
                            .takeIf { it >= 0 }
                            ?.div(100f),
                ),
            )
    }
