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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.data.torrent.TorrentState

/**
 * What the torrents are doing right now, split by mode, for the Settings row and the Downloads summary card:
 * each mode is counted apart, so a paused or seeding book is never reported as "downloading".
 */
@Immutable
public data class TorrentActivitySummary(
    val downloading: Int = 0,
    val queued: Int = 0,
    val paused: Int = 0,
    val seeding: Int = 0,
    val downloadSpeed: Long = 0L,
    val uploadSpeed: Long = 0L,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
) {
    val isEmpty: Boolean get() = downloading + queued + paused + seeding == 0

    /** Something still has to download (running or waiting its turn). */
    val isDownloading: Boolean get() = downloading + queued > 0

    /** Overall progress of the books still downloading; null while their size is unknown (metadata). */
    val progress: Float?
        get() = if (isDownloading && totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null

    public companion object {
        private val QUEUED_STATES = setOf(TorrentState.QUEUED, TorrentState.CHECKING, TorrentState.DOWNLOADING_METADATA)

        public fun of(downloads: Collection<TorrentDownload>): TorrentActivitySummary {
            val downloading = downloads.filter { it.state == TorrentState.DOWNLOADING || it.state == TorrentState.STREAMING }
            val queued = downloads.filter { it.state in QUEUED_STATES }
            val seeding = downloads.filter { it.state == TorrentState.SEEDING }
            val toDownload = downloading + queued
            return TorrentActivitySummary(
                downloading = downloading.size,
                queued = queued.size,
                paused = downloads.count { it.state == TorrentState.PAUSED },
                seeding = seeding.size,
                downloadSpeed = downloading.sumOf { it.downloadSpeed.toLong() },
                // Downloading books upload too, but the "sharing" figure is about finished ones.
                uploadSpeed = seeding.sumOf { it.uploadSpeed.toLong() },
                downloadedBytes = toDownload.sumOf { it.downloadedSize },
                totalBytes = toDownload.sumOf { it.totalSize },
            )
        }
    }
}

/** Headline by the leading mode: downloading beats seeding, which beats "all paused". */
@Composable
public fun TorrentActivitySummary.title(): String =
    stringResource(
        when {
            isDownloading -> R.string.torrentActivityDownloading
            seeding > 0 -> R.string.torrentActivitySeeding
            else -> R.string.torrentActivityPaused
        },
    )

/** Only the modes in use, e.g. "1 загружается ↓ 5,4 МБ/с · 1 на паузе · 1 раздаётся ↑ 110 КБ/с". */
@Composable
public fun TorrentActivitySummary.details(): String {
    val res = LocalContext.current.resources
    val parts = mutableListOf<String>()
    if (downloading > 0) {
        val count = pluralStringResource(R.plurals.torrentActivityDownloadingCount, downloading, downloading)
        parts += if (downloadSpeed > 0L) "$count ↓ ${UiFormatters.formatSpeedBytes(downloadSpeed, res)}" else count
    }
    if (queued > 0) parts += pluralStringResource(R.plurals.torrentActivityQueuedCount, queued, queued)
    if (paused > 0) parts += pluralStringResource(R.plurals.torrentActivityPausedCount, paused, paused)
    if (seeding > 0) {
        val count = pluralStringResource(R.plurals.torrentActivitySeedingCount, seeding, seeding)
        parts += if (uploadSpeed > 0L) "$count ↑ ${UiFormatters.formatSpeedBytes(uploadSpeed, res)}" else count
    }
    return parts.joinToString(" · ")
}
