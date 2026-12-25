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

import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.domain.model.BookmarkItem
import com.jabook.app.jabook.compose.domain.model.Chapter
import com.jabook.app.jabook.util.LogUtils
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.abs

@Composable
public fun BookmarksSheet(
    bookmarks: ImmutableList<BookmarkItem>,
    currentPositionMs: Long,
    chapters: ImmutableList<Chapter>,
    currentChapterIndex: Int,
    onJumpToBookmark: (BookmarkItem) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onAddBookmark: (() -> Unit)? = null,
    // The sheet covers the screen's own snackbar: "Bookmark deleted · Undo" was invisible while it was open.
    snackbarHost: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Visible way to add one: long-press on the seekbar alone was undiscoverable.
            if (onAddBookmark != null) {
                FilledTonalButton(onClick = onAddBookmark, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = null)
                    Text(stringResource(R.string.addBookmark), modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (bookmarks.isNotEmpty()) {
                Text(
                    text = pluralStringResource(R.plurals.bookmarkCount, bookmarks.size, bookmarks.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.close),
                )
            }
        }

        HorizontalDivider()

        if (bookmarks.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmark,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(48.dp),
                )
                Text(
                    text = stringResource(R.string.noBookmarks),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.noBookmarksDescription),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(bookmarks, key = { it.id }, contentType = { "bookmark" }) { bookmark ->
                    BookmarkItemRow(
                        bookmark = bookmark,
                        currentPositionMs = currentPositionMs,
                        currentChapterIndex = currentChapterIndex,
                        chapters = chapters,
                        onJump = { onJumpToBookmark(bookmark) },
                        onDelete = { onDeleteBookmark(bookmark.id) },
                    )
                }
            }
        }
        snackbarHost()
    }
}

@Composable
private fun BookmarkItemRow(
    bookmark: BookmarkItem,
    currentPositionMs: Long,
    currentChapterIndex: Int,
    chapters: ImmutableList<Chapter>,
    onJump: () -> Unit,
    onDelete: () -> Unit,
) {
    val chapterName =
        com.jabook.app.jabook.compose.core.util.ChapterUtils.displayTitle(
            chapters.getOrNull(bookmark.chapterIndex)?.title,
            bookmark.chapterIndex,
            stringResource(R.string.chapter_prefix),
        )
    val isActive =
        bookmark.chapterIndex == currentChapterIndex &&
            abs(bookmark.positionMs - currentPositionMs) < 5000

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.outlinedCardColors(
                containerColor =
                    if (isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
            ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val voiceNotePath = bookmark.noteAudioPath
            if (voiceNotePath.isNullOrBlank()) {
                Icon(
                    imageVector = Icons.Filled.Bookmark,
                    contentDescription = null,
                    tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            } else {
                VoiceNoteButton(voiceNotePath)
            }

            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = chapterName,
                    style = MaterialTheme.typography.bodyMedium,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                )
                Text(
                    text = UiFormatters.formatDuration(bookmark.positionMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                bookmark.noteText?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(onClick = onJump) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.jumpToBookmark),
                    modifier = Modifier.size(24.dp),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.deleteBookmark),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** Plays a saved voice note. Taking audio focus pauses the book meanwhile and stops any other note. */
@Composable
private fun VoiceNoteButton(path: String) {
    val context = LocalContext.current
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val focusRequest =
        remember(path) {
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setOnAudioFocusChangeListener { change ->
                    if (change < 0) {
                        releaseBookmarkAudioPlayer(player)
                        player = null
                    }
                }.build()
        }

    fun stop() {
        releaseBookmarkAudioPlayer(player)
        player = null
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
    DisposableEffect(path) { onDispose { if (player != null) stop() } }

    IconButton(
        onClick = {
            if (player != null) {
                stop()
            } else if (audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val newPlayer = MediaPlayer()
                player = newPlayer
                runCatching {
                    newPlayer.setDataSource(path)
                    newPlayer.setOnCompletionListener { stop() }
                    newPlayer.setOnPreparedListener { if (player === it) it.start() }
                    newPlayer.setOnErrorListener { _, _, _ ->
                        stop()
                        Toast.makeText(context, R.string.errorPlayingVoiceNote, Toast.LENGTH_SHORT).show()
                        true
                    }
                    newPlayer.prepareAsync()
                }.onFailure {
                    LogUtils.e("BookmarksSheet", "Failed to play a voice note", it)
                    stop()
                    Toast.makeText(context, R.string.errorPlayingVoiceNote, Toast.LENGTH_SHORT).show()
                }
            }
        },
    ) {
        Icon(
            imageVector = if (player == null) Icons.Filled.Mic else Icons.Filled.Stop,
            contentDescription = stringResource(if (player == null) R.string.playVoiceNote else R.string.stopPlayback),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}
