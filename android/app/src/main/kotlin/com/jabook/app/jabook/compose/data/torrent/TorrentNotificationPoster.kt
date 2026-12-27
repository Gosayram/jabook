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
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.ComposeMainActivity

/**
 * Posts the download notifications (host, group summary, one per torrent) for whichever
 * component keeps downloads running: [TorrentDownloadService] or [TorrentTransferJobService].
 * Not thread-safe: call from the main thread.
 */
internal class TorrentNotificationPoster(
    private val context: Context,
    private val notificationManager: TorrentNotificationManager,
) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val postedIds = mutableSetOf<Int>()
    private val pausedIds = mutableSetOf<Int>()

    /** The host notification the service / job is attached to. Creates the channel first. */
    fun hostNotification(): Notification {
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID_DOWNLOADS,
                context.getString(R.string.torrent_downloads),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.torrent_downloads_channel_description)
                setShowBadge(false)
            },
        )
        val intent =
            Intent(context, ComposeMainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val pendingIntent =
            PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat
            .Builder(context, CHANNEL_ID_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(context.getString(R.string.torrent_service_running))
            .setContentText(context.getString(R.string.tap_to_manage_downloads))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            // The system may show it after the first summary (same id): in the group it stays behind the torrents' cards.
            .setGroup(TorrentNotificationManager.NOTIFICATION_GROUP_DOWNLOADS)
            .setGroupSummary(true)
            .build()
    }

    /** Summary plus one notification per torrent; cancels those of removed torrents. */
    fun update(downloads: Map<String, TorrentDownload>) {
        // The last download removed: its ongoing (undismissable) notification and the group summary must go too.
        if (downloads.isEmpty()) {
            cancelTorrentNotifications()
            nm.notify(NOTIFICATION_ID_HOST, hostNotification())
            return
        }
        // The group summary replaces the host notification's text: a separate "service is running" one said nothing.
        nm.notify(NOTIFICATION_ID_HOST, notificationManager.createSummaryNotification(downloads.values.toList()))
        val currentIds = mutableSetOf<Int>()
        pausedIds.clear()
        downloads.forEach { (hash, download) ->
            val id = TorrentNotificationIds.forHash(hash)
            nm.notify(id, notificationManager.createProgressNotification(download))
            currentIds.add(id)
            if (download.state == TorrentState.PAUSED && !download.isCompleted) pausedIds.add(id)
        }
        (postedIds - currentIds).forEach { nm.cancel(it) }
        postedIds.clear()
        postedIds.addAll(currentIds)
    }

    /**
     * Call when the hosting component is going away, after it has left the foreground. Unfinished paused torrents keep
     * their (dismissable) card: it has the Resume button, and pausing used to take that button away with it.
     */
    fun cancelAll() {
        (postedIds - pausedIds).forEach { nm.cancel(it) }
        postedIds.clear()
        // An update posted right before the stop may land after the system has removed this one.
        nm.cancel(NOTIFICATION_ID_HOST)
    }

    private fun cancelTorrentNotifications() {
        postedIds.forEach { nm.cancel(it) }
        postedIds.clear()
    }

    companion object {
        const val CHANNEL_ID_DOWNLOADS: String = "torrent_downloads"
        const val NOTIFICATION_ID_HOST: Int = 1000
    }
}
