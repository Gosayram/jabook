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

package com.jabook.app.jabook.compose.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl
import com.jabook.app.jabook.compose.core.theme.MotionTokens
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.CoverUtils
import com.jabook.app.jabook.compose.core.util.coverInitials
import com.jabook.app.jabook.compose.data.model.DownloadStatus
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.BookActionsProvider
import com.jabook.app.jabook.compose.domain.model.BookDisplayMode
import com.jabook.app.jabook.compose.feature.festive.snowy

/**
 * Logger for UnifiedBookCard Composable functions.
 */
private val unifiedBookCardLogger by lazy { LoggerFactoryImpl().get("UnifiedBookCard") }

/**
 * Unified book card component that adapts its layout based on display mode.
 *
 * This component consolidates all book display logic into a single composable,
 * supporting both grid and list layouts with consistent functionality.
 *
 * Features:
 * - Progress indicator (if book.progress > 0 and showProgress is enabled)
 * - Favorite button (if showFavoriteButton is enabled)
 * - Long press support
 * - Adaptive layout based on display mode
 *
 * @param book The book to display
 * @param displayMode The display mode (Grid or List variant)
 * @param actionsProvider Provider for all book actions
 * @param modifier Modifier for the card
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
public fun UnifiedBookCard(
    book: Book,
    displayMode: BookDisplayMode,
    actionsProvider: BookActionsProvider,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: (() -> Unit)? = null,
    windowSizeClass: WindowSizeClass? = null,
) {
    // Log if book has invalid/empty data
    LaunchedEffect(book.id) {
        val hasEmptyTitle = book.title.isBlank()
        val hasEmptyAuthor = book.author.isBlank()
        val hasEmptyId = book.id.isBlank()
        if (hasEmptyTitle || hasEmptyAuthor || hasEmptyId) {
            unifiedBookCardLogger.w {
                "Book card with invalid data: " +
                    "id='${book.id.take(20)}', " +
                    "title=${if (hasEmptyTitle) "EMPTY" else "'${book.title.take(30)}'"}, " +
                    "author=${if (hasEmptyAuthor) "EMPTY" else "'${book.author.take(20)}'"}, " +
                    "coverUrl=${if (book.coverUrl.isNullOrBlank()) "null/empty" else "present"}"
            }
        }
    }

    when {
        displayMode.isGrid() ->
            GridBookCard(
                book = book,
                actionsProvider = actionsProvider,
                captionBelow = displayMode == BookDisplayMode.GRID_COMPACT || actionsProvider.showFullText,
                imageModifier = imageModifier,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onToggleSelection = onToggleSelection,
                windowSizeClass = windowSizeClass,
                modifier = modifier,
            )
        displayMode.isList() ->
            ListBookCard(
                book = book,
                displayMode = displayMode,
                actionsProvider = actionsProvider,
                imageModifier = imageModifier,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                onToggleSelection = onToggleSelection,
                windowSizeClass = windowSizeClass,
                modifier = modifier,
            )
    }
}

/**
 * Favorite icon with a quick scale-crossfade pop on toggle (spotube heart_button pattern).
 *
 * ponytail: effects speed — PRESS_DURATION_MS (150ms) tween, not spring; effects must not overshoot.
 *
 * @param isFavorite Current favorite state (key for the transition)
 * @param unselectedTint Icon tint when not favorited
 * @param modifier Modifier for the icon
 */
