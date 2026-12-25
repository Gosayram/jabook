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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.domain.model.SleepTimerState
import com.jabook.app.jabook.compose.feature.festive.snowy

/**
 * Secondary player actions — Speed | Sleep Timer | Chapters | Bookmarks — as one quiet row of
 * icon-over-label items so they don't compete with Play. Level 3 actions live in overflow.
 */
@Composable
internal fun PlayerControlRow(
    isCompact: Boolean,
    playbackSpeedLabel: String,
    sleepTimerState: SleepTimerState,
    bookmarkCount: Int = 0,
    speedButtonInteractionSource: MutableInteractionSource,
    onSpeedButtonClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onChaptersClick: () -> Unit,
    onBookmarksClick: () -> Unit,
    modifier: Modifier = Modifier,
    showChapters: Boolean = true,
    showLabels: Boolean = true,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    activeColor: Color = MaterialTheme.colorScheme.primary,
) {
    val sleepTimerLabel =
        when (sleepTimerState) {
            is SleepTimerState.Active -> formatSleepTimerRemaining(sleepTimerState.remainingSeconds)
            SleepTimerState.EndOfChapter -> stringResource(R.string.endOfChapterLabel)
            is SleepTimerState.EndOfTrack -> stringResource(R.string.endOfTrackLabel)
            // "Таймер сна" did not fit the button on a 360 dp phone and lost its second word without an ellipsis.
            SleepTimerState.Idle -> stringResource(R.string.timerLabel)
        }
    val iconSize = if (isCompact) 24.dp else 26.dp
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlayerActionItem(
            icon = Icons.Filled.Speed,
            label = playbackSpeedLabel,
            color = if (playbackSpeedLabel != "1x") activeColor else contentColor,
            active = playbackSpeedLabel != "1x",
            iconSize = iconSize,
            onClick = onSpeedButtonClick,
            snowKey = "player_speed",
            interactionSource = speedButtonInteractionSource,
            modifier = Modifier.weight(1f),
            showLabel = showLabels,
        )
        PlayerActionItem(
            icon = if (sleepTimerState is SleepTimerState.Idle) Icons.Outlined.Timer else Icons.Filled.Timer,
            label = sleepTimerLabel,
            color = if (sleepTimerState is SleepTimerState.Idle) contentColor else activeColor,
            active = sleepTimerState !is SleepTimerState.Idle,
            iconSize = iconSize,
            onClick = onSleepTimerClick,
            snowKey = "player_timer",
            modifier = Modifier.weight(1f),
            showLabel = showLabels,
        )
        if (showChapters) {
            PlayerActionItem(
                icon = Icons.AutoMirrored.Filled.List,
                label = stringResource(R.string.chaptersLabel),
                color = contentColor,
                iconSize = iconSize,
                onClick = onChaptersClick,
                snowKey = "player_chapters",
                modifier = Modifier.weight(1f),
                showLabel = showLabels,
            )
        }
        PlayerActionItem(
            icon = if (bookmarkCount > 0) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            label = stringResource(R.string.bookmarks),
            color = contentColor,
            iconSize = iconSize,
            onClick = onBookmarksClick,
            snowKey = "player_bookmarks",
            modifier = Modifier.weight(1f),
            showLabel = showLabels,
        )
    }
}

@Composable
private fun PlayerActionItem(
    snowKey: String,
    icon: ImageVector,
    label: String,
    color: Color,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    showLabel: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier =
            modifier
                .heightIn(min = if (showLabel) 58.dp else 48.dp)
                .snowy(snowKey, 20.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(color.copy(alpha = if (active) 0.18f else 0.08f))
                .clickable(
                    interactionSource = source,
                    indication = ripple(),
                    role = Role.Button,
                    onClick = onClick,
                ).padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        // Without a visible label the icon itself carries the name for TalkBack.
        Icon(imageVector = icon, contentDescription = if (showLabel) null else label, tint = color, modifier = Modifier.size(iconSize))
        if (showLabel) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum", letterSpacing = 0.sp),
                color = color,
                maxLines = 1,
                // Wrapping hid the second word ("End of chapter" -> "End of") instead of shrinking the text.
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
