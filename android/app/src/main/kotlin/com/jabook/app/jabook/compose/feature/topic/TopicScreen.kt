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

package com.jabook.app.jabook.compose.feature.topic

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.navigation.NavigationClickGuard
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.HtmlToAnnotatedString
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.core.util.rememberNotificationPermissionRequest
import com.jabook.app.jabook.compose.designsystem.component.ErrorScreen
import com.jabook.app.jabook.compose.designsystem.component.JabookSnackbarHost
import com.jabook.app.jabook.compose.designsystem.component.LoadingScreen
import com.jabook.app.jabook.compose.designsystem.component.RemoteImage
import com.jabook.app.jabook.compose.domain.model.RutrackerTopicDetails
import com.jabook.app.jabook.ui.theme.LeecherOrange
import com.jabook.app.jabook.ui.theme.LeecherOrangeLight
import com.jabook.app.jabook.ui.theme.SeederGreen
import com.jabook.app.jabook.ui.theme.SeederGreenLight
import com.jabook.app.jabook.ui.theme.statusTint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Topic Screen - displays detailed information about a RuTracker topic.
 *
 * @param topicId Topic ID to display
 * @param onNavigateBack Callback to navigate back
 * @param modifier Modifier for the screen
 * @param viewModel ViewModel provided by Hilt
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun TopicScreen(
    topicId: String,
    onNavigateBack: () -> Unit,
    onNavigateToTopic: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TopicViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val authStatus by viewModel.authStatus.collectAsStateWithLifecycle()
    val isLoadingMoreComments by viewModel.isLoadingMoreComments.collectAsStateWithLifecycle()
    val navigationClickGuard = remember { NavigationClickGuard() }
    val safeNavigateBack = dropUnlessResumed { navigationClickGuard.run(onNavigateBack) }
    val safeNavigateToTopic: (String) -> Unit = { topicId ->
        navigationClickGuard.run { onNavigateToTopic(topicId) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    var commentsExpanded by rememberSaveable { mutableStateOf(false) }

    // Show messages
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        // TopAppBar applies statusBars insets itself; zeroed to avoid double inset under NavigationSuiteScaffold.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (uiState) {
                            is TopicUiState.Success ->
                                // Author and narrator have their own rows below; the bar shows the book title only
                                com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                                    .parse((uiState as TopicUiState.Success).details.title)
                                    .title
                            else -> stringResource(R.string.bookDetails)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = safeNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    when (uiState) {
                        is TopicUiState.Success -> {
                            val context = LocalContext.current
                            IconButton(
                                onClick = {
                                    val url = viewModel.getTopicUrl()
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    context.startActivity(intent)
                                },
                            ) {
                                Icon(
                                    Icons.Default.OpenInBrowser,
                                    contentDescription = stringResource(R.string.openInBrowserButton),
                                )
                            }
                        }
                        else -> {}
                    }
                },
            )
        },
        modifier = modifier,
        floatingActionButton = {
            // Show FAB only when comments are expanded
            if (commentsExpanded && uiState is TopicUiState.Success) {
                androidx.compose.material3.SmallFloatingActionButton(
                    onClick = { commentsExpanded = false },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Filled.ArrowUpward,
                        contentDescription = stringResource(R.string.collapse),
                    )
                }
            }
        },
        snackbarHost = {
            JabookSnackbarHost(hostState = snackbarHostState)
        },
    ) { padding ->
        when (val state = uiState) {
            is TopicUiState.Loading -> {
                LoadingScreen(modifier = Modifier.padding(padding))
            }

            is TopicUiState.Success -> {
                TopicDetailsContent(
                    details = state.details,
                    hasMorePages = state.hasMorePages,
                    viewModel = viewModel,
                    isRefreshing = isRefreshing,
                    isLoadingMoreComments = isLoadingMoreComments,
                    onRefresh = { viewModel.refreshTopicDetails(silent = true) },
                    onNavigateToTopic = safeNavigateToTopic,
                    commentsExpanded = commentsExpanded,
                    onCommentsExpandedChange = { commentsExpanded = it },
                    modifier = Modifier.padding(padding),
                )
            }

            is TopicUiState.Error -> {
                ErrorScreen(
                    message = state.message,
                    onRetry = viewModel::retry,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding),
                )
            }
        }
    }
}