@Composable
private fun AnimatedFavoriteIcon(
    isFavorite: Boolean,
    unselectedTint: Color,
    modifier: Modifier = Modifier,
    selectedTint: Color = MaterialTheme.colorScheme.primary,
) {
    val fadeSpec = tween<Float>(durationMillis = MotionTokens.PRESS_DURATION_MS)
    // M3 motion: scale is SPATIAL — springs overshoot into place; fade is an effect — tween, no overshoot
    val popSpec = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy)
    AnimatedContent(
        targetState = isFavorite,
        transitionSpec = {
            (scaleIn(initialScale = 0.5f, animationSpec = popSpec) + fadeIn(fadeSpec))
                .togetherWith(scaleOut(targetScale = 0.5f, animationSpec = fadeSpec) + fadeOut(fadeSpec))
        },
        label = "favoriteToggle",
        modifier = modifier,
    ) { favorite ->
        Icon(
            imageVector =
                if (favorite) {
                    Icons.Filled.Favorite
                } else {
                    Icons.Outlined.FavoriteBorder
                },
            contentDescription =
                stringResource(
                    if (favorite) {
                        R.string.removeFromFavorites
                    } else {
                        R.string.addToFavorites
                    },
                ),
            tint =
                if (favorite) {
                    selectedTint
                } else {
                    unselectedTint
                },
        )
    }
}

