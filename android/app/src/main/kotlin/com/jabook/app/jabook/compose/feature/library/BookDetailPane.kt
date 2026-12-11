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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.jabook.app.jabook.compose.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.AudioQualityInfo
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.CoverUtils
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.core.util.containerWindowSizeClass
import com.jabook.app.jabook.compose.designsystem.component.MetadataPill
import com.jabook.app.jabook.compose.designsystem.component.QualityBadge
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.Chapter

/**
 * Book detail pane component for displaying book information in list-detail layout.
 *
 * This component is shown in the detail pane of ListDetailPaneScaffold on medium/expanded screens.
 * It displays the book cover, metadata, action buttons, and a preview of chapters.
 *
 * @param book The book to display details for
 * @param chapters List of book chapters
 * @param audioQuality Audio quality info to display (codec, bitrate, etc.)
 * @param onPlayClick Callback when the play button is clicked
 * @param onClose Callback when the close button is clicked
 * @param onToggleFavorite Callback when favorite button is toggled
 * @param onNavigateToAudioSettings Callback to navigate to audio settings screen
 * @param onChapterClick Callback for chapter selection
 * @param onAllChaptersClick Callback to view all chapters
 * @param modifier Modifier for the root composable
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun BookDetailPane(
    book: Book?,
    chapters: List<Chapter>,
    audioQuality: AudioQualityInfo? = null,
    onPlayClick: () -> Unit,
    onClose: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onNavigateToAudioSettings: () -> Unit = {},
    onShareClick: (() -> Unit)? = null,
    onDownloadClick: (() -> Unit)? = null,
    onChapterClick: ((Chapter) -> Unit)? = null,
    onAllChaptersClick: (() -> Unit)? = null,
    embedded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        // Container-based: the pane's own width (after list-detail split) decides the layout,
        // not the window class — an Expanded window can host a Compact detail pane.
        BookDetailPaneContent(
            windowSizeClass = containerWindowSizeClass(maxWidth, maxHeight),
            book = book,
            chapters = chapters,
            audioQuality = audioQuality,
            onPlayClick = onPlayClick,
            onClose = onClose,
            onToggleFavorite = onToggleFavorite,
            onNavigateToAudioSettings = onNavigateToAudioSettings,
            onShareClick = onShareClick,
            onDownloadClick = onDownloadClick,
            onChapterClick = onChapterClick,
            onAllChaptersClick = onAllChaptersClick,
            embedded = embedded,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookDetailPaneContent(
    windowSizeClass: WindowSizeClass,
    book: Book?,
    chapters: List<Chapter>,
    audioQuality: AudioQualityInfo?,
    onPlayClick: () -> Unit,
    onClose: () -> Unit,
    onToggleFavorite: () -> Unit,
    onNavigateToAudioSettings: () -> Unit,
    onShareClick: (() -> Unit)?,
    onDownloadClick: (() -> Unit)?,
    onChapterClick: ((Chapter) -> Unit)?,
    onAllChaptersClick: (() -> Unit)?,
    embedded: Boolean,
) {
    val maxContentWidth = AdaptiveUtils.getMaxContentWidth(windowSizeClass)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text =
                            stringResource(
                                if (embedded) R.string.aboutBook else R.string.bookDetails,
                            ),
                    )
                },
                navigationIcon = {
                    if (!embedded) {
                        IconButton(onClick = onClose) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.close),
                            )
                        }
                    }
                },
                actions = {
                    if (onShareClick != null && book != null) {
                        IconButton(onClick = onShareClick) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.share),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (book == null) {
            // Empty state when no book is selected
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.selectBookToViewDetails),
                    style =
                        AdaptiveUtils.getAdaptiveTextStyle(
                            MaterialTheme.typography.bodyLarge,
                            windowSizeClass,
                        ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            // Book details content with adaptive max width and centering
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                val listState = rememberLazyListState()
                val parallaxOffset by remember {
                    derivedStateOf {
                        val isCoverVisible = listState.firstVisibleItemIndex == 0
                        val scrollOffset = listState.firstVisibleItemScrollOffset.toFloat()
                        if (isCoverVisible) {
                            scrollOffset * 0.42f
                        } else {
                            120f
                        }
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (maxContentWidth != null) {
                                    Modifier.widthIn(max = maxContentWidth)
                                } else {
                                    Modifier
                                },
                            ),
                    contentPadding = PaddingValues(AdaptiveUtils.getContentPadding(windowSizeClass)),
                    verticalArrangement = Arrangement.spacedBy(AdaptiveUtils.getItemSpacing(windowSizeClass)),
                ) {
                    // Book cover
                    item {
                        val context = LocalContext.current
                        val coverModel =
                            com.jabook.app.jabook.compose.core.util
                                .rememberCoverModel(book)
                        val imageRequest =
                            CoverUtils
                                .createCoverImageRequest(
                                    book = book,
                                    coverModel = coverModel,
                                    context = context,
                                    placeholderColor = MaterialTheme.colorScheme.surfaceVariant,
                                    errorColor = MaterialTheme.colorScheme.surfaceVariant,
                                    fallbackColor = MaterialTheme.colorScheme.surfaceVariant,
                                    cornerRadius = 16f, // 16dp rounded corners for detail view
                                ).build()

                        // clipToBounds: the parallax shift must not paint the cover over the title below
                        Box(modifier = Modifier.fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                            // Cap by width and by screen height so short (landscape) windows still show title and Play
                            val coverMax = minOf(360, (LocalConfiguration.current.screenHeightDp * 0.45f).toInt()).dp
                            Box(modifier = Modifier.widthIn(max = coverMax)) {
                                AsyncImage(
                                    model = imageRequest,
                                    contentDescription = book.title,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .graphicsLayer {
                                                translationY = parallaxOffset
                                            }.clip(RoundedCornerShape(16.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                Brush.verticalGradient(
                                                    colors =
                                                        listOf(
                                                            Color.Transparent,
                                                            MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                                        ),
                                                ),
                                            ),
                                )
                            }
                        }
                    }

                    // Book title and author with adaptive text sizes
                    item {
                        Column {
                            // ponytail: TooltipBox on truncated title (writing/page.md)
                            DetailTruncatedText(
                                text = book.title,
                                style = AdaptiveUtils.getAdaptiveTextStyle(MaterialTheme.typography.headlineSmall, windowSizeClass),
                                maxLines = 3,
                            )
                            Spacer(modifier = Modifier.height(AdaptiveUtils.getItemSpacing(windowSizeClass) * 0.5f))
                            Text(
                                text = book.author,
                                style =
                                    AdaptiveUtils.getAdaptiveTextStyle(
                                        MaterialTheme.typography.bodyMedium,
                                        windowSizeClass,
                                    ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!book.year.isNullOrBlank()) {
                                Text(
                                    text = book.year,
                                    style =
                                        AdaptiveUtils.getAdaptiveTextStyle(
                                            MaterialTheme.typography.bodySmall,
                                            windowSizeClass,
                                        ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!book.narrator.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                NarratorCard(narrator = book.narrator, book = book)
                            }
                        }
                    }

// Action buttons
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onPlayClick,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = AdaptiveUtils.getButtonHeight(windowSizeClass)),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(AdaptiveUtils.getIconSize(windowSizeClass)),
                                )
                                Spacer(modifier = Modifier.width(AdaptiveUtils.getItemSpacing(windowSizeClass) * 0.5f))
                                Text(
                                    text = stringResource(R.string.play),
                                    style =
                                        AdaptiveUtils.getAdaptiveTextStyle(
                                            MaterialTheme.typography.labelLarge,
                                            windowSizeClass,
                                        ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            FilledTonalButton(
                                onClick = onNavigateToAudioSettings,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = AdaptiveUtils.getButtonHeight(windowSizeClass)),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(AdaptiveUtils.getIconSize(windowSizeClass)),
                                )
                                Spacer(modifier = Modifier.width(AdaptiveUtils.getItemSpacing(windowSizeClass) * 0.5f))
                                Text(
                                    text = stringResource(R.string.audioTuning),
                                    style =
                                        AdaptiveUtils.getAdaptiveTextStyle(
                                            MaterialTheme.typography.labelLarge,
                                            windowSizeClass,
                                        ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            FilledTonalButton(
                                onClick = onToggleFavorite,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = AdaptiveUtils.getButtonHeight(windowSizeClass)),
                            ) {
                                Icon(
                                    imageVector =
                                        if (book.isFavorite) {
                                            Icons.Default.Favorite
                                        } else {
                                            Icons.Outlined.FavoriteBorder
                                        },
                                    contentDescription = null,
                                    modifier = Modifier.size(AdaptiveUtils.getIconSize(windowSizeClass)),
                                )
                                Spacer(modifier = Modifier.width(AdaptiveUtils.getItemSpacing(windowSizeClass) * 0.5f))
                                Text(
                                    text =
                                        if (book.isFavorite) {
                                            stringResource(R.string.removeFromFavorites)
                                        } else {
                                            stringResource(R.string.addToFavorites)
                                        },
                                    style =
                                        AdaptiveUtils.getAdaptiveTextStyle(
                                            MaterialTheme.typography.labelLarge,
                                            windowSizeClass,
                                        ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // Download / Completed check action
                            if (onDownloadClick != null) {
                                FilledTonalButton(
                                    onClick = onDownloadClick,
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .heightIn(min = AdaptiveUtils.getButtonHeight(windowSizeClass)),
                                ) {
                                    Icon(
                                        imageVector =
                                            if (book.isJabookDownload) {
                                                Icons.Default.CheckCircle
                                            } else {
                                                Icons.Default.Download
                                            },
                                        contentDescription = null,
                                        modifier = Modifier.size(AdaptiveUtils.getIconSize(windowSizeClass)),
                                    )
                                    Spacer(modifier = Modifier.width(AdaptiveUtils.getItemSpacing(windowSizeClass) * 0.5f))
                                    Text(
                                        text =
                                            if (book.isJabookDownload) {
                                                stringResource(R.string.downloadedLabel)
                                            } else {
                                                stringResource(R.string.downloadLabel)
                                            },
                                        style =
                                            AdaptiveUtils.getAdaptiveTextStyle(
                                                MaterialTheme.typography.labelLarge,
                                                windowSizeClass,
                                            ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Book metadata pills
                    item {
                        Surface(
                            tonalElevation = if (book.isStarted) 2.dp else 0.dp,
                            shape = RoundedCornerShape(12.dp),
                            modifier =
                                if (book.isStarted) {
                                    Modifier.fillMaxWidth()
                                } else {
                                    Modifier
                                },
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier =
                                    if (book.isStarted) {
                                        Modifier.padding(12.dp)
                                    } else {
                                        Modifier
                                    },
                            ) {
                                MetadataPill(
                                    text =
                                        UiFormatters.formatDurationCompact(
                                            book.totalDuration.inWholeMilliseconds,
                                            androidx.compose.ui.platform.LocalContext.current.resources,
                                        ),
                                    contentDescription = stringResource(R.string.totalDuration),
                                )
                                if (book.isStarted) {
                                    MetadataPill(
                                        text = UiFormatters.formatPercent(book.progress),
                                        contentDescription = stringResource(R.string.progress),
                                    )
                                }
                                if (book.isJabookDownload) {
                                    MetadataPill(
                                        text = stringResource(R.string.downloaded),
                                        contentDescription = stringResource(R.string.downloadStatus),
                                    )
                                }
                                if (book.isCompleted) {
                                    MetadataPill(
                                        text = stringResource(R.string.listened),
                                        contentDescription = stringResource(R.string.listenedStatus),
                                    )
                                }
                                if (book.isStarted && book.remainingDuration.inWholeMilliseconds > 0) {
                                    MetadataPill(
                                        text =
                                            stringResource(
                                                R.string.timeRemaining,
                                                UiFormatters.formatDurationCompact(
                                                    book.remainingDuration.inWholeMilliseconds,
                                                    androidx.compose.ui.platform.LocalContext.current.resources,
                                                ),
                                            ),
                                    )
                                }
                                audioQuality?.let { quality ->
                                    QualityBadge(
                                        audioQuality = quality,
                                        showTierLabel = true,
                                        large = false,
                                    )
                                }
                            }
                        }
                    }

                    // Expandable description
                    val description = book.description?.trim().orEmpty()
                    if (description.isNotBlank()) {
                        item {
                            ExpandableDescription(
                                description = description,
                                collapsedLines = 3,
                            )
                        }
                    }

                    // Chapters progress preview
                    if (chapters.isNotEmpty()) {
                        val previewChapters = chapters.take(5)
                        val hasMoreChapters = chapters.size > 5
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.chaptersLabel),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text =
                                        pluralStringResource(
                                            R.plurals.chapterCount,
                                            chapters.size,
                                            chapters.size,
                                        ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(
                            items = previewChapters,
                            key = { chapter -> chapter.id },
                        ) { chapter ->
                            ChapterProgressRow(
                                chapter = chapter,
                                onClick = { onChapterClick?.invoke(chapter) },
                            )
                        }
                        if (hasMoreChapters) {
                            item {
                                TextButton(
                                    onClick = { onAllChaptersClick?.invoke() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.allChaptersCount, chapters.size),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandableDescription(
    description: String,
    collapsedLines: Int,
) {
    var expanded by rememberSaveable(description) { mutableStateOf(false) }
    var hasOverflow by remember(description) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.description),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result: TextLayoutResult ->
                hasOverflow = result.hasVisualOverflow
            },
        )
        AnimatedVisibility(visible = hasOverflow || expanded) {
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 0.dp),
            ) {
                Text(
                    text = if (expanded) stringResource(R.string.collapse) else stringResource(R.string.showMore),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
        }
    }
}

@Composable
private fun ChapterProgressRow(
    chapter: Chapter,
    onClick: (() -> Unit)? = null,
) {
    val remaining = chapter.remainingDuration.inWholeMinutes.coerceAtLeast(0)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            onClickLabel = stringResource(R.string.playChapter),
                            role = Role.Button,
                            onClick = onClick,
                        )
                    } else {
                        Modifier
                    },
                ).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        "${chapter.displayNumber}. " +
                            com.jabook.app.jabook.compose.core.util.ChapterUtils.displayTitle(
                                chapter.title,
                                chapter.displayNumber - 1,
                                stringResource(R.string.chapter_prefix),
                            ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (chapter.isFinished) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = UiFormatters.formatPercent(chapter.progress),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearWavyProgressIndicator(
            progress = { chapter.progress },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = pluralStringResource(R.plurals.durationMinutesFull, remaining.toInt(), remaining.toInt()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Narrator card with cover-colored avatar initials.
 */
@Composable
private fun NarratorCard(
    narrator: String,
    book: Book,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.narratorCardTitle),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                tonalElevation = 3.dp,
                modifier = Modifier.size(44.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Text(
                        text = narrator.firstOrNull()?.toString() ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Column {
                Text(
                    text = narrator,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = book.narratorMeta ?: stringResource(R.string.narratorMetaProfessional),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DetailTruncatedText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    maxLines: Int,
) {
    var truncated by remember(text) { mutableStateOf(false) }
    val state = rememberTooltipState()
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), tooltip = {
        PlainTooltip { Text(text) }
    }, state = state) {
        Text(text = text, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = {
            truncated =
                it.hasVisualOverflow
        })
    }
}
