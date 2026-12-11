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

import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.error
import coil3.request.placeholder
import coil3.request.transformations
import coil3.transform.RoundedCornersTransformation
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.theme.LocalJabookMotionScheme
import com.jabook.app.jabook.compose.core.theme.SurfaceElevationTokens
import com.jabook.app.jabook.compose.core.util.HapticManager
import com.jabook.app.jabook.compose.core.util.rememberReduceMotion
import com.jabook.app.jabook.compose.designsystem.component.CircularIconButton
import com.jabook.app.jabook.compose.designsystem.component.CircularIconButtonStyle
import com.jabook.app.jabook.compose.designsystem.component.ThinProgressBar
import com.jabook.app.jabook.ui.theme.JabookTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Shared empty flows so default parameters keep a stable identity across recompositions. */
private val NoPosition: StateFlow<Long> = MutableStateFlow(0L)
private val NoDuration: StateFlow<Long> = MutableStateFlow(0L)

/**
 * Mini player component displayed above bottom navigation.
 *
 * Floating bar with music-app gestures (each also exposed as an accessibility action):
 * - tap or swipe up: open the full player
 * - swipe left / right: next / previous chapter (mirrored in RTL)
 * - swipe down: hide the mini player (the caller offers undo)
 * - play/pause morphs its shape (round when paused, squircle when playing)
 * - the progress wave moves only while playing
 *
 * @param coverUrl Cover model for Coil: URL or local file (see CoverUtils.getCoverModel)
 * @param title Book title
 * @param author Book author
 * @param isPlaying Whether audio is playing
 * @param onPlayPauseClick Callback for play/pause button
 * @param onMiniPlayerClick Callback when mini player card is clicked
 * @param onDismiss Callback when mini player is dismissed via the accessibility action
 * @param modifier Modifier
 */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