/** The page is hidden behind a site check: says why details are missing and opens the check. */
@Composable
private fun SiteCheckNotice(onOpen: () -> Unit) {
    androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.siteCheckNotice), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.TextButton(onClick = onOpen, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.siteCheckOpen))
            }
        }
    }
}

/**
 * Content displaying topic details.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun TopicDetailsContent(
    details: RutrackerTopicDetails,
    hasMorePages: Boolean,
    viewModel: TopicViewModel,
    isRefreshing: Boolean,
    isLoadingMoreComments: Boolean,
    onRefresh: () -> Unit,
    onNavigateToTopic: (String) -> Unit,
    commentsExpanded: Boolean,
    onCommentsExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val windowSizeClass = LocalWindowSizeClass.current
    val isCompact = windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Compact
    val isMediumOrExpanded = windowSizeClass?.widthSizeClass != WindowWidthSizeClass.Compact

    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)

    val siteBlocked by viewModel.siteBlocked.collectAsStateWithLifecycle()
    var showDownloadMenu by rememberSaveable { mutableStateOf(false) }
    val requestNotificationPermission = rememberNotificationPermissionRequest()
    val listState = rememberLazyListState()

    // Auto-load more comments when the outer list is scrolled to the bottom.
    // Comments are flattened into this list (a nested LazyColumn inside an item would
    // be measured with infinite max height and crash — see ExpandableComments).
    // isLoadingMoreComments is not a key: a failed load at the bottom of the list would restart this and load again,
    // endlessly while offline. The ViewModel ignores calls while it is loading.
    LaunchedEffect(listState, commentsExpanded, hasMorePages) {
        snapshotFlow { listState.canScrollForward to listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { (canScrollForward, isScrolling) -> !canScrollForward && !isScrolling }
            .collect {
                if (commentsExpanded && hasMorePages) {
                    viewModel.loadMoreComments()
                }
            }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = contentPadding, vertical = itemSpacing),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        // Hero: cover beside the full title, author and narrator — the list card's facts are never lost on opening.
        item(key = "header") {
            TopicHeader(details = details, isCompact = isCompact)
        }

        if (siteBlocked) {
            item(key = "siteCheck") { SiteCheckNotice(onOpen = { viewModel.openSiteCheck() }) }
        }

        // Primary action right under the hero
        item(key = "action") {
            if (details.magnetUrl != null || details.torrentUrl.isNotBlank()) {
                Box {
                    Button(
                        onClick = { showDownloadMenu = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.download))
                    }

                    DropdownMenu(
                        expanded = showDownloadMenu,
                        onDismissRequest = { showDownloadMenu = false },
                    ) {
                        // 1. Download torrent release (content) - requires a magnet URI;
                        // with only an https .torrent URL this would always fail validation
                        // (item #3 below covers that path).
                        if (details.magnetUrl != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.downloadTorrentRelease)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    requestNotificationPermission {
                                        viewModel.downloadTorrentRelease(
                                            details.magnetUrl,
                                            details.torrentUrl,
                                        )
                                    }
                                    showDownloadMenu = false
                                },
                            )
                        }

                        // 2. Download via magnet link (if available)
                        if (details.magnetUrl != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.downloadViaMagnet)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Link,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    requestNotificationPermission { viewModel.downloadViaMagnet() }
                                    showDownloadMenu = false
                                },
                            )
                        }

                        // 3. Download torrent file (.torrent)
                        if (details.torrentUrl.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.downloadTorrentFile)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.FileDownload,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    viewModel.downloadTorrentFile()
                                    showDownloadMenu = false
                                },
                            )
                        }

                        // 4. Copy magnet link to clipboard
                        if (details.magnetUrl != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.copyMagnetLink)) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    viewModel.copyMagnetLink()
                                    showDownloadMenu = false
                                },
                            )
                        }
                    }
                }
            } else if (isRefreshing) {
                // The card came from the index without a magnet (a topic newer than the daily snapshot): the link
                // arrives with the release page, which can take a while on a slow connection or VPN.
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    CircularWavyProgressIndicator(modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.topicLinkLoading))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.topicLinkMissing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.retry))
                    }
                }
            }
        }

        // At-a-glance facts: duration, year, quality, size, peers
        item(key = "facts") {
            TopicFacts(details = details)
        }

        if (details.genres.isNotEmpty()) {
            item(key = "genres") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    details.genres.forEach { genre ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Text(
                                text = genre,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        // Everything else about the release, folded away (progressive disclosure)
        item(key = "about") {
            ReleaseInfoCard(details = details)
        }

        // Description and Comments section (side by side on larger screens)
        if (!details.description.isNullOrBlank() || details.comments.isNotEmpty()) {
            item {
                DescriptionAndCommentsSection(
                    description = details.description,
                    descriptionHtml = details.descriptionHtml,
                    comments = details.comments,
                    isRefreshing = isRefreshing,
                    onRefresh = onRefresh,
                    currentPage = details.currentPage,
                    totalPages = details.totalPages,
                    onNavigateToTopic = onNavigateToTopic,
                    commentsExpanded = commentsExpanded,
                    onCommentsExpandedChange = onCommentsExpandedChange,
                )
            }
        }

        // Expanded comments rendered as items of this (outer) list. Nesting a LazyColumn
        // inside the section item above crashes: the inner list is measured with infinite
        // max height (weight bounds width, not height on wide layouts).
        if (commentsExpanded) {
            itemsIndexed(
                items = details.comments,
                key = { _, comment -> comment.id },
                contentType = { _, _ -> "comment" },
            ) { _, comment ->
                CommentItem(
                    comment = comment,
                    onNavigateToTopic = onNavigateToTopic,
                )
            }

            // Loading indicator at bottom
            if (isLoadingMoreComments || hasMorePages) {
                item(contentType = { "commentsFooter" }) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLoadingMoreComments) {
                            CircularWavyProgressIndicator(
                                modifier = Modifier.height(24.dp).width(24.dp),
                                stroke =
                                    com.jabook.app.jabook.compose.designsystem.component
                                        .wavyStroke(2.dp),
                                trackStroke =
                                    com.jabook.app.jabook.compose.designsystem.component
                                        .wavyStroke(2.dp),
                            )
                        }
                    }
                }
            }
        }

        // MediaInfo Section
        details.mediaInfo?.let { mediaInfo ->
            // Video tracks
            if (mediaInfo.video.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.videoLabel),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                    )
                }
                itemsIndexed(
                    items = mediaInfo.video,
                    key = { index, video -> "${video.codec}_${video.resolution}_${video.bitrate}_$index" },
                ) { _, video ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            video.codec?.let {
                                Text(
                                    stringResource(R.string.codecLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            video.resolution?.let {
                                Text(
                                    stringResource(R.string.resolutionLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            video.bitrate?.let {
                                Text(
                                    stringResource(R.string.bitrateLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }

            // Audio tracks
            if (mediaInfo.audio.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.audioLabel),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                    )
                }
                itemsIndexed(
                    items = mediaInfo.audio,
                    key = { index, audio -> "${audio.codec}_${audio.bitrate}_${audio.channels}_${audio.language}_$index" },
                ) { _, audio ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            audio.codec?.let {
                                Text(
                                    stringResource(R.string.codecLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            audio.bitrate?.let {
                                Text(
                                    stringResource(R.string.bitrateLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            audio.channels?.let {
                                Text(
                                    stringResource(R.string.channelsLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            audio.language?.let {
                                Text(
                                    stringResource(R.string.languageLabel, it),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Genres section removed - not needed as files list
    }
}

/**
 * Description and Comments section with adaptive layout.
 * Shows side by side on larger screens, stacked on smaller screens.
 *
 * Comments themselves are NOT hosted here — they are flattened into the outer
 * LazyList in [TopicDetailsContent] (a nested scrollable inside an item is measured
 * with infinite max height and crashes). This composable only hosts the header,
 * expand/collapse toggle and the description.
 */
