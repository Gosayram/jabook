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
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.ComposeMainActivity
import com.jabook.app.jabook.compose.receiver.TorrentActionReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages torrent download notifications
 */
@Singleton
public class TorrentNotificationManager
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        /**
         * Create progress notification for individual download
         */
        public fun createProgressNotification(download: TorrentDownload): Notification {
            val builder =
                NotificationCompat
                    .Builder(context, TorrentNotificationPoster.CHANNEL_ID_DOWNLOADS)
                    .setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(download.name)
                    .setContentText(getProgressText(download))
                    .setProgress(100, (download.progress * 100).toInt(), download.state == TorrentState.DOWNLOADING_METADATA)
                    .setOngoing(download.isActive)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .setContentIntent(createOpenDownloadsIntent())

            // Cancelling the summary cancels the whole group, and a paused card must outlive it (it has Resume).
            if (download.state != TorrentState.PAUSED) builder.setGroup(NOTIFICATION_GROUP_DOWNLOADS)

            // Unknown until the torrent's metadata arrives: "0/0" said nothing.
            if (download.totalFiles > 0) {
                builder.setSubText(
                    context.getString(R.string.torrentNotificationFiles, download.completedFiles, download.totalFiles),
                )
            }

            // Add actions
            if (download.state == TorrentState.PAUSED) {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.resume),
                    createActionIntent(TorrentActionReceiver.ACTION_RESUME_TORRENT, download.hash),
                )
            } else if (download.state == TorrentState.DOWNLOADING ||
                download.state == TorrentState.STREAMING ||
                download.state == TorrentState.CHECKING ||
                download.state == TorrentState.DOWNLOADING_METADATA ||
                download.state == TorrentState.SEEDING
            ) {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    context.getString(R.string.pause),
                    createActionIntent(TorrentActionReceiver.ACTION_PAUSE_TORRENT, download.hash),
                )
            }

            // Cancelling deletes the files, so never offer it for a finished book: one stray tap wiped it.
            if (!download.isCompleted) {
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.cancel),
                    createActionIntent(TorrentActionReceiver.ACTION_CANCEL_TORRENT, download.hash),
                )
            }

            if (download.isCompleted) builder.setProgress(0, 0, false)
            if (download.state == TorrentState.ERROR) builder.setColor(Color.RED)

            return builder.build()
        }

        /**
         * Create summary notification for download group
         */
        public fun createSummaryNotification(downloads: List<TorrentDownload>): Notification {
            val activeCount = downloads.count { it.isActive && !it.isCompleted }
            if (activeCount == 0) return createIdleSummary(downloads)

            val totalBytes = downloads.sumOf { it.totalSize }
            val downloadedBytes = downloads.sumOf { it.downloadedSize }
            val totalProgress =
                if (totalBytes > 0) {
                    (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                } else {
                    0f
                }
            val totalSpeed = downloads.sumOf { it.downloadSpeed.toLong() }

            return NotificationCompat
                .Builder(context, TorrentNotificationPoster.CHANNEL_ID_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(
                    context.getString(R.string.downloading_n_torrents, activeCount),
                ).setContentText(
                    "${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}",
                ).setSubText("↓ ${formatSpeed(totalSpeed)}")
                .setProgress(100, (totalProgress * 100).toInt(), false)
                .setOngoing(true)
                .setGroupSummary(true)
                .setGroup(NOTIFICATION_GROUP_DOWNLOADS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(createOpenDownloadsIntent())
                .addAction(
                    android.R.drawable.ic_media_pause,
                    context.getString(R.string.pauseAll),
                    createActionIntent(TorrentActionReceiver.ACTION_PAUSE_ALL),
                ).addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.resumeAll),
                    createActionIntent(TorrentActionReceiver.ACTION_RESUME_ALL),
                ).build()
        }

        /** Group header when nothing is downloading: finished torrents being shared, or all paused. */
        private fun createIdleSummary(downloads: List<TorrentDownload>): Notification {
            val seeding = downloads.any { it.state == TorrentState.SEEDING }
            return NotificationCompat
                .Builder(context, TorrentNotificationPoster.CHANNEL_ID_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(
                    context.getString(if (seeding) R.string.torrentActivitySeeding else R.string.torrentActivityPaused),
                ).setContentText(context.getString(R.string.tap_to_manage_downloads))
                .setOngoing(true)
                .setGroupSummary(true)
                .setGroup(NOTIFICATION_GROUP_DOWNLOADS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(createOpenDownloadsIntent())
                .build()
        }

        /**
         * Update notification for download
         */
        public fun updateNotification(download: TorrentDownload) {
            // Skip building the notification entirely when the user disabled notifications
            if (!notificationManager.areNotificationsEnabled()) return
            val notification = createProgressNotification(download)
            notificationManager.notify(TorrentNotificationIds.forHash(download.hash), notification)
        }

        /**
         * Cancel notification
         */
        public fun cancel(notificationId: Int) {
            notificationManager.cancel(notificationId)
        }

        private fun getProgressText(download: TorrentDownload): String =
            when (download.state) {
                TorrentState.PAUSED -> context.getString(R.string.paused_state)
                TorrentState.COMPLETED -> context.getString(R.string.completed_state)
                TorrentState.SEEDING ->
                    "${context.getString(R.string.seeding_state)}  ↑ ${formatSpeed(download.uploadSpeed.toLong())}"
                TorrentState.DOWNLOADING_METADATA -> context.getString(R.string.metadata_state)
                TorrentState.CHECKING -> context.getString(R.string.checking_state)
                TorrentState.ERROR -> download.errorMessage ?: context.getString(R.string.error)
                else ->
                    buildString {
                        append("↓ ${formatSpeed(download.downloadSpeed.toLong())}")
                        append("  ↑ ${formatSpeed(download.uploadSpeed.toLong())}")
                        if (download.eta > 0L) {
                            append("  ${formatETA(download.eta)}")
                        }
                    }
            }

        // Same 1024-based units as the app screens (Formatter is SI: 276 MB here vs 263,6 MB in the card).
        private fun formatBytes(bytes: Long): String =
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .formatFileSize(bytes, context.resources)

        private fun formatSpeed(bytesPerSecond: Long): String =
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .formatSpeedBytes(bytesPerSecond, context.resources)

        private fun formatETA(seconds: Long): String =
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .formatEta(seconds, context.resources)

        private fun createActionIntent(
            action: String,
            hash: String? = null,
        ): PendingIntent {
            val intent =
                Intent(context, TorrentActionReceiver::class.java).apply {
                    this.action = action
                    if (hash != null) {
                        putExtra(TorrentActionReceiver.EXTRA_TORRENT_HASH, hash)
                    }
                }

            // Use unique request code to distinguish different hashes/actions
            val requestCode = TorrentNotificationIds.forAction(hash, action)

            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun createOpenDownloadsIntent(): PendingIntent {
            val intent =
                Intent(context, ComposeMainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse("jabook://downloads")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }

            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        public companion object {
            public const val NOTIFICATION_GROUP_DOWNLOADS: String = "torrent_downloads_group"
        }
    }
