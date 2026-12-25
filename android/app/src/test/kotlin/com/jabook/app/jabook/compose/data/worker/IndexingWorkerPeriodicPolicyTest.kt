package com.jabook.app.jabook.compose.data.worker

import androidx.work.ExistingPeriodicWorkPolicy
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class IndexingWorkerPeriodicPolicyTest {
    @Test
    fun `same spec keeps the scheduled run`() {
        assertThat(IndexingWorker.periodicPolicy(IndexingWorker.PERIODIC_SPEC_VERSION))
            .isEqualTo(ExistingPeriodicWorkPolicy.KEEP)
    }

    @Test
    fun `new install or changed spec replaces it`() {
        assertThat(IndexingWorker.periodicPolicy(0)).isEqualTo(ExistingPeriodicWorkPolicy.UPDATE)
        assertThat(IndexingWorker.periodicPolicy(IndexingWorker.PERIODIC_SPEC_VERSION - 1))
            .isEqualTo(ExistingPeriodicWorkPolicy.UPDATE)
    }
}