/**
 * Grid variant of book card (vertical layout).
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun GridBookCard(
    book: Book,
    actionsProvider: BookActionsProvider,
    modifier: Modifier = Modifier,
    /**
     * Dense grid: title and author under the cover (Play Books / Audible style). On a ~120 dp cover a caption over the
     * art hid most of it and stayed hard to read on busy covers; the comfortable grid keeps the overlay.
     */
    captionBelow: Boolean = false,
    imageModifier: Modifier = Modifier,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: (() -> Unit)? = null,
    windowSizeClass: WindowSizeClass? = null,
) {
    val haptic = LocalHapticFeedback.current
    // Ponytail: non-null fallback avoids scattering null checks across AdaptiveUtils calls
    val effectiveWSC =
        windowSizeClass ?: WindowSizeClass.calculateFromSize(
            DpSize(360.dp, 800.dp),
        )
    val isFavorite = actionsProvider.isFavorite(book.id)

    // Glassmorphic Card Style
    // 0.9f: at 0.6f the seasonal scene behind the card showed through the title
    val glassColors =
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        )
    val glassBorder =
        BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
        )

    // ponytail: selection shape — static 20dp when selected (CardDefaults.shape is 12dp); the old
    // morphProgress spring animated a hard if>0.5f snap, i.e. machinery for a non-animation
    val cardShape =
        if (isSelectionMode && isSelected) {
            RoundedCornerShape(20.dp)
        } else {
            CardDefaults.shape
        }

    Card(
        shape = cardShape,
        colors = glassColors,
        border = glassBorder,
        modifier =
            modifier
                .fillMaxWidth()
                .snowy("grid_${book.id}", 12.dp)
                .clip(cardShape)
                .onSecondaryClick(book.id, actionsProvider) {
                    actionsProvider.onBookLongPress(book.id)
                }.combinedClickable(
                    onClick = { actionsProvider.onBookClick(book.id) },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        actionsProvider.onBookLongPress(book.id)
                    },
                ).semantics(mergeDescendants = true) {},
    ) {
        Column {
            Box {
                // Selection checkbox overlay in top-left
                if (isSelectionMode && onToggleSelection != null) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelection() },
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .padding(4.dp),
                    )
                }

                val context = LocalContext.current
                val placeholderColor = MaterialTheme.colorScheme.surfaceVariant
                val errorColor = MaterialTheme.colorScheme.surfaceVariant // missing cover is normal, not an alarm
                val coverModel =
                    com.jabook.app.jabook.compose.core.util
                        .rememberCoverModel(book)
                val imageRequest =
                    remember(coverModel, book.id, context, placeholderColor, errorColor) {
                        CoverUtils
                            .createCoverImageRequest(
                                book = book,
                                coverModel = coverModel,
                                context = context,
                                placeholderColor = placeholderColor,
                                errorColor = errorColor,
                                fallbackColor = placeholderColor,
                                cornerRadius = 12f, // 12dp per M3 cards spec (was 8dp)
                            ).build()
                    }

                // A model that fails to load (an audio file without embedded art) must still read as "no cover".

                var coverFailed by remember(coverModel) { mutableStateOf(false) }

                AsyncImage(
                    model = imageRequest,
                    contentDescription = book.title,
                    modifier =
                        imageModifier.then(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.72f),
                        ),
                    contentScale = ContentScale.Crop,
                    onError = { coverFailed = true },
                    onSuccess = { coverFailed = false },
                )
                if (coverModel == null || coverFailed) MissingCoverInitials(book.title, MaterialTheme.typography.displaySmall)

                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .border(
                                width = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                shape =
                                    RoundedCornerShape(12.dp),
                            ),
                )

                // Favorite button in top-right corner with adaptive icon size
                if (actionsProvider.showFavoriteButton) {
                    IconButton(
                        onClick = { actionsProvider.onToggleFavorite(book.id, !isFavorite) },
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        AnimatedFavoriteIcon(
                            isFavorite = isFavorite,
                            unselectedTint = Color.White,
                            // Light accent: the dark primary vanishes on the scrim disc.
                            selectedTint = MaterialTheme.colorScheme.inversePrimary,
                            // A small scrim disc keeps the heart readable on light and dark covers alike.
                            modifier =
                                Modifier
                                    .background(Color.Black.copy(alpha = 0.35f), CircleShape)
                                    .padding(6.dp)
                                    .size(AdaptiveUtils.getIconSize(effectiveWSC)),
                        )
                    }
                }

                // Shift badges below the selection checkbox to avoid overlap in selection mode
                val badgeTopPadding = if (isSelectionMode && onToggleSelection != null) 52.dp else 8.dp

                if (actionsProvider.showDownloadStatus && book.isDownloading) {
                    DownloadProgressBadge(
                        progress = book.downloadProgress,
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 8.dp, top = badgeTopPadding),
                    )
                } else if (actionsProvider.showDownloadStatus && book.showsDownloadBadge()) {
                    DownloadStatusBadge(
                        status = book.downloadStatus,
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 8.dp, top = badgeTopPadding),
                    )
                } else if (book.isCompleted) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 8.dp, top = badgeTopPadding)
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                                    RoundedCornerShape(4.dp),
                                ).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.completed),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                if (!captionBelow) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        colors =
                                            listOf(
                                                Color.Transparent,
                                                Color.Black
                                                    .copy(alpha = 0.78f),
                                            ),
                                    ),
                                ).padding(AdaptiveUtils.getCardPadding(effectiveWSC)),
                    ) {
                        // ponytail: TooltipBox shows full text on long-press when truncated (writing/page.md:60-70)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            TruncatedTooltipText(
                                text = book.title,
                                style = AdaptiveUtils.getAdaptiveTextStyle(MaterialTheme.typography.titleSmall, effectiveWSC),
                                color = Color.White,
                                maxLines = 2,
                            )
                            if (book.author.isNotBlank()) {
                                TruncatedTooltipText(
                                    text = book.author,
                                    style = AdaptiveUtils.getAdaptiveTextStyle(MaterialTheme.typography.bodySmall, effectiveWSC),
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1,
                                )
                            }
                            if (!book.narrator.isNullOrBlank()) {
                                Text(
                                    text = book.narrator,
                                    style = MaterialTheme.typography.labelSmall,
                                    color =
                                        Color.White
                                            .copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            // Inside the caption, under the text: white reads on the dark gradient.
                            if (actionsProvider.showProgress && book.progress > 0f) {
                                ThinProgressBar(
                                    progress = book.progress,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                    trackColor = Color.White.copy(alpha = 0.3f),
                                    progressColor = Color.White,
                                    height = 3.dp,
                                    // A card is not playing: a still wave (a moving one redrew the library every frame).
                                    moving = false,
                                )
                            }
                        }
                    }
                }
            }
            if (captionBelow) GridCardCaption(book = book, actionsProvider = actionsProvider)
        }
    }
}

