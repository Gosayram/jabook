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

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.designsystem.component.CircularIconButton

/**
 * Primary playback control buttons: skip previous, seek backward, play/pause, seek forward, skip next.
 * Used in both portrait and landscape layouts.
 */
@Composable
internal fun PlayerPlaybackButtons(
    isPlaying: Boolean,
    rewindInterval: Int,
    forwardInterval: Int,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekBackward: () -> Unit,
    hasNextChapter: Boolean,
    hasPreviousChapter: Boolean,
    isCompact: Boolean,
    playPauseButtonScale: Float = 1f,
    playPauseIconScale: Float = 1f,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    onPrimaryColor: Color = MaterialTheme.colorScheme.onPrimary,
    modifier: Modifier = Modifier,
    contentColor: Color = LocalContentColor.current,
) = CompositionLocalProvider(LocalContentColor provides contentColor) {
    val skipButtonSize = if (isCompact) 56.dp else 64.dp
    val seekButtonSize = if (isCompact) 48.dp else 56.dp
    val playPauseButtonSize = if (isCompact) 72.dp else 80.dp
    val skipIconSize = if (isCompact) 40.dp else 48.dp
    val seekIconSize = if (isCompact) 32.dp else 40.dp
    val playPauseIconSize = if (isCompact) 40.dp else 48.dp

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularIconButton(
            icon = Icons.Filled.SkipPrevious,
            contentDescription = stringResource(R.string.previousChapter),
            onClick = onSkipPrevious,
            enabled = hasPreviousChapter,
            modifier = Modifier.size(skipButtonSize),
            size = skipIconSize,
        )

        SeekIntervalButton(
            seconds = rewindInterval,
            forward = false,
            contentDescription = stringResource(R.string.seekBackwardDescription, rewindInterval),
            onClick = onSeekBackward,
            modifier = Modifier.size(seekButtonSize),
            iconSize = seekIconSize,
        )

        Spacer(modifier = Modifier.width(16.dp))

        val playbackStateDescription =
            if (isPlaying) {
                stringResource(R.string.playbackStatePlaying)
            } else {
                stringResource(R.string.playbackStatePaused)
            }

        // ponytail: M3 Expressive press-scale — Rhythm pattern 0.96f spring MediumBouncy/StiffnessLow
        val pressInteractionSource = remember { MutableInteractionSource() }
        val isPressed by pressInteractionSource.collectIsPressedAsState()
        val pressScale by animateFloatAsState(
            targetValue = if (isPressed) 0.96f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
            label = "pressScale",
        )

        // State layers per M3 foundations/interaction/states/page.md:64 — 40dp layer in 48dp target
        // Hover 8% / Focus 10% / Press 10% / Drag 16% via StateLayerTokens; M3 ripple already uses these opacities
        // ponytail: custom overlay would be onPrimaryColor.copy(alpha = StateLayerTokens.HoverOpacity) etc.
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(playPauseButtonSize * 1.2f)
                    .graphicsLayer {
                        val s = playPauseButtonScale * pressScale
                        scaleX = s
                        scaleY = s
                    },
        ) {
            FilledIconButton(
                onClick = onPlayPause,
                interactionSource = pressInteractionSource,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .semantics {
                            stateDescription = playbackStateDescription
                        },
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = primaryColor,
                        contentColor = onPrimaryColor,
                    ),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription =
                        if (isPlaying) {
                            stringResource(R.string.pauseButton)
                        } else {
                            stringResource(R.string.playButton)
                        },
                    modifier =
                        Modifier
                            .size(playPauseIconSize * 1.2f)
                            .graphicsLayer {
                                scaleX = playPauseIconScale
                                scaleY = playPauseIconScale
                            },
                )
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        SeekIntervalButton(
            seconds = forwardInterval,
            forward = true,
            contentDescription = stringResource(R.string.seekForwardDescription, forwardInterval),
            onClick = onSeekForward,
            modifier = Modifier.size(seekButtonSize),
            iconSize = seekIconSize,
        )

        CircularIconButton(
            icon = Icons.Filled.SkipNext,
            contentDescription = stringResource(R.string.nextChapter),
            onClick = onSkipNext,
            enabled = hasNextChapter,
            modifier = Modifier.size(skipButtonSize),
            size = skipIconSize,
        )
    }
}

/** Circular-arrow seek button with the interval inside, mirrored for forward. */
@Composable
private fun SeekIntervalButton(
    seconds: Int,
    forward: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Filled.Replay,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize).graphicsLayer { if (forward) scaleX = -1f },
            )
            Text(
                text = seconds.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}
