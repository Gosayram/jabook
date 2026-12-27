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

package com.jabook.app.jabook.compose.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R

public data class PlayerStats(
    val audioFormat: String = "",
    val bitrate: String = "",
    val sampleRate: String = "",
    val channelLayout: String = "",
    val bufferHealth: String = "0s",
    val audioSessionId: String = "",
    val decoderName: String = "",
    val droppedFrames: Int = 0,
    val isStreaming: Boolean = false,
    val isAudioOffloaded: Boolean = false,
    val audioQuality: com.jabook.app.jabook.audio.AudioQualityInfo? = null,
)

@Composable
public fun StatsOverlay(
    stats: PlayerStats,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.75f))
                .clickable(onClickLabel = stringResource(R.string.close), onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(0.9f)
                    .background(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(16.dp),
                    ).pointerInput(Unit) { detectTapGestures { } } // swallow taps; not a button
                    .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(
                    text = stringResource(R.string.statsForNerds),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            stats.audioQuality?.let { quality ->
                com.jabook.app.jabook.compose.designsystem.component.QualityBadge(
                    audioQuality = quality,
                    showTierLabel = true,
                    large = true,
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (quality.tier == com.jabook.app.jabook.audio.QualityTier.LOW) {
                    Text(
                        text = stringResource(R.string.lowQualityWarning),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            StatItem(label = stringResource(R.string.audioFormat), value = stats.audioFormat)
            StatItem(label = stringResource(R.string.bitrate), value = stats.bitrate)
            StatItem(label = stringResource(R.string.sampleRate), value = stats.sampleRate)
            StatItem(label = stringResource(R.string.channelLayout), value = stats.channelLayout)
            StatItem(label = stringResource(R.string.decoder), value = stats.decoderName)
            StatItem(
                label = stringResource(R.string.bufferHealth),
                value =
                    if (stats.isStreaming) {
                        stringResource(R.string.statsBufferStreaming, stats.bufferHealth)
                    } else {
                        stringResource(R.string.statsBufferLocal, stats.bufferHealth)
                    },
            )
            StatItem(label = stringResource(R.string.audioSessionId), value = stats.audioSessionId)
            StatItem(
                label = stringResource(R.string.audioOffload),
                value = if (stats.isAudioOffloaded) stringResource(R.string.activeStatus) else stringResource(R.string.disabledStatus),
            )

            if (stats.droppedFrames > 0) {
                StatItem(
                    label = stringResource(R.string.droppedFrames),
                    value = stats.droppedFrames.toString(),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun StatItem(
    label: String,
    value: String,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    if (value.isBlank()) return // the player did not report it
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
    }
}
