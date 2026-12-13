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

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.data.permissions.PersistedTreeUriPermissionGuard
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.designsystem.component.ConfirmDialog
import com.jabook.app.jabook.compose.designsystem.component.DialogConfirmButton
import com.jabook.app.jabook.compose.designsystem.component.DialogDismissButton
import com.jabook.app.jabook.compose.designsystem.component.EmptyState
import com.jabook.app.jabook.compose.designsystem.component.ErrorScreen
import com.jabook.app.jabook.compose.designsystem.component.JabookSnackbarHost
import com.jabook.app.jabook.compose.designsystem.component.LoadingScreen
import com.jabook.app.jabook.compose.domain.model.DownloadHistoryItem
import com.jabook.app.jabook.compose.feature.festive.snowy

/**
 * Screen for managing torrent downloads
 */
@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3WindowSizeClassApi::class,
)
@Composable
public fun TorrentDownloadsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToDetails: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFindBooks: (() -> Unit)? = null,
    viewModel: TorrentDownloadsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val persistedTreePermissionGuard =
        remember(context) {
            PersistedTreeUriPermissionGuard(
                takePermission = { uri ->
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                },
                releasePermission = {},
                isPermissionPersisted = { uri ->
                    context.contentResolver.persistedUriPermissions.any {
                        it.uri == uri && it.isReadPermission && it.isWritePermission
                    }
                },
            )
        }
    val windowSizeClass = LocalWindowSizeClass.current
    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val showCompletedOnly by viewModel.showCompletedOnly.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvent.collect(snackbarHostState::showSnackbar)
    }

    var downloadToDelete by remember { mutableStateOf<TorrentDownload?>(null) }
    var showDeleteCompletedDialog by rememberSaveable { mutableStateOf(false) }

    val pendingMagnetLink by viewModel.pendingMagnetLink.collectAsStateWithLifecycle()
    val pendingDownloadPath by viewModel.pendingDownloadPath.collectAsStateWithLifecycle()

    // Folder picker launcher for Add Dialog
    val folderLauncher =
        rememberLauncherForActivityResult(
            contract =
                ActivityResultContracts
                    .OpenDocumentTree(),
        ) { uri ->
            uri?.takeIf(persistedTreePermissionGuard::take)?.let {
                viewModel.updatePendingPathFromUri(it.toString())
            }
        }

    // Add Torrent Dialog
    if (pendingMagnetLink != null) {
        AlertDialog(
            onDismissRequest = { viewModel.cancelAddTorrent() },
            title = { Text(stringResource(R.string.add_torrent_title)) },
            text = {
                Column {
                    val link = pendingMagnetLink.orEmpty()
                    // The release name (dn=) says what is being added; the raw link is noise, so it shrinks to one line.
                    magnetDisplayName(link)?.let { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.magnet_link_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = link,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )

                    Text(
                        text = stringResource(R.string.download_location_label),
                        style = MaterialTheme.typography.labelMedium,
                    )

                    OutlinedTextField(
                        value = pendingDownloadPath,
                        onValueChange = {}, // Read-only
                        readOnly = true,
                        trailingIcon = {
                            IconButton(onClick = { folderLauncher.launch(null) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = stringResource(R.string.change_folder),
                                )
                            }
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                    )
                }
            },
            confirmButton = {
                DialogConfirmButton(text = stringResource(R.string.add_button), onClick = { viewModel.confirmAddTorrent() })
            },
            dismissButton = { DialogDismissButton(onClick = { viewModel.cancelAddTorrent() }) },
        )
    }

    if (downloadToDelete != null) {
        var deleteFiles by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { downloadToDelete = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.deleteDownloadTitle)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.deleteDownloadConfirmMessage,
                            downloadToDelete?.name.orEmpty(),
                        ),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .padding(top = 16.dp)
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = deleteFiles,
                                    role = Role.Checkbox,
                                    onValueChange = { deleteFiles = it },
                                ),
                    ) {
                        Checkbox(
                            checked = deleteFiles,
                            onCheckedChange = null,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.deleteDownloadWithFiles))
                    }
                }
            },
            confirmButton = {
                DialogConfirmButton(
                    text = stringResource(R.string.delete_download),
                    destructive = true,
                    onClick = {
                        downloadToDelete?.let { viewModel.deleteDownload(it.hash, deleteFiles) }
                        downloadToDelete = null
                    },
                )
            },
            dismissButton = { DialogDismissButton(onClick = { downloadToDelete = null }) },
        )
    }

    if (showDeleteCompletedDialog) {
        // ponytail: decorative Delete icon (contentDescription = null) dropped — ConfirmDialog is text-only
        ConfirmDialog(
            title = stringResource(R.string.delete_download),
            text = stringResource(R.string.deleteAllCompletedConfirmMessage),
            confirmLabel = stringResource(R.string.delete_download),
            destructive = true,
            onConfirm = {
                viewModel.deleteAllCompleted()
                showDeleteCompletedDialog = false
            },
            onDismiss = { showDeleteCompletedDialog = false },
        )
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        // TopAppBar applies statusBars insets itself; zeroed to avoid double inset under NavigationSuiteScaffold.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { JabookSnackbarHost(snackbarHostState) },
        topBar = {
            com.jabook.app.jabook.compose.feature.festive.FestiveTopBar {
                TopAppBar(
                    windowInsets =
                        com.jabook.app.jabook.compose.feature.festive.festiveTopBarInsets(
                            androidx.compose.material3.TopAppBarDefaults.windowInsets,
                        ),
                    title = { Text(stringResource(R.string.downloads)) },
                    // Top-level tab: no up arrow (Material 3); system back still works.
                    scrollBehavior = scrollBehavior,
                    actions = {
                        // Bulk actions only make sense once there is something to act on.
                        if (uiState !is TorrentDownloadsUiState.Success) return@TopAppBar
                        Box {
                            var menuExpanded by remember { mutableStateOf(false) }

                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.more_options),
                                )
                            }

                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                // Pause All
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.pauseAll)) },
                                    onClick = {
                                        viewModel.pauseAll()
                                        menuExpanded = false
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Pause, null)
                                    },
                                )

                                // Resume All
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.resumeAll)) },
                                    onClick = {
                                        viewModel.resumeAll()
                                        menuExpanded = false
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.PlayArrow, null)
                                    },
                                )

                                // Delete Completed
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.deleteAllCompleted)) },
                                    onClick = {
                                        showDeleteCompletedDialog = true
                                        menuExpanded = false
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Delete, null)
                                    },
                                )
                            }
                        }
                    },
                )
            }
        },
        modifier = modifier.fillMaxSize(),
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            when (val state = uiState) {
                is TorrentDownloadsUiState.Loading -> {
                    LoadingScreen()
                }

                is TorrentDownloadsUiState.Empty -> {
                    // Not a dead end: say how downloads appear and offer the way there.
                    EmptyState(
                        message = stringResource(R.string.no_downloads),
                        subtitle = stringResource(R.string.noDownloadsHint),
                        icon = Icons.Filled.Download,
                        ctaText = onFindBooks?.let { stringResource(R.string.search_rutracker) },
                        onCta = onFindBooks,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                is TorrentDownloadsUiState.Error -> {
                    ErrorScreen(
                        message = state.message,
                        onRetry = { viewModel.retryLoad() },
                    )
                }

                is TorrentDownloadsUiState.Success -> {
                    TorrentDownloadsList(
                        activeDownloads = state.activeDownloads,
                        pausedDownloads = state.pausedDownloads,
                        completedDownloads = state.completedDownloads,
                        errorDownloads = state.errorDownloads,
                        historyItems = state.historyItems,
                        downloadingCount = state.downloadingCount,
                        totalDownloadSpeed = state.totalDownloadSpeed,
                        queuedCount = state.queuedCount,
                        audiobookStorageUsed = state.audiobookStorageUsed,
                        totalStorageUsed = state.totalStorageUsed,
                        availableStorage = state.availableStorage,
                        onPauseClick = { hash -> viewModel.pauseDownload(hash) },
                        onResumeClick = { hash -> viewModel.resumeDownload(hash) },
                        onDeleteClick = { download -> downloadToDelete = download },
                        onItemClick = { download -> onNavigateToDetails(download.hash) },
                        onOpenBook = { bookId -> onNavigateToDetails(bookId) },
                        showCompletedOnly = showCompletedOnly,
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TorrentDownloadsList(
    activeDownloads: List<TorrentDownload>,
    pausedDownloads: List<TorrentDownload>,
    completedDownloads: List<TorrentDownload>,
    errorDownloads: List<TorrentDownload>,
    historyItems: List<DownloadHistoryItem>,
    downloadingCount: Int,
    totalDownloadSpeed: Long,
    queuedCount: Int,
    audiobookStorageUsed: Long,
    totalStorageUsed: Long,
    availableStorage: Long,
    onPauseClick: (String) -> Unit,
    onResumeClick: (String) -> Unit,
    onDeleteClick: (TorrentDownload) -> Unit,
    onItemClick: (TorrentDownload) -> Unit,
    onOpenBook: (String) -> Unit,
    showCompletedOnly: Boolean,
    contentPadding: Dp,
    itemSpacing: Dp,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(contentPadding),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        // Active summary card
        if (!showCompletedOnly && activeDownloads.isNotEmpty()) {
            item {
                ActiveDownloadsSummaryCard(
                    downloadingCount = downloadingCount,
                    downloadSpeed = totalDownloadSpeed,
                    queuedCount = queuedCount,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Storage summary card
        if (!showCompletedOnly && availableStorage > 0) {
            item {
                StorageSummaryCard(
                    audiobookStorageUsed = audiobookStorageUsed,
                    totalStorageUsed = totalStorageUsed,
                    availableStorage = availableStorage,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!showCompletedOnly) {
            // Active downloads
            if (activeDownloads.isNotEmpty()) {
                stickyHeader {
                    SectionHeader(title = stringResource(R.string.downloading_state))
                }
                items(activeDownloads, key = { it.hash }, contentType = { "download_item" }) { download ->
                    TorrentDownloadItem(
                        download = download,
                        onPauseClick = { onPauseClick(download.hash) },
                        onResumeClick = { onResumeClick(download.hash) },
                        onDeleteClick = { onDeleteClick(download) },
                        onItemClick = { onItemClick(download) },
                    )
                }
            }

            // Paused downloads
            if (pausedDownloads.isNotEmpty()) {
                stickyHeader {
                    SectionHeader(title = stringResource(R.string.paused_state))
                }
                items(pausedDownloads, key = { it.hash }, contentType = { "download_item" }) { download ->
                    TorrentDownloadItem(
                        download = download,
                        onPauseClick = { onPauseClick(download.hash) },
                        onResumeClick = { onResumeClick(download.hash) },
                        onDeleteClick = { onDeleteClick(download) },
                        onItemClick = { onItemClick(download) },
                    )
                }
            }
        }

        // Completed downloads
        if (completedDownloads.isNotEmpty()) {
            stickyHeader {
                SectionHeader(title = stringResource(R.string.completed_state))
            }
            items(completedDownloads, key = { it.hash }, contentType = { "download_item" }) { download ->
                TorrentDownloadItem(
                    download = download,
                    onPauseClick = { onPauseClick(download.hash) },
                    onResumeClick = { onResumeClick(download.hash) },
                    onDeleteClick = { onDeleteClick(download) },
                    onItemClick = { onItemClick(download) },
                )
            }
        }

        // Error downloads
        if (!showCompletedOnly && errorDownloads.isNotEmpty()) {
            stickyHeader {
                SectionHeader(title = stringResource(R.string.error_state))
            }
            items(errorDownloads, key = { it.hash }, contentType = { "download_item" }) { download ->
                TorrentDownloadItem(
                    download = download,
                    onPauseClick = { onPauseClick(download.hash) },
                    onResumeClick = { onResumeClick(download.hash) },
                    onDeleteClick = { onDeleteClick(download) },
                    onItemClick = { onItemClick(download) },
                )
            }
        }

        // History section (past completed/failed/cancelled downloads)
        if (historyItems.isNotEmpty()) {
            stickyHeader {
                SectionHeader(title = stringResource(R.string.downloadsHistorySection, historyItems.size))
            }
            items(historyItems, key = { it.id }, contentType = { "history_item" }) { item ->
                DownloadHistoryItemRow(
                    item = item,
                    onOpenBook = onOpenBook,
                    // History rows don't persist the source magnet link, so retry can't be wired yet.
                    onRetry = null,
                )
            }
        }
    }
}

/**
 * Active downloads summary card showing count and speed.
 */
@Composable
private fun ActiveDownloadsSummaryCard(
    downloadingCount: Int,
    downloadSpeed: Long,
    queuedCount: Int,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.snowy("downloads_active", 12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
        ) {
            Text(
                text = stringResource(R.string.downloadsActiveSummary),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text =
                    if (downloadSpeed > 0) {
                        stringResource(
                            R.string.downloadsActiveStats,
                            downloadingCount,
                            UiFormatters.formatSpeedBytes(downloadSpeed, LocalContext.current.resources),
                            queuedCount,
                        )
                    } else if (downloadingCount > 0 || queuedCount > 0) {
                        stringResource(R.string.downloadsPausedNoSpeed, downloadingCount, queuedCount)
                    } else {
                        stringResource(R.string.no_active_downloads)
                    },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Storage summary card showing used/available space with breakdown.
 */
@Composable
private fun StorageSummaryCard(
    audiobookStorageUsed: Long,
    totalStorageUsed: Long,
    availableStorage: Long,
    modifier: Modifier = Modifier,
) {
    val totalStorage = audiobookStorageUsed + totalStorageUsed
    val usageFraction = if (totalStorage > 0) audiobookStorageUsed.toFloat() / totalStorage.toFloat() else 0f

    Card(
        modifier = modifier.snowy("downloads_storage", 12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
        ) {
            Text(
                text = stringResource(R.string.storageSummaryTitle),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text =
                    stringResource(
                        R.string.storageUsedLabel,
                        UiFormatters.formatFileSize(audiobookStorageUsed, LocalContext.current.resources),
                        UiFormatters.formatFileSize(availableStorage, LocalContext.current.resources),
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            // Legend for audiobooks vs downloading
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(12.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                    Text(
                        text = stringResource(R.string.storageLegendAudiobooks),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(12.dp)
                                .background(MaterialTheme.colorScheme.secondary, CircleShape),
                    )
                    Text(
                        text = stringResource(R.string.storageLegendDownloading),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .semantics { heading() },
    )
}

/** The release name from a magnet link's dn= parameter, decoded; null when absent. */
internal fun magnetDisplayName(magnet: String): String? =
    magnet
        .substringAfter('?', "")
        .split('&')
        .firstOrNull { it.startsWith("dn=") }
        ?.removePrefix("dn=")
        ?.let { runCatching { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }.getOrNull() }
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