@Composable
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
private fun DescriptionAndCommentsSection(
    description: String?,
    descriptionHtml: String? = null,
    comments: List<com.jabook.app.jabook.compose.domain.model.RutrackerComment>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    currentPage: Int = 1,
    totalPages: Int = 1,
    onNavigateToTopic: (String) -> Unit = {},
    commentsExpanded: Boolean,
    onCommentsExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val windowSizeClass = LocalWindowSizeClass.current
    val isNarrow = windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Compact

    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)

    if (isNarrow) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(itemSpacing)) {
            if (!description.isNullOrBlank()) {
                ExpandableDescription(
                    description = description,
                    descriptionHtml = descriptionHtml,
                    onNavigateToTopic = onNavigateToTopic,
                )
            }
            if (comments.isNotEmpty()) {
                ExpandableComments(
                    comments = comments,
                    isRefreshing = isRefreshing,
                    onRefresh = onRefresh,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    expanded = commentsExpanded,
                    onExpandedChange = onCommentsExpandedChange,
                )
            }
        }
    } else {
        Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(itemSpacing)) {
            // Description column
            Column(
                modifier = Modifier.weight(1f),
            ) {
                if (!description.isNullOrBlank()) {
                    ExpandableDescription(
                        description = description,
                        descriptionHtml = descriptionHtml,
                        onNavigateToTopic = onNavigateToTopic,
                    )
                }
            }

            // Comments column
            Column(
                modifier = Modifier.weight(1f),
            ) {
                ExpandableComments(
                    comments = comments,
                    isRefreshing = isRefreshing,
                    onRefresh = onRefresh,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    expanded = commentsExpanded,
                    onExpandedChange = onCommentsExpandedChange,
                )
            }
        }
    }
}