public fun MiniPlayer(
    coverUrl: Any?,
    title: String,
    author: String,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onMiniPlayerClick: () -> Unit,
    onNextClick: () -> Unit = {},
    onPreviousClick: () -> Unit = {},
    hasNextChapter: Boolean = true,
    hasPreviousChapter: Boolean = true,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    currentPositionMs: StateFlow<Long> = NoPosition,
    durationMs: StateFlow<Long> = NoDuration,
    // ponytail: shared transition — same key as PlayerScreen ("cover_${bookId}") for cover morph
    bookId: String? = null,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
    val motionScheme = LocalJabookMotionScheme.current
    val currentPosition by currentPositionMs.collectAsStateWithLifecycle()
    val duration by durationMs.collectAsStateWithLifecycle()
    val progress = if (duration > 0) currentPosition.toFloat() / duration else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "miniPlayerProgress",
    )
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnMiniPlayerClick by rememberUpdatedState(onMiniPlayerClick)
    val currentOnNextClick by rememberUpdatedState(onNextClick)
    val currentOnPreviousClick by rememberUpdatedState(onPreviousClick)
    val dismissActionLabel = stringResource(R.string.dismissAction)
    val nextChapterActionLabel = stringResource(R.string.nextChapter)
    val previousChapterActionLabel = stringResource(R.string.previousChapter)

    val reduceMotion = rememberReduceMotion()
    val hapticFeedback = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val swipeThresholds =
        with(density) { MiniPlayerSwipeThresholds(horizontal = 72.dp.toPx(), up = 40.dp.toPx(), down = 56.dp.toPx()) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    val gestureScope = rememberCoroutineScope()
    val currentHasNext by rememberUpdatedState(hasNextChapter)
    val currentHasPrevious by rememberUpdatedState(hasPreviousChapter)
    val openActionLabel = stringResource(R.string.openPlayer)

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                // Floating card: inset from the screen edges like current music apps.
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .graphicsLayer {
                    translationX = offsetX.value
                    translationY = offsetY.value
                    alpha = 1f - (offsetY.value / (swipeThresholds.down * 3f)).coerceIn(0f, 0.6f)
                }.pointerInput(isRtl) {
                    detectDragGestures(
                        onDragEnd = {
                            val action = miniPlayerSwipeAction(offsetX.value, offsetY.value, swipeThresholds, isRtl)
                            val allowed =
                                when (action) {
                                    MiniPlayerSwipeAction.NEXT -> currentHasNext
                                    MiniPlayerSwipeAction.PREVIOUS -> currentHasPrevious
                                    else -> true
                                }
                            if (action != MiniPlayerSwipeAction.NONE && allowed) {
                                HapticManager.performGesture(hapticFeedback)
                                when (action) {
                                    MiniPlayerSwipeAction.NEXT -> currentOnNextClick()
                                    MiniPlayerSwipeAction.PREVIOUS -> currentOnPreviousClick()
                                    MiniPlayerSwipeAction.OPEN -> currentOnMiniPlayerClick()
                                    MiniPlayerSwipeAction.DISMISS -> currentOnDismiss()
                                    MiniPlayerSwipeAction.NONE -> Unit
                                }
                            }
                            gestureScope.launch { offsetX.animateTo(0f) }
                            gestureScope.launch { offsetY.animateTo(0f) }
                        },
                        onDragCancel = {
                            gestureScope.launch { offsetX.animateTo(0f) }
                            gestureScope.launch { offsetY.animateTo(0f) }
                        },
                    ) { change, drag ->
                        change.consume()
                        // Lock to the dominant axis so a sloppy swipe does one thing; resist upward travel.
                        if (abs(offsetX.value) >= abs(offsetY.value)) {
                            gestureScope.launch { offsetX.snapTo(offsetX.value + drag.x) }
                        }
                        if (abs(offsetY.value) >= abs(offsetX.value)) {
                            val dy = if (offsetY.value + drag.y < 0f) drag.y * 0.4f else drag.y
                            gestureScope.launch { offsetY.snapTo(offsetY.value + dy) }
                        }
                    }
                }.semantics {
                    customActions =
                        listOf(
                            CustomAccessibilityAction(dismissActionLabel) {
                                currentOnDismiss()
                                true
                            },
                            CustomAccessibilityAction(nextChapterActionLabel) {
                                if (hasNextChapter) currentOnNextClick()
                                true
                            },
                            CustomAccessibilityAction(previousChapterActionLabel) {
                                if (hasPreviousChapter) currentOnPreviousClick()
                                true
                            },
                        )
                }.clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClickLabel = openActionLabel, onClick = currentOnMiniPlayerClick),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = SurfaceElevationTokens.Level3,
    ) {
        Column {
            // Cover image with rounded corners
            val context = LocalContext.current
            val displayDensity = context.resources.displayMetrics.density
            val cornerRadiusPx = 8f * displayDensity // 8dp rounded corners for mini player
            val surfaceVariantArgb = MaterialTheme.colorScheme.surfaceVariant.toArgb()
            val imageRequest =
                remember(coverUrl, context, surfaceVariantArgb) {
                    ImageRequest
                        .Builder(context)
                        .data(coverUrl)
                        .crossfade(true)
                        .placeholder(ColorDrawable(surfaceVariantArgb))
                        .error(ColorDrawable(surfaceVariantArgb))
                        .transformations(RoundedCornersTransformation(cornerRadiusPx))
                        .build()
                }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val coverModifier =
                    if (
                        sharedTransitionScope != null &&
                        animatedVisibilityScope != null &&
                        bookId != null
                    ) {
                        with(sharedTransitionScope) {
                            Modifier
                                .size(48.dp)
                                .sharedElement(
                                    sharedContentState = rememberSharedContentState(key = "cover_$bookId"),
                                    animatedVisibilityScope = animatedVisibilityScope,
                                )
                        }
                    } else {
                        Modifier.size(48.dp)
                    }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    modifier = coverModifier,
                    contentScale = ContentScale.Crop,
                    placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
                    error = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
                )

                Spacer(modifier = Modifier.width(12.dp))

                // Title and author
                Column(
                    modifier = Modifier.weight(1f),
                ) {
                    // One calm line; long titles scroll while playing instead of growing the bar.
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = if (isPlaying && !reduceMotion) TextOverflow.Clip else TextOverflow.Ellipsis,
                        modifier = if (isPlaying && !reduceMotion) Modifier.basicMarquee(initialDelayMillis = 2_000) else Modifier,
                    )
                    if (author.isNotBlank()) {
                        Text(
                            text = author,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Max 2 actions (play/pause + next); previous is a swipe right or an accessibility action.
                // Expressive toggle: the button morphs round <-> squircle with the playing state.
                FilledIconToggleButton(
                    checked = isPlaying,
                    onCheckedChange = { onPlayPauseClick() },
                    shapes = IconButtonDefaults.toggleableShapes(),
                    // Primary in both states (the unchecked default washed out on the bar); only the shape morphs.
                    colors =
                        IconButtonDefaults.filledIconToggleButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            checkedContainerColor = MaterialTheme.colorScheme.primary,
                            checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                CircularIconButton(
                    icon = Icons.Filled.SkipNext,
                    contentDescription = stringResource(R.string.nextChapter),
                    onClick = onNextClick,
                    style = CircularIconButtonStyle.DEFAULT,
                    enabled = hasNextChapter,
                    size = 24.dp,
                )
            }

            // Progress indicator
            ThinProgressBar(
                progress = animatedProgress,
                // Inset from the rounded card edge so the wave is not clipped.
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                progressColor = MaterialTheme.colorScheme.primary,
                moving = isPlaying && !reduceMotion,
            )
        }
    }
}

