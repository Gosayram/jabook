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

package com.jabook.app.jabook.compose.feature.torrent

import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.data.torrent.TorrentState
import org.junit.Test

class TorrentActivitySummaryTest {
    private fun t(
        state: TorrentState,
        down: Int = 0,
        up: Int = 0,
        done: Long = 0,
        total: Long = 0,
    ) = TorrentDownload(
        hash = state.name,
        name = state.name,
        state = state,
        downloadSpeed = down,
        uploadSpeed = up,
        downloadedSize = done,
        totalSize = total,
    )

    @Test
    fun `modes are counted apart and paused or seeding books do not count as downloading`() {
        val s =
            TorrentActivitySummary.of(
                listOf(
                    t(TorrentState.DOWNLOADING, down = 500, up = 7, done = 25, total = 100),
                    t(TorrentState.DOWNLOADING_METADATA),
                    t(TorrentState.PAUSED, done = 60, total = 100),
                    t(TorrentState.SEEDING, up = 300, done = 100, total = 100),
                    t(TorrentState.COMPLETED, done = 100, total = 100),
                ),
            )

        assertThat(s.downloading).isEqualTo(1)
        assertThat(s.queued).isEqualTo(1)
        assertThat(s.paused).isEqualTo(1)
        assertThat(s.seeding).isEqualTo(1)
        assertThat(s.downloadSpeed).isEqualTo(500)
        // Sharing speed is the finished books' upload only.
        assertThat(s.uploadSpeed).isEqualTo(300)
        // Progress covers what still downloads, not the paused or finished books.
        assertThat(s.progress).isEqualTo(0.25f)
    }

    @Test
    fun `seeding only has no progress bar and nothing at all is empty`() {
        val seeding = TorrentActivitySummary.of(listOf(t(TorrentState.SEEDING, done = 100, total = 100)))

        assertThat(seeding.isDownloading).isFalse()
        assertThat(seeding.progress).isNull()
        assertThat(TorrentActivitySummary.of(listOf(t(TorrentState.COMPLETED))).isEmpty).isTrue()
    }
}