/**
 * Expandable description with collapse/expand functionality.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun ExpandableDescription(
    description: String,
    descriptionHtml: String? = null,
    onNavigateToTopic: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    // Get window size class for adaptive sizing
    val windowSizeClass = LocalWindowSizeClass.current
    val isCompact =
        windowSizeClass?.widthSizeClass == androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Compact

    // Adaptive preview length based on screen size
    val maxPreviewLength = if (isCompact) 80 else 100
    val shouldShowExpand = description.length > maxPreviewLength

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.description),
                style = MaterialTheme.typography.titleSmall,
            )

            if (shouldShowExpand) {
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.padding(0.dp),
                ) {
                    Text(
                        if (expanded) stringResource(R.string.collapse) else stringResource(R.string.expand),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (descriptionHtml != null && expanded) {
            // Render full HTML description with spoilers
            val linkColor = MaterialTheme.colorScheme.primary
            val blocks =
                remember(descriptionHtml, linkColor) {
                    com.jabook.app.jabook.compose.core.util.HtmlBlockParser
                        .parse(descriptionHtml, linkColor)
                }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                blocks.forEach { block ->
                    DescriptionBlockRenderer(block, onNavigateToTopic)
                }
            }
        } else {
            // Render preview or collapsed plain text
            val text =
                if (expanded) {
                    description
                } else {
                    if (shouldShowExpand) {
                        description.take(maxPreviewLength) + "..."
                    } else {
                        description
                    }
                }

            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * Expandable comments section header.
 *
 * Only hosts the comments count, page indicator, refresh spinner and the
 * expand/collapse toggle. The comment items themselves are flattened into the
 * outer LazyList in [TopicDetailsContent] — see the note in the body below.
 */
@Composable
private fun ExpandableComments(
    comments: List<com.jabook.app.jabook.compose.domain.model.RutrackerComment>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    currentPage: Int = 1,
    totalPages: Int = 1,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Refresh only on the FIRST expand — re-running onRefresh resets loadedComments
    // to page 1 and wipes accumulated reverse-pagination pages.
    var hasTriggeredInitialRefresh by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (expanded && !hasTriggeredInitialRefresh) {
            hasTriggeredInitialRefresh = true
            onRefresh()
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.comments_label_plural,
                            comments.size,
                            comments.size,
                        ),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (totalPages > 1 && expanded) {
                    Text(
                        text = stringResource(R.string.pageOfPages, currentPage, totalPages),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (isRefreshing) {
                CircularWavyProgressIndicator(
                    modifier = Modifier.height(16.dp).width(16.dp),
                    stroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(2.dp),
                    trackStroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(2.dp),
                )
            }

            TextButton(
                onClick = { onExpandedChange(!expanded) },
                modifier = Modifier.padding(0.dp),
            ) {
                Text(
                    if (expanded) stringResource(R.string.collapse) else stringResource(R.string.expand),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // No scrollable content here by design: expanded comments are rendered as items
        // of the outer LazyColumn in TopicDetailsContent. A nested LazyColumn inside an
        // item of another LazyColumn is measured with infinite max height and throws
        // IllegalStateException ("Vertically scrollable component was measured with an
        // infinity maximum height constraint") — also under Row weight, which bounds
        // width but not height.
    }
}

/**
 * Single comment item.
 */
@Composable
private fun CommentItem(
    comment: com.jabook.app.jabook.compose.domain.model.RutrackerComment,
    onNavigateToTopic: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Avatar
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape),
            ) {
                comment.avatarUrl?.let { url ->
                    RemoteImage(
                        src = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        cornerRadius = null,
                    )
                } ?: run {
                    // Placeholder when no avatar - show first letter of username
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHighest,
                                    CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = comment.author.take(1).uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Comment content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Author and date
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = comment.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = comment.date,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Comment text with clickable links
                val linkColor = MaterialTheme.colorScheme.primary
                val annotatedText =
                    remember(comment.html, comment.text, linkColor) {
                        if (comment.html != null) {
                            HtmlToAnnotatedString.convert(
                                comment.html,
                                linkColor = linkColor,
                            )
                        } else {
                            val text =
                                comment.text
                                    .replace(Regex("[ \t]+"), " ")
                                    .replace(Regex("\n{3,}"), "\n\n")
                                    .trim()
                            AnnotatedString(text)
                        }
                    }

                val layoutResult = remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                Text(
                    text = annotatedText,
                    style =
                        MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = MaterialTheme.typography.bodyMedium.lineHeight * 1.2,
                        ),
                    onTextLayout = { layoutResult.value = it },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .pointerInput(annotatedText) {
                                detectTapGestures { offset ->
                                    layoutResult.value?.let { result ->
                                        val position = result.getOffsetForPosition(offset)
                                        annotatedText
                                            .getStringAnnotations(
                                                tag = "TOPIC_ID",
                                                start = position,
                                                end = position,
                                            ).firstOrNull()
                                            ?.let { annotation ->
                                                onNavigateToTopic(annotation.item)
                                            }
                                    }
                                }
                            },
                )
            }
        }
    }
}

