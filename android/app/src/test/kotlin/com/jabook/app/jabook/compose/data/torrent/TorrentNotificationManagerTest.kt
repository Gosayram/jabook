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
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TorrentNotificationManagerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = TorrentNotificationManager(context)

    @Test
    fun `cancel deletes files so a finished download never offers it`() {
        assertEquals(listOf(R.string.pause, R.string.cancel).map(context::getString), actionsOf(TorrentState.DOWNLOADING, 0.5f))
        assertEquals(listOf(context.getString(R.string.pause)), actionsOf(TorrentState.SEEDING, 1f))
        assertEquals(emptyList<String>(), actionsOf(TorrentState.COMPLETED, 1f))
    }

    @Test
    fun `a torrent without metadata says so instead of zero files and zero speed`() {
        val extras =
            manager
                .createProgressNotification(TorrentDownload(hash = "a", name = "Book", state = TorrentState.DOWNLOADING_METADATA))
                .extras
        assertEquals(context.getString(R.string.metadata_state), extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(null, extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    private fun actionsOf(
        state: TorrentState,
        progress: Float,
    ): List<String> =
        manager
            .createProgressNotification(TorrentDownload(hash = "a", name = "Book", state = state, progress = progress))
            .actions
            .orEmpty()
            .map { it.title.toString() }
}