/** Distances a swipe must travel, in px. */
internal data class MiniPlayerSwipeThresholds(
    val horizontal: Float,
    val up: Float,
    val down: Float,
)

internal enum class MiniPlayerSwipeAction { NONE, NEXT, PREVIOUS, OPEN, DISMISS }

/** Decides what a finished mini player drag does: the dominant axis wins; LTR swipe left is "next". */
internal fun miniPlayerSwipeAction(
    dx: Float,
    dy: Float,
    thresholds: MiniPlayerSwipeThresholds,
    isRtl: Boolean,
): MiniPlayerSwipeAction =
    if (abs(dx) >= abs(dy)) {
        when {
            abs(dx) < thresholds.horizontal -> MiniPlayerSwipeAction.NONE
            (dx < 0f) != isRtl -> MiniPlayerSwipeAction.NEXT
            else -> MiniPlayerSwipeAction.PREVIOUS
        }
    } else {
        when {
            dy <= -thresholds.up -> MiniPlayerSwipeAction.OPEN
            dy >= thresholds.down -> MiniPlayerSwipeAction.DISMISS
            else -> MiniPlayerSwipeAction.NONE
        }
    }

@Preview(name = "MiniPlayer Large Font", fontScale = 1.5f, showBackground = true)
@Preview(name = "MiniPlayer Huge Font", fontScale = 2.0f, showBackground = true)
@Composable
private fun MiniPlayerFontScalePreview() {
    JabookTheme {
        MiniPlayer(
            coverUrl = null,
            title = "Очень длинное название аудиокниги для проверки адаптивности в мини-плеере",
            author = "Очень длинное имя автора",
            isPlaying = true,
            onPlayPauseClick = {},
            onMiniPlayerClick = {},
        )
    }
}

/**
 * Animated container for MiniPlayer with slide-in/out animations.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
public fun AnimatedMiniPlayer(
    visible: Boolean,
    coverUrl: String?,
    title: String,
    author: String,
    isPlaying: Boolean,
    onPlayPauseClick: () -> Unit,
    onMiniPlayerClick: () -> Unit,
    onNextClick: () -> Unit = {},
    onPreviousClick: () -> Unit = {},
    hasNextChapter: Boolean = true,
    hasPreviousChapter: Boolean = true,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    currentPositionMs: StateFlow<Long> = NoPosition,
    durationMs: StateFlow<Long> = NoDuration,
    bookId: String? = null,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
) {
    val reduceMotion = rememberReduceMotion()
    val motionScheme = LocalJabookMotionScheme.current
    AnimatedVisibility(
        visible = visible,
        enter =
            if (reduceMotion) {
                EnterTransition.None
            } else {
                slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = motionScheme.defaultSpatialSpec(),
                )
            },
        exit =
            if (reduceMotion) {
                ExitTransition.None
            } else {
                slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = motionScheme.defaultSpatialSpec(),
                )
            },
        modifier = modifier,
    ) {
        MiniPlayer(
            coverUrl = coverUrl,
            title = title,
            author = author,
            isPlaying = isPlaying,
            onPlayPauseClick = onPlayPauseClick,
            onMiniPlayerClick = onMiniPlayerClick,
            onNextClick = onNextClick,
            onPreviousClick = onPreviousClick,
            hasNextChapter = hasNextChapter,
            hasPreviousChapter = hasPreviousChapter,
            onDismiss = onDismiss,
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            bookId = bookId,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
        )
    }
}
