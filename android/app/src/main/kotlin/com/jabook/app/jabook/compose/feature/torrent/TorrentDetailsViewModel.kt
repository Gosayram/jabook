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

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.data.model.DownloadStatus
import com.jabook.app.jabook.compose.data.repository.BooksRepository
import com.jabook.app.jabook.compose.data.torrent.TorrentDownload
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.Chapter
import com.jabook.app.jabook.compose.navigation.TorrentDetailsRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@HiltViewModel
public class TorrentDetailsViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val torrentManager: TorrentManager,
        private val torrentDownloadRepository: com.jabook.app.jabook.compose.data.torrent.TorrentDownloadRepository,
        private val booksRepository: BooksRepository,
        savedStateHandle: SavedStateHandle,
        private val streamingMonitor: TorrentStreamingMonitor,
        private val loggerFactory: com.jabook.app.jabook.compose.core.logger.LoggerFactory,
    ) : ViewModel() {
        private val logger = loggerFactory.get("TorrentDetailsViewModel")
        private val route = savedStateHandle.toRoute<TorrentDetailsRoute>()
        public val hash: String = route.hash

        public val download: StateFlow<TorrentDownload?> =
            // Room too, as in the list: a finished torrent is not in the session after a restart.
            combine(torrentManager.downloadsFlow, torrentDownloadRepository.getAllFlow()) { live, stored ->
                live[hash] ?: stored.firstOrNull { it.hash == hash }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null,
            )

        public val isBuffering: StateFlow<Boolean> = streamingMonitor.isBuffering
        public val monitoredHash: StateFlow<String?> = streamingMonitor.monitoredHash

        private val _navigationEvent = Channel<String>(Channel.BUFFERED)
        public val navigationEvent: Flow<String> = _navigationEvent.receiveAsFlow()

        private val _messages = Channel<String>(Channel.BUFFERED)
        public val messages: Flow<String> = _messages.receiveAsFlow()

        private fun emitMessage(message: String?) {
            message?.let { _messages.trySend(it) }
        }

        public fun playFile(file: com.jabook.app.jabook.compose.data.torrent.TorrentFile) {
            viewModelScope.launch {
                try {
                    playFileInternal(file)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Failed to play torrent file ${file.path}" }
                    emitMessage(
                        context.getString(
                            R.string.failedToStartDownloadWithError,
                            e.message ?: context.getString(R.string.unknownError),
                        ),
                    )
                }
            }
        }

        private suspend fun playFileInternal(file: com.jabook.app.jabook.compose.data.torrent.TorrentFile) {
            // The live map is empty when the libtorrent session is stopped (e.g. app
            // restarted, or session torn down) even though the DB still has the row —
            // fall back to the persisted row so the file stays playable.
            val currentDownload =
                download.value ?: torrentDownloadRepository.getByHash(hash) ?: return
            val savePath = currentDownload.savePath.ifBlank { return }

            // 1. Enable streaming
            torrentManager.enableStreaming(hash)
            // Prioritize this file (7 = top priority)
            torrentManager.prioritizeFile(hash, file.index, 7)

            // 2. Wait for buffer
            // Monitor will update isBuffering state automatically

            var attempts: Int = 0
            val maxAttempts: Int = 60 // 30 seconds (500ms * 60)
            while (!torrentManager.isFileReadyForStreaming(hash, file.index) && attempts < maxAttempts) {
                kotlinx.coroutines.delay(500L)
                attempts++
            }

            if (attempts >= maxAttempts) {
                // Buffer not ready within 30s — playback will likely stutter. Proceed
                // (the buffer monitor will pause/resume), but surface the risk clearly.
                logger.w {
                    "File buffer not ready after 30s for hash=$hash file=${file.index}; " +
                        "starting playback anyway"
                }
            }

            // 3. Start monitoring
            streamingMonitor.startMonitoring(hash, file.index)

            // 4. Prepare Book & Chapter

            val bookId: String = "torrent_${hash}_${file.index}"
            val absolutePath = File(savePath, file.path).absolutePath
            val title = File(file.path).name

            val book =
                Book(
                    id = bookId,
                    title = title,
                    author = context.getString(R.string.torrent_stream_author),
                    // Embedded-artwork fallback: no extracted cover exists for torrent
                    // streaming books, so Coil's EmbeddedArtworkFetcher decodes the tag art.
                    coverUrl = com.jabook.app.jabook.compose.core.util.EmbeddedArtworkFetcher.SCHEME + absolutePath,
                    description = context.getString(R.string.streaming_from_torrent, currentDownload.name),
                    totalDuration = 0.seconds,
                    currentPosition = 0.seconds,
                    progress = 0f,
                    currentChapterIndex = 0,
                    downloadStatus = DownloadStatus.DOWNLOADED, // Mark as downloaded to allow playback
                    downloadProgress = file.progress,
                    localPath = absolutePath,
                    addedDate = System.currentTimeMillis(),
                    lastPlayedDate = System.currentTimeMillis(),
                    isFavorite = false,
                    sourceUrl = null,
                )

            val chapter =
                Chapter(
                    id = "${bookId}_ch1",
                    bookId = bookId,
                    title = title,
                    chapterIndex = 0,
                    fileIndex = 0,
                    duration = 0.seconds,
                    fileUrl = absolutePath,
                    position = 0.seconds,
                    isCompleted = false,
                    isDownloaded = true,
                )

            // 5. Save to repository (Using addBooks because it handles chapters)
            // An existing row holds the position and the favorite mark: adding it again would reset them.
            if (booksRepository.getBook(bookId).first() == null) {
                booksRepository.addBooks(listOf(book to listOf(chapter)))
            }

            // 6. Navigate
            _navigationEvent.send(bookId)
        }

        override fun onCleared() {
            super.onCleared()
            // Stop monitoring when ViewModel is cleared (screen closed)
            // Note: If user navigates to PlayerScreen, this ViewModel might be kept alive if it's in backstack?
            // "TorrentStrings" screen is "TorrentDetailsScreen".
            // If we utilize Navigation, valid approach.
            // But if user plays in background?
            // The Monitoring should typically persist while playing.
            // But if we scope it to ViewModel, it dies with the UI flow.
            // Ideally Monitor should be started by Service or be global.
            // Since we made it Singleton, we can leave it running?
            // "stopMonitoring" call here might kill it prematurely if user goes to Player Screen.
            // Let's NOT call stopMonitoring here if we want background playback monitoring.
            // But we need to stop it EVENTUALLY.
            // The monitor tracks "isPlaying". If player stops, it does nothing.
            // But it keeps polling.
            // Let's rely on explicit stop or when new stream starts.
            // Or add a timeout in Monitor if not playing for X minutes.
            // For now, removing onCleared stop to allow background playback monitoring.
        }

        public fun updateFileSelection(selectedIndices: Set<Int>) {
            viewModelScope.launch {
                // Same fallback as playFile: the live map is empty after a session
                // restart, but the DB row still has the file list.
                val currentDownload = download.value ?: torrentDownloadRepository.getByHash(hash)
                if (currentDownload == null) {
                    logger.e { "Cannot update file selection: download $hash not found" }
                    emitMessage(context.getString(R.string.downloadNotFoundTorrent))
                    return@launch
                }
                val files = currentDownload.files

                // Map to priorities list matching file order
                val priorities =
                    files.map { file ->
                        if (selectedIndices.contains(file.index)) {
                            4 // Default/Normal priority
                        } else {
                            0 // Do not download
                        }
                    }

                torrentManager.prioritizeFiles(hash, priorities)
            }
        }
    }
