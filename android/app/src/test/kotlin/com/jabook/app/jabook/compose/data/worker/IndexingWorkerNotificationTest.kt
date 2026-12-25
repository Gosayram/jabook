package com.jabook.app.jabook.compose.data.worker

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class IndexingWorkerNotificationTest {
    @Test
    fun `user started indexing shows the notification`() {
        assertThat(IndexingWorker.showsForegroundNotification(snapshotOnly = false, tags = setOf(IndexingWorker.WORK_NAME_ONE_TIME)))
            .isTrue()
    }

    @Test
    fun `daily background run stays quiet`() {
        assertThat(IndexingWorker.showsForegroundNotification(snapshotOnly = false, tags = setOf(IndexingWorker.TAG_PERIODIC)))
            .isFalse()
    }

    @Test
    fun `snapshot fetch stays quiet`() {
        assertThat(IndexingWorker.showsForegroundNotification(snapshotOnly = true, tags = emptySet())).isFalse()
    }
}
