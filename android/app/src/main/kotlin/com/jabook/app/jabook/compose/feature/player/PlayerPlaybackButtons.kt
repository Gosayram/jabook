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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.feature.festive.snowy

/**
 * Primary transport: previous chapter, seek back, play/pause, seek forward, next chapter.
 * M3 Expressive styling: tonal pill buttons that squeeze on press, and a Play button that
 * morphs from a circle (paused) to a rounded square (playing).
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
) {
    val pillWidth = if (isCompact) 60.dp else 68.dp
    val pillHeight = if (isCompact) 52.dp else 56.dp
    val pillColor = contentColor.copy(alpha = 0.10f)
    val festiveColors = com.jabook.app.jabook.compose.feature.festive.LocalFestive.current.showColors
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillButton(
            snowKey = "player_prev",
            onClick = onSkipPrevious,
            enabled = hasPreviousChapter,
            width = pillWidth,
            modifier = Modifier.weight(1f),
            height = pillHeight,
            containerColor = pillColor,
            contentColor = contentColor,
        ) {
            Icon(Icons.Filled.SkipPrevious, stringResource(R.string.previousChapter), Modifier.size(28.dp))
        }
        PillButton(
            snowKey = "player_rewind",
            onClick = onSeekBackward,
            modifier = Modifier.weight(1f),
            width = pillWidth,
            height = pillHeight,
            containerColor = pillColor,
            contentColor = contentColor,
        ) {
            SeekIntervalIcon(rewindInterval, forward = false, stringResource(R.string.seekBackwardDescription, rewindInterval))
        }
        PlayPauseButton(
            isPlaying = isPlaying,
            onClick = onPlayPause,
            width = if (isCompact) 88.dp else 96.dp,
            height = if (isCompact) 70.dp else 76.dp,
            // Winter look: the gold bauble of the mini player, not the cover-tinted accent.
            containerColor = if (festiveColors) MaterialTheme.colorScheme.tertiary else primaryColor,
            contentColor = if (festiveColors) MaterialTheme.colorScheme.onTertiary else onPrimaryColor,
            externalScale = playPauseButtonScale,
            modifier = Modifier.weight(1.4f),
            iconScale = playPauseIconScale,
        )
        PillButton(
            snowKey = "player_forward",
            onClick = onSeekForward,
            modifier = Modifier.weight(1f),
            width = pillWidth,
            height = pillHeight,
            containerColor = pillColor,
            contentColor = contentColor,
        ) {
            SeekIntervalIcon(forwardInterval, forward = true, stringResource(R.string.seekForwardDescription, forwardInterval))
        }
        PillButton(
            snowKey = "player_next",
            onClick = onSkipNext,
            enabled = hasNextChapter,
            width = pillWidth,
            modifier = Modifier.weight(1f),
            height = pillHeight,
            containerColor = pillColor,
            contentColor = contentColor,
        ) {
            Icon(Icons.Filled.SkipNext, stringResource(R.string.nextChapter), Modifier.size(28.dp))
        }
    }
}

@Composable
private fun PillButton(
    snowKey: String,
    onClick: () -> Unit,
    width: Dp,
    height: Dp,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bouncy = spring<Dp>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
    val widthFraction by animateFloatAsState(if (pressed) 0.85f else 1f, label = "pillWidth")
    val corner by animateDpAsState(if (pressed) height / 3 else height / 2, bouncy, label = "pillCorner")
    Box(modifier.widthIn(max = width).height(height).snowy(snowKey, height / 2), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interaction,
            shape = RoundedCornerShape(corner),
            color = containerColor,
            contentColor = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
            modifier = Modifier.fillMaxWidth(widthFraction).height(height),
        ) {
            Box(contentAlignment = Alignment.Center) { content() }
        }
    }
}

@Composable
private fun PlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    width: Dp,
    height: Dp,
    containerColor: Color,
    contentColor: Color,
    externalScale: Float,
    iconScale: Float,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "playPress",
    )
    // Circle while paused, rounded square while playing (Pixel / M3 Expressive media morph).
    val corner by animateDpAsState(
        targetValue = if (isPlaying) 26.dp else height / 2,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "playCorner",
    )
    val stateLabel = stringResource(if (isPlaying) R.string.playbackStatePlaying else R.string.playbackStatePaused)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(corner),
        color = containerColor,
        contentColor = contentColor,
        modifier =
            modifier
                .widthIn(max = width)
                .height(height)
                .graphicsLayer {
                    val s = externalScale * pressScale
                    scaleX = s
                    scaleY = s
                }.snowy("player_play", height / 2)
                .semantics { stateDescription = stateLabel },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.pauseButton else R.string.playButton),
                modifier =
                    Modifier.size(38.dp).graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    },
            )
        }
    }
}

/** Circular arrow with the interval inside, mirrored for forward. */
@Composable
private fun SeekIntervalIcon(
    seconds: Int,
    forward: Boolean,
    contentDescription: String,
) {
    // Part of a fixed-size icon: with a large system font the digits ran over the ring
    val digitSize = with(LocalDensity.current) { 9.dp.toSp() }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.semantics { this.contentDescription = contentDescription }) {
        Icon(
            imageVector = Icons.Filled.Replay,
            contentDescription = null,
            modifier = Modifier.size(30.dp).graphicsLayer { if (forward) scaleX = -1f },
        )
        Text(
            text = seconds.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = digitSize, fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}
