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

import androidx.work.BackoffPolicy
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.scopes.ViewModelScoped
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Schedules a user-requested forum index with a transparent expedited fallback. */
@ViewModelScoped
public class IndexingWorkScheduler
    @Inject
    constructor(
        private val workManager: WorkManager,
    ) {
        /**
         * Enqueue a one-time index run.
         *
         * @param forumIds Explicit forum allowlist; null/blank = worker falls back
         *   to persisted selection or all forums.
         * @param daysWindow Quick-indexing depth window in days; null = worker
         *   falls back to the persisted [com.jabook.app.jabook.compose.data.preferences.UserPreferences.indexingDaysWindow].
         */
        public fun enqueue(
            forumIds: String? = null,
            daysWindow: Int? = null,
        ) {
            val inputDataBuilder = Data.Builder()
            // ponytail: blank = all forums (worker falls back), skip key entirely
            if (!forumIds.isNullOrBlank()) {
                inputDataBuilder.putString(IndexingWorker.KEY_FORUM_IDS, forumIds)
            }
            if (daysWindow != null) {
                inputDataBuilder.putInt(IndexingWorker.KEY_INDEXING_DAYS_WINDOW, daysWindow)
            }
            val request =
                OneTimeWorkRequestBuilder<IndexingWorker>()
                    .setInputData(inputDataBuilder.build())
                    .setConstraints(WorkConstraintsPolicy.userInitiatedDownload())
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .addTag(IndexingWorker.WORK_NAME_ONE_TIME)
                    .build()

            workManager.enqueueUniqueWork(
                IndexingWorker.WORK_NAME_ONE_TIME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        /**
         * Background fetch of the shared snapshot only (no crawl): cheap enough to run whenever the index is empty.
         * [replace] (a tap in Settings) restarts a pending run so the returned id is the one that runs.
         */
        public fun enqueueSnapshotSync(replace: Boolean = false): java.util.UUID {
            val request =
                OneTimeWorkRequestBuilder<IndexingWorker>()
                    .setInputData(Data.Builder().putBoolean(IndexingWorker.KEY_SNAPSHOT_ONLY, true).build())
                    .setConstraints(
                        androidx.work.Constraints
                            .Builder()
                            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                            .build(),
                    ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
            workManager.enqueueUniqueWork(
                IndexingWorker.WORK_NAME_SNAPSHOT,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
            return request.id
        }

        public fun observeWork(id: java.util.UUID): kotlinx.coroutines.flow.Flow<WorkInfo?> = workManager.getWorkInfoByIdFlow(id)

        public fun observeSnapshotSync(): kotlinx.coroutines.flow.Flow<List<WorkInfo>> =
            workManager.getWorkInfosForUniqueWorkFlow(IndexingWorker.WORK_NAME_SNAPSHOT)

        public fun cancel() {
            workManager.cancelUniqueWork(IndexingWorker.WORK_NAME_ONE_TIME)
        }

        public fun observe(): kotlinx.coroutines.flow.Flow<List<WorkInfo>> =
            workManager.getWorkInfosForUniqueWorkFlow(IndexingWorker.WORK_NAME_ONE_TIME)
    }
