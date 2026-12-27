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

package com.jabook.app.jabook.compose.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.data.torrent.TorrentNotificationManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Handles notification action button clicks for torrent downloads
 */
@AndroidEntryPoint
public class TorrentActionReceiver : BroadcastReceiver() {
    @Inject
    public lateinit var torrentManager: TorrentManager

    @Inject
    public lateinit var notificationManager: TorrentNotificationManager

    @Inject
    public lateinit var loggerFactory: LoggerFactory

    private val logger by lazy { loggerFactory.get("TorrentActionReceiver") }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val hash = intent.getStringExtra(EXTRA_TORRENT_HASH)

        when (intent.action) {
            ACTION_PAUSE_TORRENT -> {
                hash?.let {
                    torrentManager.pauseTorrent(it)
                    updateNotification(it)
                    logger.i { "Paused torrent: $it" }
                }
            }

            ACTION_RESUME_TORRENT -> {
                hash?.let {
                    torrentManager.resumeTorrent(it)
                    updateNotification(it)
                    logger.i { "Resumed torrent: $it" }
                }
            }

            ACTION_STOP_TORRENT -> {
                hash?.let {
                    torrentManager.stopTorrent(it, deleteFiles = false)
                    notificationManager.cancel(
                        com.jabook.app.jabook.compose.data.torrent.TorrentNotificationIds
                            .forHash(it),
                    )
                    logger.i { "Stopped torrent: $it" }
                }
            }

            ACTION_CANCEL_TORRENT -> {
                hash?.let {
                    // deleteRecursively() on a downloaded audiobook can touch
                    // hundreds of files — must stay off the main thread
                    // (broadcast window is ~10s before ANR).
                    val pendingResult = goAsync()
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            // It may have finished while the notification was open: a complete book is kept.
                            val finished = torrentManager.downloadsFlow.value[it]?.isCompleted == true
                            torrentManager.removeTorrent(it, deleteFiles = !finished)
                            notificationManager.cancel(
                                com.jabook.app.jabook.compose.data.torrent.TorrentNotificationIds
                                    .forHash(it),
                            )
                            logger.i { "Cancelled torrent: $it" }
                        } catch (e: Exception) {
                            logger.e({ "Failed to cancel torrent: $it" }, e)
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }

            ACTION_PAUSE_ALL -> {
                torrentManager.pauseAll()
                logger.i { "Paused all torrents" }
            }

            ACTION_RESUME_ALL -> {
                torrentManager.resumeAll()
                logger.i { "Resumed all torrents" }
            }
        }
    }

    private fun updateNotification(hash: String) {
        torrentManager.getDownload(hash)?.let { download ->
            notificationManager.updateNotification(download)
        }
    }

    public companion object {
        public const val ACTION_PAUSE_TORRENT: String = "org.jabook.ACTION_PAUSE_TORRENT"
        public const val ACTION_RESUME_TORRENT: String = "org.jabook.ACTION_RESUME_TORRENT"
        public const val ACTION_STOP_TORRENT: String = "org.jabook.ACTION_STOP_TORRENT"
        public const val ACTION_CANCEL_TORRENT: String = "org.jabook.ACTION_CANCEL_TORRENT"
        public const val ACTION_PAUSE_ALL: String = "org.jabook.ACTION_PAUSE_ALL"
        public const val ACTION_RESUME_ALL: String = "org.jabook.ACTION_RESUME_ALL"
        public const val EXTRA_TORRENT_HASH: String = "torrent_hash"
    }
}