private val INTERNAL_METADATA_KEY = Regex("^[a-z][A-Za-z]*$")

@Composable
private fun MetadataRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "$label: ",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.6f),
        )
    }
}

/** Read-only peer counter; was a clickable AssistChip with a no-op click (TalkBack announced a dead button). */
@Composable
private fun PeerStat(
    icon: ImageVector,
    label: String,
    count: Int,
    tint: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $count" },
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(text = count.toString(), style = MaterialTheme.typography.labelLarge)
    }
}

/** Cover beside the full title, author, narrator and series; a tonal placeholder keeps the layout when there is no cover yet. */
@Composable
private fun TopicHeader(
    details: RutrackerTopicDetails,
    isCompact: Boolean,
) {
    val parts =
        remember(details.title) {
            com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                .parse(details.title)
        }
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val coverModifier =
            Modifier
                .width(if (isCompact) 120.dp else 168.dp)
                .aspectRatio(0.7f)
        val coverUrl = details.coverUrl?.let { if (it.startsWith("//")) "https:$it" else it }
        if (coverUrl.isNullOrBlank()) {
            Surface(
                modifier = coverModifier,
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
        } else {
            var showFullCover by remember { mutableStateOf(false) }
            val coverDescription = stringResource(R.string.topicCoverDescription, parts.title)
            RemoteImage(
                src = coverUrl,
                contentDescription = coverDescription,
                modifier =
                    coverModifier
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClickLabel = stringResource(R.string.openCoverFullscreen)) { showFullCover = true },
                contentScale = ContentScale.Crop,
                cornerRadius = 12f,
                // A poster link that does not load left an empty grey box; show the same book glyph as "no cover".
                errorIcon = Icons.AutoMirrored.Filled.MenuBook,
            )
            if (showFullCover) {
                com.jabook.app.jabook.compose.designsystem.component.ZoomableImageViewer(
                    src = coverUrl,
                    contentDescription = coverDescription,
                    onDismiss = { showFullCover = false },
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = parts.title,
                style = if (isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            val author = details.author?.takeIf(String::isNotBlank) ?: parts.author
            author?.let {
                Text(text = it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            details.performer?.takeIf(String::isNotBlank)?.let {
                Text(
                    text = stringResource(R.string.topicReadBy, it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            details.series?.takeIf(String::isNotBlank)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Tiles for what matters when choosing a release: running time, year, audio quality, size and peers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicFacts(details: RutrackerTopicDetails) {
    val quality = listOfNotNull(details.bitrate?.takeIf(String::isNotBlank), details.audioCodec?.takeIf(String::isNotBlank))
    // Two equal columns: tiles of their own width wrapped into a ragged right edge.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        // One column at a large font: half the width broke words ("Длительно / сть").
        maxItemsInEachRow = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) 1 else 2,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val tile = Modifier.weight(1f)
        details.duration?.takeIf(String::isNotBlank)?.let {
            FactTile(Icons.Default.Schedule, formatRunningTime(it), stringResource(R.string.durationLabel), tile)
        }
        // Two different dates, labelled so they are not confused: the book's edition year and the RuTracker upload date.
        details.year?.let { FactTile(Icons.Default.CalendarMonth, it, stringResource(R.string.topicYearLabel), tile) }
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        com.jabook.app.jabook.compose.core.util.UiFormatters
            .formatDate(details.registeredAtEpochSec, locale)
            ?.let {
                val label =
                    if (com.jabook.app.jabook.compose.domain.model.RutorTopic
                            .isRutor(details.topicId)
                    ) {
                        R.string.topicAddedLabelRutor
                    } else {
                        R.string.topicAddedLabel
                    }
                FactTile(Icons.Default.Publish, it, stringResource(label), tile)
            }
        if (quality.isNotEmpty()) {
            FactTile(Icons.Default.GraphicEq, quality.joinToString(" · "), stringResource(R.string.topicQualityLabel), tile)
        }
        if (details.size.isNotBlank()) {
            FactTile(
                Icons.Default.Storage,
                com.jabook.app.jabook.compose.core.util.UiFormatters
                    .localizeSizeText(details.size, LocalContext.current.resources),
                stringResource(R.string.sizeLabel),
                tile,
            )
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = tile,
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PeerStat(
                        icon = Icons.Filled.ArrowUpward,
                        label = stringResource(R.string.seeders),
                        count = details.seeders,
                        tint = statusTint(SeederGreen, SeederGreenLight),
                    )
                    PeerStat(
                        icon = Icons.Filled.ArrowDownward,
                        label = stringResource(R.string.leechers),
                        count = details.leechers,
                        tint = statusTint(LeecherOrange, LeecherOrangeLight),
                    )
                }
                Text(
                    text = stringResource(R.string.topicPeersLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FactTile(
    icon: ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Column {
                Text(text = value, style = MaterialTheme.typography.titleSmall)
                Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "14:22:11" -> "14 h 22 min"; anything else is shown as is. */
@Composable
private fun formatRunningTime(raw: String): String {
    val match = RUNNING_TIME.matchEntire(raw.trim()) ?: return raw
    val hours = match.groupValues[1].toInt()
    val minutes = match.groupValues[2].toInt()
    return stringResource(R.string.topicRunningTime, hours, minutes)
}

private val RUNNING_TIME = Regex("""(\d{1,3}):(\d{2})(?::\d{2})?""")

/** Remaining release fields (section, registration, every parsed post field) in a card that starts folded. */
@Composable
private fun ReleaseInfoCard(details: RutrackerTopicDetails) {
    val rows =
        buildList {
            if (details.category.isNotBlank()) add(stringResource(R.string.topicSectionLabel) to details.category)
            details.registeredDate?.takeIf(String::isNotBlank)?.let { registered ->
                val downloads =
                    details.downloadsCount
                        ?.takeIf(String::isNotBlank)
                        ?.let {
                            " • " + stringResource(R.string.downloadedLabel) + stringResource(R.string.downloadedTimes, it).trim()
                        }.orEmpty()
                add(stringResource(R.string.registeredLabel) to registered + downloads)
            }
            // The parser also stores normalized camelCase keys next to the site labels; fields shown above are skipped.
            details.allMetadata.forEach { (label, value) ->
                if (label !in SHOWN_ELSEWHERE && !label.matches(INTERNAL_METADATA_KEY) && value.isNotBlank()) add(label to value)
            }
        }
    if (rows.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    androidx.compose.material3.OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.topicAboutRelease),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = stringResource(if (expanded) R.string.collapse else R.string.expand),
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rows.forEach { (label, value) -> MetadataRow(label, value) }
            }
        }
    }
}

private val SHOWN_ELSEWHERE =
    setOf(
        "Автор",
        "Author",
        "author",
        "Исполнитель",
        "Narrator",
        "performer",
        "Цикл",
        "Серия",
        "series",
        "Время звучания",
        "Duration",
        "duration",
        "bitrate",
        "codec",
        "genre",
        "Жанр",
        "publisher",
        "year",
        "Год выпуска",
        "addedDate",
        "Описание",
        "Битрейт аудио",
        "Аудиокодек",
    )
