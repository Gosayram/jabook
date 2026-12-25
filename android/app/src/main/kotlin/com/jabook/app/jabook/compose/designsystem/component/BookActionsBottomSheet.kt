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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.BookActionsProvider

/**
 * Modal bottom sheet with contextual actions for a book.
 *
 * Displays available contextual actions based on BookActionsProvider configuration.
 * Actions include:
 * - Share book details/link
 * - Delete book from library
 * - Add to playlist
 * - Show detailed information
 *
 * @param book The book for which to show actions
 * @param actionsProvider Provider containing action callbacks
 * @param onDismiss Callback when sheet is dismissed
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun BookActionsBottomSheet(
    book: Book,
    actionsProvider: BookActionsProvider,
    onDismiss: () -> Unit,
) {
    val onDeleteBook = actionsProvider.onDeleteBook
    var showDeleteConfirmation by remember(book.id) { mutableStateOf(false) }
    var deleteFiles by remember(book.id) { mutableStateOf(false) }
    var showResetConfirmation by remember(book.id) { mutableStateOf(false) }

    JabookModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Sheet header with book title
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            HorizontalDivider()

            // Share action
            actionsProvider.onShareBook?.let { onShare ->
                ListItem(
                    leadingContent = { Icon(Icons.Default.Share, contentDescription = null) },
                    modifier =
                        Modifier.clickable(role = Role.Button) {
                            onShare(book.id)
                            onDismiss()
                        },
                ) {
                    Text(stringResource(R.string.share))
                }
            }

            // Add to Playlist action
            actionsProvider.onAddToPlaylist?.let { onAdd ->
                ListItem(
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                    modifier =
                        Modifier.clickable(role = Role.Button) {
                            onAdd(book.id)
                            onDismiss()
                        },
                ) {
                    Text(stringResource(R.string.addToPlaylist))
                }
            }

            // Book Info action
            actionsProvider.onShowBookInfo?.let { onInfo ->
                ListItem(
                    leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                    modifier =
                        Modifier.clickable(role = Role.Button) {
                            onInfo(book.id)
                            onDismiss()
                        },
                ) {
                    Text(stringResource(R.string.bookInfo))
                }
            }

            // Progress actions: finish an unfinished book, reset a started one (confirmed: it loses the position)
            actionsProvider.onSetFinished?.let { onSetFinished ->
                if (!book.isCompleted) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.DoneAll, contentDescription = null) },
                        modifier =
                            Modifier.clickable(role = Role.Button) {
                                onSetFinished(book.id, true)
                                onDismiss()
                            },
                    ) {
                        Text(stringResource(R.string.markAsFinished))
                    }
                }
                if (book.isStarted || book.isCompleted) {
                    ListItem(
                        leadingContent = { Icon(Icons.Default.Replay, contentDescription = null) },
                        modifier = Modifier.clickable(role = Role.Button) { showResetConfirmation = true },
                    ) {
                        Text(stringResource(R.string.resetProgress))
                    }
                }
            }

            // Delete action (with different styling)
            onDeleteBook?.let {
                HorizontalDivider()
                ListItem(
                    leadingContent = {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    modifier =
                        Modifier.clickable(role = Role.Button) {
                            showDeleteConfirmation = true
                        },
                ) {
                    Text(
                        stringResource(R.string.removeFromLibraryButton),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    val onSetFinished = actionsProvider.onSetFinished
    if (showResetConfirmation && onSetFinished != null) {
        ConfirmDialog(
            title = stringResource(R.string.resetProgressConfirmTitle),
            text = stringResource(R.string.resetProgressConfirmText),
            confirmLabel = stringResource(R.string.resetProgressConfirm),
            onConfirm = {
                showResetConfirmation = false
                onSetFinished(book.id, false)
                onDismiss()
            },
            onDismiss = { showResetConfirmation = false },
        )
    }

    if (showDeleteConfirmation && onDeleteBook != null) {
        ConfirmDialog(
            title = stringResource(R.string.removeFromLibraryTitle),
            text =
                stringResource(
                    if (deleteFiles) R.string.removeFromLibraryWithFilesMessage else R.string.removeFromLibraryMessage,
                ),
            confirmLabel = stringResource(R.string.deleteButton),
            destructive = true,
            onConfirm = {
                showDeleteConfirmation = false
                onDeleteBook(book.id, deleteFiles)
                onDismiss()
            },
            onDismiss = {
                showDeleteConfirmation = false
                deleteFiles = false
            },
            extraContent = {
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
                    Checkbox(checked = deleteFiles, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.removeFromLibraryDeleteFiles))
                }
            },
        )
    }
}
