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

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.data.torrent.TorrentState
import com.jabook.app.jabook.compose.designsystem.component.ThinProgressBar
import com.jabook.app.jabook.compose.feature.festive.snowy

/**
 * Download item component with progress and actions
 */
@Composable
public fun TorrentDownloadItem(
    download: TorrentDownload,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onItemClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = download.name.ifBlank { download.hash.take(16) }
    Card(
        onClick = onItemClick,
        modifier =
            modifier
                .fillMaxWidth()
                .snowy("download_${download.hash}", 12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
        ) {
            // Title and state
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = download.name.ifBlank { download.hash.take(16) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Narrator metadata under title
                    if (!download.narrator.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.downloadNarratedBy, download.narrator),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    if (download.state == TorrentState.STREAMING) {
                        StreamingBadge()
                    } else {
                        StateBadge(state = download.state)
                    }
                }

                // Actions
                Row {
                    // Pause/Resume button
                    if (download.state in
                        listOf(
                            TorrentState.DOWNLOADING,
                            TorrentState.SEEDING,
                            TorrentState.STREAMING,
                        )
                    ) {
                        IconButton(onClick = onPauseClick) {
                            Icon(
                                imageVector = Icons.Default.Pause,
                                contentDescription = "${stringResource(R.string.pause_download)}, $displayName",
                            )
                        }
                    } else if (download.state == TorrentState.PAUSED) {
                        IconButton(onClick = onResumeClick) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "${stringResource(R.string.resume_download)}, $displayName",
                            )
                        }
                    } else if (download.state == TorrentState.ERROR) {
                        // ERROR was a dead end (only delete); retry re-adds and re-checks the files on disk
                        IconButton(onClick = onResumeClick) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "${stringResource(R.string.retry)}, $displayName",
                            )
                        }
                    }

                    // Delete button
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "${stringResource(R.string.delete_download)}, $displayName",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Progress bar (hidden for queued)
            if (download.state != TorrentState.QUEUED) {
                ThinProgressBar(
                    progress = download.progress,
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    progressColor =
                        if (download.state == TorrentState.PAUSED) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                )

                Spacer(Modifier.height(8.dp))

                // Stats row (hidden for queued)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Progress percentage (muted for paused)
                    Text(
                        text = "${(download.progress.coerceIn(0f, 1f) * 100).toInt()}%",
                        style =
                            MaterialTheme.typography.bodyMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        color =
                            if (download.state == TorrentState.PAUSED) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )

                    // Download speed
                    if (download.state == TorrentState.DOWNLOADING) {
                        Text(
                            text = "↓ ${formatSpeed(download.downloadSpeed.toLong())}/s",
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    // Upload speed
                    if (download.uploadSpeed > 0) {
                        Text(
                            text = "↑ ${formatSpeed(download.uploadSpeed.toLong())}/s",
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }

                    // ETA
                    if (download.eta > 0 &&
                        download.state in
                        listOf(
                            TorrentState.DOWNLOADING,
                            TorrentState.STREAMING,
                        )
                    ) {
                        Text(
                            text = formatEta(download.eta),
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (download.totalSize > 0L || download.totalAudioFiles > 0) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (download.totalSize > 0L) {
                            Text(
                                text = "${formatBytes(download.downloadedSize)} / ${formatBytes(download.totalSize)}",
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontFeatureSettings = "tnum",
                                    ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // Chapter download progress (14/24 глав)
                        if (download.totalAudioFiles > 0) {
                            Text(
                                text =
                                    stringResource(
                                        R.string.downloadChaptersProgress,
                                        download.completedAudioFiles,
                                        download.totalAudioFiles,
                                    ),
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontFeatureSettings = "tnum",
                                    ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Peers/Seeds info (hidden for queued)
                if (download.state in
                    listOf(
                        TorrentState.DOWNLOADING,
                        TorrentState.SEEDING,
                        TorrentState.STREAMING,
                    )
                ) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text =
                            stringResource(
                                R.string.peers_seeds,
                                download.numPeers,
                                download.numSeeds,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun formatBytes(bytes: Long): String = formatBytes(bytes, LocalContext.current.resources)

internal fun formatBytes(
    bytes: Long,
    resources: Resources,
): String =
    com.jabook.app.jabook.compose.core.util.UiFormatters
        .formatFileSize(bytes, resources)

/**
 * Streaming badge — shown when playback-while-downloading is active.
 */
@Composable
private fun StreamingBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(6.dp)
                        .background(MaterialTheme.colorScheme.tertiary, CircleShape),
            )
            // ponytail: labelSmallEmphasized ceiling — swap to EmphasizedTypography.labelSmall when streaming badge needs more prominence
            Text(
                text = stringResource(R.string.streamingLabel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

/**
 * State badge component with icon and label
 */
@Composable
@Suppress("DEPRECATION")
private fun StateBadge(
    state: TorrentState,
    modifier: Modifier = Modifier,
) {
    val badgeInfo =
        when (state) {
            TorrentState.DOWNLOADING ->
                Triple(
                    stringResource(R.string.downloading_state),
                    MaterialTheme.colorScheme.primary,
                    Icons.Filled.Download,
                )

            TorrentState.PAUSED ->
                Triple(
                    stringResource(R.string.paused_state),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    Icons.Filled.Close,
                )

            TorrentState.COMPLETED,
            TorrentState.FINISHED,
            ->
                Triple(
                    stringResource(R.string.completed_state),
                    MaterialTheme.colorScheme.tertiary,
                    Icons.Filled.CheckCircle,
                )

            TorrentState.ERROR ->
                Triple(
                    stringResource(R.string.error_state),
                    MaterialTheme.colorScheme.error,
                    Icons.Filled.Close,
                )

            TorrentState.SEEDING ->
                Triple(
                    stringResource(R.string.seeding_state),
                    MaterialTheme.colorScheme.tertiary,
                    Icons.Filled.CheckCircle,
                )

            TorrentState.STREAMING ->
                Triple(
                    stringResource(R.string.streaming_state),
                    MaterialTheme.colorScheme.secondary,
                    Icons.Filled.PlayArrow,
                )

            TorrentState.CHECKING,
            TorrentState.DOWNLOADING_METADATA,
            TorrentState.QUEUED,
            ->
                Triple(
                    stringResource(
                        when (state) {
                            TorrentState.CHECKING -> R.string.checking_state
                            TorrentState.DOWNLOADING_METADATA -> R.string.metadata_state
                            else -> R.string.queued_state
                        },
                    ),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    Icons.Filled.Info,
                )

            TorrentState.STOPPED ->
                Triple(
                    stringResource(R.string.stopped_state),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    Icons.Filled.Close,
                )
        }

    val (text, color, icon) = badgeInfo

    Surface(
        shape = RoundedCornerShape(4.dp),
        color = color.copy(alpha = 0.12f),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = color,
            )
            // ponytail: StateBadge labelSmallEmphasized — wire EmphasizedTypography.labelSmall when badge emphasis needed beyond QualityBadge
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = color,
            )
        }
    }
}

/**
 * Format speed in human-readable format
 */
@Composable
private fun formatSpeed(bytesPerSecond: Long): String = formatSpeed(bytesPerSecond, LocalContext.current.resources)

internal fun formatSpeed(
    bytesPerSecond: Long,
    resources: Resources,
): String =
    com.jabook.app.jabook.compose.core.util.UiFormatters
        .formatFileSize(bytesPerSecond, resources)

/**
 * Format ETA in human-readable format
 */
@Composable
private fun formatEta(seconds: Long): String = formatEta(seconds, LocalContext.current.resources)

internal fun formatEta(
    seconds: Long,
    resources: Resources,
): String {
    // Handle invalid ETA values
    if (seconds < 0) {
        return "--" // Unknown ETA
    }

    val safeSeconds = seconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3600
    val minutes = (safeSeconds % 3600) / 60

    return when {
        hours > 0 -> resources.getString(R.string.duration_hm, hours, minutes)
        minutes > 0 -> resources.getString(R.string.eta_approx_min, minutes)
        else -> resources.getString(R.string.duration_less_minute)
    }
}
