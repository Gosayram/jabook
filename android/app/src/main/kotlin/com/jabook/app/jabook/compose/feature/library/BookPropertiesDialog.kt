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

package com.jabook.app.jabook.compose.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.domain.model.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Dialog showing detailed properties of an audiobook.
 *
 * Displays:
 * - Title and Author
 * - Date added
 * - Directory path
 * - Total duration
 * - File size (if available)
 * - Number of chapters
 */
@Composable
public fun BookPropertiesDialog(
    book: Book,
    onPickCover: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            colors = CardDefaults.cardColors(containerColor = AlertDialogDefaults.containerColor),
        ) {
            Column(
                // Scrolls: in landscape or with a large font the cover button did not fit.
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header with close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.bookProperties),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                        )
                    }
                }

                // Book title and author
                PropertyRow(
                    label = stringResource(R.string.title),
                    value = book.title,
                )

                if (book.author.isNotBlank()) {
                    PropertyRow(
                        label = stringResource(R.string.author),
                        value = book.author,
                    )
                }

                // Date added
                PropertyRow(
                    label = stringResource(R.string.dateAdded),
                    value = formatDate(book.addedDate),
                )

                // Directory
                book.localPath?.let { path ->
                    PropertyRow(
                        label = stringResource(R.string.directory),
                        // Usually the book's own folder already; its parent only for a single-file book.
                        value = remember(path) { File(path).takeIf { it.isFile }?.parent ?: path },
                        isPath = true,
                    )
                }

                // Duration
                PropertyRow(
                    label = stringResource(R.string.duration),
                    value = UiFormatters.formatDuration(book.totalDuration.inWholeMilliseconds),
                )

                // File size (if available) — off-load to IO to avoid ANR on large dirs
                book.localPath?.let { path ->
                    var size by remember(path) { mutableLongStateOf(-1L) }
                    LaunchedEffect(path) {
                        size = calculateDirectorySize(path)
                    }
                    if (size > 0) {
                        PropertyRow(
                            label = stringResource(R.string.size),
                            value = UiFormatters.formatFileSize(size, androidx.compose.ui.platform.LocalContext.current.resources),
                        )
                    }
                }

                // Progress
                if (book.progress > 0f) {
                    PropertyRow(
                        label = stringResource(R.string.progress),
                        value = UiFormatters.formatPercent(book.progress),
                    )
                }

                TextButton(
                    onClick = onPickCover,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    Text(text = stringResource(R.string.changeCover))
                }
            }
        }
    }
}

/**
 * Single property row with label and value.
 */
@Composable
private fun PropertyRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    isPath: Boolean = false,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = value,
            style =
                if (isPath) {
                    MaterialTheme.typography.bodySmall
                } else {
                    MaterialTheme.typography.bodyMedium
                },
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * Format timestamp to readable date.
 */
private fun formatDate(timestamp: Long): String =
    java.time.Instant
        .ofEpochMilli(timestamp)
        .atZone(java.time.ZoneId.systemDefault())
        .format(
            java.time.format.DateTimeFormatter
                .ofPattern("dd MMM yyyy, HH:mm"),
        )

/**
 * Calculate total size of directory off the main thread.
 * Uses okio FileSystem for correct symlink handling and single-syscall metadata.
 */
private suspend fun calculateDirectorySize(path: String): Long =
    withContext(Dispatchers.IO) {
        try {
            val file = File(path)
            if (file.isDirectory) {
                FileSystem.SYSTEM
                    .listRecursively(file.toOkioPath())
                    .mapNotNull { FileSystem.SYSTEM.metadataOrNull(it)?.let { m -> if (m.isRegularFile) m.size else null } }
                    .sum()
            } else {
                FileSystem.SYSTEM.metadataOrNull(file.toOkioPath())?.size ?: file.length()
            }
        } catch (e: Exception) {
            0L
        }
    }