/** Title (2 lines), author and narrator (1 line each) under a dense-grid cover, in the theme's on-surface colors. */
@Composable
private fun GridCardCaption(
    book: Book,
    actionsProvider: BookActionsProvider,
) {
    val full = actionsProvider.showFullText
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        TruncatedTooltipText(
            text = book.title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = if (full) Int.MAX_VALUE else 2,
        )
        if (book.author.isNotBlank()) {
            TruncatedTooltipText(
                text = book.author,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (full) Int.MAX_VALUE else 1,
            )
        }
        if (!book.narrator.isNullOrBlank()) {
            Text(
                text = book.narrator,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (full) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (actionsProvider.showProgress && book.progress > 0f) {
            ThinProgressBar(
                progress = book.progress,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                progressColor = MaterialTheme.colorScheme.primary,
                height = 3.dp,
                moving = false,
            )
        }
    }
}

/**
 * List variant of book card (horizontal layout).
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun ListBookCard(
    book: Book,
    displayMode: BookDisplayMode,
    actionsProvider: BookActionsProvider,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelection: (() -> Unit)? = null,
    windowSizeClass: WindowSizeClass? = null,
) {
    val haptic = LocalHapticFeedback.current
    // Ponytail: non-null fallback avoids scattering null checks across AdaptiveUtils calls
    val effectiveWSC =
        windowSizeClass ?: WindowSizeClass.calculateFromSize(
            DpSize(360.dp, 800.dp),
        )
    val isFavorite = actionsProvider.isFavorite(book.id)
    // Use adaptive cover size based on WindowSizeClass
    val coverSize =
        when (displayMode) {
            BookDisplayMode.LIST_COMPACT -> AdaptiveUtils.getCompactListCoverSize(effectiveWSC)
            BookDisplayMode.LIST_DEFAULT -> AdaptiveUtils.getListCoverSize(effectiveWSC)
            else -> displayMode.getListCoverSize()?.dp ?: 48.dp
        }

    // Glassmorphic Card Style
    // 0.9f: at 0.6f the seasonal scene behind the card showed through the title
    val glassColors =
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        )
    val glassBorder =
        BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
        )

    Card(
        shape = CardDefaults.shape, // M3 medium = 12dp per cards/page.md
        colors = glassColors,
        border = glassBorder,
        modifier = modifier.fillMaxWidth().snowy("book_${book.id}", 12.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(CardDefaults.shape)
                    .onSecondaryClick(book.id, actionsProvider) {
                        actionsProvider.onBookLongPress(book.id)
                    }.combinedClickable(
                        onClick = { actionsProvider.onBookClick(book.id) },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            actionsProvider.onBookLongPress(book.id)
                        },
                    ).semantics(mergeDescendants = true) {}
                    .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Selection checkbox at the start
            if (isSelectionMode && onToggleSelection != null) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelection() },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            // Cover image. Fixed to the cover size: a wider badge stretched the frame (blank strip beside the poster,
            // title shifted right of the other rows).
            Box(modifier = Modifier.size(coverSize)) {
                val context = LocalContext.current
                val placeholderColor = MaterialTheme.colorScheme.surfaceVariant
                val errorColor = MaterialTheme.colorScheme.surfaceVariant // missing cover is normal, not an alarm
                val coverModel =
                    com.jabook.app.jabook.compose.core.util
                        .rememberCoverModel(book)
                val imageRequest =
                    remember(coverModel, book.id, context, placeholderColor, errorColor) {
                        CoverUtils
                            .createCoverImageRequest(
                                book = book,
                                coverModel = coverModel,
                                context = context,
                                placeholderColor = placeholderColor,
                                errorColor = errorColor,
                                fallbackColor = placeholderColor,
                                cornerRadius = 12f, // 12dp per M3 cards spec (was 8dp)
                            ).build()
                    }

                // A model that fails to load (an audio file without embedded art) must still read as "no cover".

                var coverFailed by remember(coverModel) { mutableStateOf(false) }

                AsyncImage(
                    model = imageRequest,
                    contentDescription = book.title,
                    modifier = imageModifier.then(Modifier.size(coverSize).clip(RoundedCornerShape(12.dp))),
                    contentScale = ContentScale.Crop,
                    onError = { coverFailed = true },
                    onSuccess = { coverFailed = false },
                )
                if (coverModel == null || coverFailed) MissingCoverInitials(book.title, MaterialTheme.typography.titleMedium)

                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .border(
                                width = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                shape =
                                    RoundedCornerShape(12.dp),
                            ),
                )

                // Download progress indicator for list mode
                if (actionsProvider.showDownloadStatus && book.isDownloading) {
                    DownloadProgressBadge(
                        progress = book.downloadProgress,
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp),
                    )
                } else if (actionsProvider.showDownloadStatus && book.showsDownloadBadge()) {
                    DownloadStatusBadge(
                        status = book.downloadStatus,
                        compact = true,
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Title, author and progress with improved spacing
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Search lists show the whole title and author in a smaller type: more results per screen, nothing cut.
                val full = actionsProvider.showFullText
                Text(
                    text = book.title,
                    style = if (full) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                    maxLines =
                        when {
                            full -> Int.MAX_VALUE
                            displayMode == BookDisplayMode.LIST_COMPACT -> 1
                            else -> 2
                        },
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = if (full) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (full) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!book.narrator.isNullOrBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Text(
                            text = book.narrator,
                            style =
                                if (actionsProvider.showFullText) {
                                    MaterialTheme.typography.labelSmall
                                } else {
                                    MaterialTheme.typography.bodySmall
                                },
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = if (actionsProvider.showFullText) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (book.isCompleted) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.status_completed),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else if (book.progress > 0f && actionsProvider.showProgress) {
                    val remaining = book.remainingDuration
                    if (remaining.inWholeMinutes > 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Timer,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                            Text(
                                text = stringResource(R.string.minutes_remaining, remaining.inWholeMinutes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    // New/not-started books: show total duration
                    val totalMin = book.totalDuration.inWholeMinutes
                    if (totalMin > 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                            Text(
                                text = stringResource(R.string.total_duration_minutes, totalMin),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Progress indicator in the text column
                if (actionsProvider.showProgress && book.progress > 0f) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ThinProgressBar(
                        progress = book.progress,
                        modifier = Modifier.fillMaxWidth(),
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        progressColor = MaterialTheme.colorScheme.primary,
                        height = 4.dp,
                        moving = false,
                    )
                }
            }

            // Favorite toggle button
            if (actionsProvider.showFavoriteButton) {
                IconButton(
                    onClick = { actionsProvider.onToggleFavorite(book.id, !isFavorite) },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    AnimatedFavoriteIcon(
                        isFavorite = isFavorite,
                        unselectedTint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// A book scanned from the user's own folder is "downloaded" too, but labelling it so is misleading.
private fun Book.showsDownloadBadge(): Boolean = downloadStatus != DownloadStatus.DOWNLOADED || isJabookDownload

@Composable
private fun DownloadStatusBadge(
    status: DownloadStatus,
    modifier: Modifier = Modifier,
    // List rows: an icon, since "Скачан" is wider than a list-size cover; the label stays for screen readers.
    compact: Boolean = false,
) {
    val (labelRes, containerColor, contentColor) =
        when (status) {
            DownloadStatus.DOWNLOADED ->
                Triple(
                    R.string.downloadedLabel,
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                    MaterialTheme.colorScheme.onTertiaryContainer,
                )
            DownloadStatus.FAILED ->
                Triple(
                    R.string.downloadFailedLabel,
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                    MaterialTheme.colorScheme.onErrorContainer,
                )
            DownloadStatus.NOT_DOWNLOADED ->
                Triple(
                    R.string.streamingLabel,
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
            DownloadStatus.DOWNLOADING ->
                return
        }

    if (compact) {
        val icon =
            when (status) {
                DownloadStatus.DOWNLOADED -> androidx.compose.material.icons.Icons.Filled.DownloadDone
                DownloadStatus.FAILED -> androidx.compose.material.icons.Icons.Filled.ErrorOutline
                else -> androidx.compose.material.icons.Icons.Filled.CloudQueue
            }
        Icon(
            imageVector = icon,
            contentDescription = stringResource(labelRes),
            tint = contentColor,
            modifier =
                modifier
                    .background(containerColor, CircleShape)
                    .padding(3.dp)
                    .size(14.dp),
        )
        return
    }

    // ponytail: DownloadStatusBadge labelSmallEmphasized ceiling — swap to EmphasizedTypography.labelSmall when card badge needs emphasis
    Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        modifier =
            modifier
                .background(
                    color = containerColor,
                    shape =
                        RoundedCornerShape(999.dp),
                ).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun DownloadProgressBadge(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val clampedPercent = (progress.coerceIn(0f, 1f) * 100).toInt()
    Box(
        modifier =
            modifier
                .semantics(mergeDescendants = true) {}
                .padding(2.dp),
    ) {
        // ponytail: progress badge emphasized ceiling — EmphasizedTypography.labelSmall when proven
        Text(
            text = stringResource(R.string.downloadProgressBadge, clampedPercent),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier =
                Modifier
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                        shape =
                            RoundedCornerShape(999.dp),
                    ).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TruncatedTooltipText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    maxLines: Int,
) {
    var isTruncated by remember(text) { mutableStateOf(false) }
    val state = rememberTooltipState()
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), tooltip = {
        PlainTooltip { Text(text) }
    }, state = state) {
        Text(text = text, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = {
            isTruncated =
                it.hasVisualOverflow
        })
    }
    // ponytail: isTruncated tracks overflow via hasVisualOverflow; wrapper always present (harmless when not truncated), expand to conditional when tooltip crowding matters
}

/**
 * Intercepts mouse secondary (right) clicks and invokes [onSecondaryClick].
 *
 * Events are consumed at [PointerEventPass.Initial] so the sibling
 * [androidx.compose.foundation.combinedClickable] never sees them —
 * a right-click cannot trigger click, selection, or long-press.
 *
 * Keys mirror the captured state so recycled rows never fire with a stale book.
 *
 * @param key1 Key tied to the observed book (id)
 * @param key2 Key tied to the observed actions provider
 * @param onSecondaryClick Invoked when a mouse secondary press is detected
 */
private fun Modifier.onSecondaryClick(
    key1: Any?,
    key2: Any?,
    onSecondaryClick: () -> Unit,
): Modifier =
    pointerInput(key1, key2) {
        awaitPointerEventScope {
            var tracking = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) {
                    tracking = event.buttons.isSecondaryPressed
                    if (tracking) {
                        event.changes.forEach { it.consume() }
                        onSecondaryClick()
                    }
                } else if (tracking) {
                    event.changes.forEach { it.consume() }
                    // No Cancel event type in Compose: a cleared button state covers
                    // gesture cancellation (overflow menu, focus steal, etc.).
                    if (event.type == PointerEventType.Release || !event.buttons.isSecondaryPressed) {
                        tracking = false
                    }
                }
            }
        }
    }

/** The title's initials on an empty cover, as in the player: it reads as "no cover" rather than "still loading". */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.MissingCoverInitials(
    title: String,
    style: androidx.compose.ui.text.TextStyle,
) {
    Text(
        text = remember(title) { coverInitials(title) },
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // Decorative: the title is read out right next to it.
        modifier = Modifier.align(Alignment.Center).clearAndSetSemantics {},
    )
}
