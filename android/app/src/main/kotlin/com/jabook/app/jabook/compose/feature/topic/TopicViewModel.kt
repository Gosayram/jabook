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

package com.jabook.app.jabook.compose.feature.topic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.network.MirrorManager
import com.jabook.app.jabook.compose.data.network.SiteCheck
import com.jabook.app.jabook.compose.data.network.isSiteCheck
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.remote.RuTrackerError
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.repository.RutrackerRepository
import com.jabook.app.jabook.compose.data.torrent.MagnetUriValidationPolicy
import com.jabook.app.jabook.compose.data.torrent.TorrentAlreadyAddedException
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.domain.model.AuthStatus
import com.jabook.app.jabook.compose.domain.model.RutrackerTopicDetails
import com.jabook.app.jabook.compose.domain.repository.AuthRepository
import com.jabook.app.jabook.compose.domain.usecase.auth.WithAuthorisedCheckUseCase
import com.jabook.app.jabook.compose.feature.userMessageRes
import com.jabook.app.jabook.compose.navigation.TopicRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject

/**
 * UI State for Topic Screen.
 */
public sealed interface TopicUiState {
    public data object Loading : TopicUiState

    @Immutable
    public data class Success(
        val details: RutrackerTopicDetails,
        /** True when older comment pages remain (reverse pagination N-1 … 1). */
        val hasMorePages: Boolean = false,
    ) : TopicUiState

    @Immutable
    public data class Error(
        val message: String,
    ) : TopicUiState
}

/**
 * ViewModel for Topic Screen.
 *
 * Loads and displays detailed information about a RuTracker topic.
 */
@HiltViewModel
public class TopicViewModel
    @Inject
    constructor(
        private val rutrackerRepository: RutrackerRepository,
        private val authRepository: AuthRepository,
        private val torrentManager: TorrentManager,
        private val rutrackerApi: RutrackerApi,
        private val mirrorManager: MirrorManager,
        private val withAuthorisedCheckUseCase: WithAuthorisedCheckUseCase,
        private val avatarPreloader: AvatarPreloader,
        private val loggerFactory: LoggerFactory,
        private val settingsRepository: SettingsRepository,
        private val siteCheck: SiteCheck,
        @param:ApplicationContext private val context: Context,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val logger = loggerFactory.get("TopicViewModel")
        private val topicId: String = savedStateHandle.toRoute<TopicRoute>().topicId

        private val _uiState = MutableStateFlow<TopicUiState>(TopicUiState.Loading)
        public val uiState: StateFlow<TopicUiState> = _uiState.asStateFlow()

        private val _messages = Channel<String>(Channel.BUFFERED)
        public val messages: Flow<String> = _messages.receiveAsFlow()

        private fun emitMessage(message: String?) {
            message?.let { _messages.trySend(it) }
        }

        public val authStatus: StateFlow<AuthStatus> =
            authRepository.authStatus.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = AuthStatus.Unauthenticated,
            )

        private val _isRefreshing = MutableStateFlow(false)
        public val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

        // Pagination state
        private val _isLoadingMoreComments = MutableStateFlow(false)
        public val isLoadingMoreComments: StateFlow<Boolean> = _isLoadingMoreComments.asStateFlow()

        private val loadedComments = mutableListOf<com.jabook.app.jabook.compose.domain.model.RutrackerComment>()
        private var currentLoadedPage = 1
        private var nextPageToLoad: Int? = null // For reverse pagination: tracks next page to load (descending)
        private var refreshGeneration = 0 // bumped by each refresh; load-more drops pages from an older one

        /** The site asks for a check, so the screen shows the saved card (or an error) instead of its page. */
        public val siteBlocked: StateFlow<Boolean> = siteCheck.blocked

        private var retryAfterCheck: (() -> Unit)? = null

        init {
            loadTopicDetails()
            viewModelScope.launch {
                siteCheck.passed.collect {
                    refreshTopicDetails(silent = _uiState.value is TopicUiState.Success)
                    retryAfterCheck?.invoke()
                    retryAfterCheck = null
                }
            }
        }

        /** The user passes the check in the dialog; the topic then loads again and [retry] runs. */
        public fun openSiteCheck(
            url: String = getTopicUrl(),
            retry: (() -> Unit)? = null,
        ) {
            retryAfterCheck = retry
            siteCheck.ask(url, byUser = true)
        }

        private fun askSiteCheckIfBlocked() {
            val isRutor =
                com.jabook.app.jabook.compose.domain.model.RutorTopic
                    .isRutor(topicId)
            if (siteCheck.blocked.value && !isRutor) siteCheck.ask(getTopicUrl())
        }

        private fun loadTopicDetails() {
            viewModelScope.launch {
                // The index already knows the release (title, author, cover, size, seeds): show it at once
                // instead of a bare spinner while the topic page loads (it can take seconds through a mirror).
                val preview = rutrackerRepository.getIndexedTopicDetails(topicId)
                _uiState.value = preview?.let { TopicUiState.Success(it) } ?: TopicUiState.Loading
                _isRefreshing.value = preview != null
                // Reset pagination state on initial load
                loadedComments.clear()
                currentLoadedPage = 1
                nextPageToLoad = null

                // Fetch page 1 to get metadata (title, torrent info, total pages)
                val result = rutrackerRepository.getTopicDetails(topicId)

                when (result) {
                    is com.jabook.app.jabook.compose.domain.model.Result.Success -> {
                        val details = result.data
                        val totalPages = details.totalPages

                        // If multiple pages, fetch the LAST page first (newest comments)
                        if (totalPages > 1) {
                            val lastPageResult = rutrackerRepository.getTopicDetailsPage(topicId, totalPages)
                            when (lastPageResult) {
                                is com.jabook.app.jabook.compose.domain.model.Result.Success -> {
                                    // Preload avatars for last page comments
                                    avatarPreloader.preloadAvatars(context, lastPageResult.data.comments)

                                    // A page lists comments oldest first; the screen shows the newest first
                                    loadedComments.addAll(lastPageResult.data.comments.reversed())
                                    currentLoadedPage = totalPages
                                    nextPageToLoad = totalPages - 1 // Next page to load is N-1

                                    _uiState.value =
                                        TopicUiState.Success(
                                            details.copy(
                                                comments = loadedComments.toList(),
                                                currentPage = totalPages,
                                            ),
                                            hasMorePages = nextPageToLoad != null,
                                        )
                                }
                                is com.jabook.app.jabook.compose.domain.model.Result.Error -> {
                                    // Fallback to page 1 if last page fails. A silent refresh may have filled the list
                                    // meanwhile: skip ids already there (duplicate LazyColumn keys crash), as loadMore does.
                                    avatarPreloader.preloadAvatars(context, details.comments)
                                    val seenIds = loadedComments.mapTo(mutableSetOf()) { it.id }
                                    loadedComments.addAll(details.comments.reversed().filterNot { it.id in seenIds })
                                    _uiState.value =
                                        TopicUiState.Success(
                                            details.copy(comments = loadedComments.toList()),
                                        )
                                }
                                is com.jabook.app.jabook.compose.domain.model.Result.Loading -> {
                                    // Should not happen
                                }
                            }
                        } else {
                            // Single page: just reverse and show
                            avatarPreloader.preloadAvatars(context, details.comments)
                            val reversedComments = details.comments.reversed()
                            loadedComments.addAll(reversedComments)
                            currentLoadedPage = 1
                            nextPageToLoad = null

                            _uiState.value =
                                TopicUiState.Success(
                                    details.copy(comments = reversedComments),
                                    hasMorePages = false,
                                )
                        }
                    }
                    is com.jabook.app.jabook.compose.domain.model.Result.Error -> {
                        _uiState.value = TopicUiState.Error(context.getString(result.error.userMessageRes()))
                    }
                    is com.jabook.app.jabook.compose.domain.model.Result.Loading -> {
                        _uiState.value = TopicUiState.Loading
                    }
                }
                _isRefreshing.value = false
                askSiteCheckIfBlocked()
                fillMissingCover()
            }
        }

        /** A card without a cover looks it up (topic poster, index, public sources) and shows it once found. */
        private suspend fun fillMissingCover() {
            val shown = _uiState.value as? TopicUiState.Success ?: return
            if (shown.details.hasCover()) return
            val cover =
                (rutrackerRepository.fetchAndSaveCover(topicId) as? com.jabook.app.jabook.compose.domain.model.Result.Success)
                    ?.data
                    ?.takeIf(String::isNotBlank) ?: return
            val current = _uiState.value as? TopicUiState.Success ?: return
            _uiState.value = current.copy(details = current.details.copy(coverUrl = cover))
        }

        /**
         * Load more comments from the next page (reverse pagination: N-1, N-2, ..., 1).
         */
        public fun loadMoreComments() {
            val currentState = _uiState.value
            if (currentState !is TopicUiState.Success) return

            val pageToLoad = nextPageToLoad ?: return // No more pages to load
            val generation = refreshGeneration
            if (pageToLoad < 1) return // Already loaded all pages
            if (_isLoadingMoreComments.value) return // Already loading

            viewModelScope.launch {
                _isLoadingMoreComments.value = true
                try {
                    when (val result = rutrackerRepository.getTopicDetailsPage(topicId, pageToLoad)) {
                        is com.jabook.app.jabook.compose.domain.model.Result.Success -> {
                            // A refresh replaced the list and the page cursor meanwhile: this page is stale.
                            if (generation != refreshGeneration) return@launch
                            val details = (_uiState.value as? TopicUiState.Success)?.details ?: return@launch
                            // Preload avatars for new comments
                            avatarPreloader.preloadAvatars(context, result.data.comments)

                            // Add older comments to the end of the list, skipping any ids
                            // already present (silent refresh may have replaced the visible
                            // list — duplicate LazyColumn keys would crash recomposition).
                            // Comments on each page are oldest-to-newest naturally, so we reverse them
                            // to maintain newest-to-oldest order in the combined list
                            val seenIds = loadedComments.mapTo(mutableSetOf()) { it.id }
                            val reversedPageComments =
                                result.data.comments
                                    .reversed()
                                    .filterNot { it.id in seenIds }
                            loadedComments.addAll(reversedPageComments)

                            // Update pagination state
                            nextPageToLoad = if (pageToLoad > 1) pageToLoad - 1 else null

                            // Update UI state with all comments
                            _uiState.value =
                                TopicUiState.Success(
                                    details.copy(
                                        comments = loadedComments.toList(),
                                        currentPage = currentLoadedPage, // Keep original page (last page)
                                    ),
                                    hasMorePages = nextPageToLoad != null,
                                )
                        }
                        is com.jabook.app.jabook.compose.domain.model.Result.Error -> {
                            emitMessage(context.getString(result.error.userMessageRes()))
                        }
                        is com.jabook.app.jabook.compose.domain.model.Result.Loading -> {
                            // Ignore
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e({ "Failed to load more comments" }, e)
                    emitMessage(e.message)
                } finally {
                    _isLoadingMoreComments.value = false
                }
            }
        }

        public fun refreshTopicDetails(silent: Boolean = false) {
            viewModelScope.launch {
                if (!silent) {
                    _uiState.value = TopicUiState.Loading
                } else {
                    _isRefreshing.value = true
                }

                try {
                    when (val result = rutrackerRepository.getTopicDetails(topicId)) {
                        is com.jabook.app.jabook.compose.domain.model.Result.Success -> {
                            // Preload avatars for comments (offline support)
                            avatarPreloader.preloadAvatars(context, result.data.comments)

                            // Reset reverse-pagination tracking so loadMore stays consistent
                            // with the freshly replaced page-1 list.
                            // The newest comments are on the last page, as in the first load.
                            val totalPages = result.data.totalPages
                            val newest =
                                if (totalPages > 1) {
                                    (
                                        rutrackerRepository.getTopicDetailsPage(topicId, totalPages)
                                            as? com.jabook.app.jabook.compose.domain.model.Result.Success
                                    )?.data?.comments
                                } else {
                                    null
                                }
                            refreshGeneration++
                            loadedComments.clear()
                            loadedComments.addAll((newest ?: result.data.comments).reversed())
                            currentLoadedPage = if (newest != null) totalPages else 1
                            nextPageToLoad = (if (newest != null) totalPages - 1 else totalPages).takeIf { totalPages > 1 }

                            _uiState.value =
                                TopicUiState.Success(
                                    result.data.copy(
                                        comments = loadedComments.toList(),
                                    ),
                                    hasMorePages = nextPageToLoad != null,
                                )
                        }
                        is com.jabook.app.jabook.compose.domain.model.Result.Error -> {
                            if (!silent) {
                                _uiState.value = TopicUiState.Error(context.getString(result.error.userMessageRes()))
                            } else {
                                emitMessage(context.getString(result.error.userMessageRes()))
                            }
                        }
                        is com.jabook.app.jabook.compose.domain.model.Result.Loading -> {
                            // Ignore loading state during silent refresh
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e({ "Failed to refresh topic details" }, e)
                    val message = context.getString(R.string.failedToLoadTopic)
                    if (silent) emitMessage(message) else _uiState.value = TopicUiState.Error(message)
                } finally {
                    _isRefreshing.value = false
                }
            }
        }

        /**
         * Download torrent release (content) using magnet link or torrent URL.
         */
        public fun downloadTorrentRelease(
            magnetUrl: String?,
            torrentUrl: String?,
        ) {
            viewModelScope.launch {
                try {
                    // Prefer magnet URL over torrent URL
                    val downloadUrl = magnetUrl ?: torrentUrl
                    if (downloadUrl.isNullOrBlank()) {
                        logger.e { "No download URL available" }
                        emitMessage(context.getString(R.string.failedToStartDownload))
                        return@launch
                    }

                    if (!MagnetUriValidationPolicy.isValidMagnetUri(downloadUrl)) {
                        logger.e { "Invalid download URL format: $downloadUrl" }
                        emitMessage(context.getString(R.string.invalidDownloadUrl))
                        return@launch
                    }

                    // The folder chosen in Settings, else Downloads/JabookAudio
                    val chosenPath =
                        settingsRepository.userPreferences
                            .first()
                            .downloadPath
                    val downloadsDir =
                        android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_DOWNLOADS,
                        )
                    if (chosenPath.isEmpty() && (downloadsDir == null || !downloadsDir.exists())) {
                        logger.e { "Downloads directory not available" }
                        emitMessage(context.getString(R.string.downloadsDirectoryNotAvailable))
                        return@launch
                    }

                    // Create base directory for JabookAudio if it doesn't exist
                    val baseDir = if (chosenPath.isEmpty()) File(downloadsDir, "JabookAudio") else File(chosenPath)
                    if (!baseDir.exists()) {
                        val created = baseDir.mkdirs()
                        if (!created && !baseDir.exists()) {
                            logger.e { "Failed to create base directory: ${baseDir.absolutePath}" }
                            emitMessage(context.getString(R.string.failedToStartDownload))
                            return@launch
                        }
                    }

                    // Get book title from current state to create folder name
                    val bookTitle =
                        when (val state = _uiState.value) {
                            is TopicUiState.Success -> {
                                // Sanitize title for folder name (remove invalid characters)
                                state.details.title
                                    .replace(Regex("[<>:\"/\\|?*]"), "_")
                                    .replace(Regex("\\s+"), "_")
                                    .take(100) // Limit length
                            }
                            else -> topicId // Fallback to topicId if title not available
                        }

                    // Create folder for this specific book: JabookAudio/{topicId}_{sanitizedTitle}
                    val bookFolder = File(baseDir, "${topicId}_$bookTitle")
                    if (!bookFolder.exists()) {
                        val created = bookFolder.mkdirs()
                        if (!created && !bookFolder.exists()) {
                            logger.e { "Failed to create book directory: ${bookFolder.absolutePath}" }
                            emitMessage(context.getString(R.string.failedToStartDownload))
                            return@launch
                        }
                    }

                    val savePath = bookFolder.absolutePath
                    logger.d { "Saving torrent to: $savePath" }

                    val start: suspend () -> Unit = {
                        // libtorrent session init + add are native calls that can take
                        // tens of ms — keep them off the main thread.
                        val result =
                            withContext(Dispatchers.IO) {
                                // Ensure TorrentManager is initialized
                                try {
                                    torrentManager.initialize()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    logger.e(e) { "TorrentManager already initialized or error: ${e.message}" }
                                }

                                torrentManager.addTorrent(
                                    magnetUri = downloadUrl,
                                    savePath = savePath,
                                    topicId = topicId,
                                )
                            }

                        if (result.isSuccess) {
                            val hash = result.getOrNull()
                            logger.i { "Torrent download started: $hash" }
                            emitMessage(context.getString(R.string.downloadStarted))
                        } else if (result.exceptionOrNull() is TorrentAlreadyAddedException) {
                            emitMessage(context.getString(R.string.torrentAlreadyInDownloads))
                        } else {
                            val exception = result.exceptionOrNull()
                            val error = exception?.message ?: context.getString(R.string.unknownError)
                            logger.e(exception) { "Failed to start torrent download: $error" }
                            emitMessage(context.getString(R.string.failedToStartDownloadWithError, error))
                        }
                    }
                    // A rutor magnet is public: no RuTracker account is needed to fetch it.
                    if (com.jabook.app.jabook.compose.domain.model.RutorTopic
                            .isRutor(topicId)
                    ) {
                        start()
                    } else {
                        // RuTracker releases: make sure the user is signed in before downloading.
                        withAuthorisedCheckUseCase(operationId = "download_torrent_$topicId") { start() }
                    }
                } catch (e: RuTrackerError.Unauthorized) {
                    logger.w { "Download requires authentication" }
                    openSiteCheck(loginUrl()) { downloadTorrentRelease(magnetUrl, torrentUrl) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalStateException) {
                    logger.e(e) { "Illegal state during torrent download" }
                    emitMessage(
                        context.getString(R.string.failedToStartDownloadWithError, e.message ?: "Illegal state"),
                    )
                } catch (e: Exception) {
                    logger.e(e) { "Unexpected error starting torrent download" }
                    emitMessage(
                        context.getString(
                            R.string.failedToStartDownloadWithError,
                            e.message ?: context.getString(R.string.unknownError),
                        ),
                    )
                }
            }
        }

        /**
         * Download torrent file (.torrent) to device storage.
         */
        public fun downloadTorrentFile() {
            viewModelScope.launch {
                try {
                    // Use WithAuthorisedCheckUseCase to ensure authentication before downloading
                    withAuthorisedCheckUseCase(operationId = "download_torrent_file_$topicId") {
                        val response = rutrackerApi.downloadTorrent(topicId)
                        if (response.isSuccessful) {
                            val body: ResponseBody? = response.body()
                            if (body != null) {
                                withContext(Dispatchers.IO) {
                                    // Save to Downloads directory
                                    val downloadsDir =
                                        android.os.Environment.getExternalStoragePublicDirectory(
                                            android.os.Environment.DIRECTORY_DOWNLOADS,
                                        )
                                    val torrentFile = File(downloadsDir, "$topicId.torrent")

                                    body.byteStream().use { input ->
                                        FileOutputStream(torrentFile).use { output ->
                                            input.copyTo(output)
                                        }
                                    }

                                    logger.i { "Torrent file saved: ${torrentFile.absolutePath}" }
                                    emitMessage(context.getString(R.string.torrentFileSaved))
                                }
                            } else {
                                logger.e { "Response body is null" }
                                emitMessage(context.getString(R.string.failedToDownloadTorrentFile))
                            }
                        } else if (response.headers().isSiteCheck()) {
                            openSiteCheck { downloadTorrentFile() }
                        } else {
                            logger.e { "Failed to download torrent file: ${response.code()}" }
                            emitMessage(
                                context.getString(R.string.failedToDownloadTorrentFileWithCode, response.code()),
                            )
                        }
                    }
                } catch (e: RuTrackerError.Unauthorized) {
                    logger.w { "Download torrent file requires authentication" }
                    openSiteCheck(loginUrl()) { downloadTorrentFile() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Error downloading torrent file" }
                    emitMessage(context.getString(R.string.failedToDownloadTorrentFile))
                }
            }
        }

        /**
         * Copy magnet link to clipboard.
         */
        public fun copyMagnetLink() {
            val currentState = _uiState.value
            val magnetUrl =
                if (currentState is TopicUiState.Success) {
                    currentState.details.magnetUrl
                } else {
                    null
                }

            if (magnetUrl.isNullOrBlank()) {
                logger.e { "No magnet URL available" }
                emitMessage(context.getString(R.string.noMagnetLinkAvailable))
                return
            }

            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText(context.getString(R.string.magnetLinkLabel), magnetUrl)
            clipboard.setPrimaryClip(clip)
            logger.i { "Magnet link copied to clipboard" }
            emitMessage(context.getString(R.string.magnetLinkCopiedMessage))
        }

        /**
         * Download via magnet link (if available).
         */
        public fun downloadViaMagnet() {
            val currentState = _uiState.value
            val magnetUrl =
                if (currentState is TopicUiState.Success) {
                    currentState.details.magnetUrl
                } else {
                    null
                }

            if (magnetUrl.isNullOrBlank()) {
                logger.e { "No magnet URL available" }
                emitMessage(context.getString(R.string.noMagnetLinkAvailable))
                return
            }

            downloadTorrentRelease(magnetUrl, null)
        }

        public fun retry() {
            loadTopicDetails()
        }

        private fun loginUrl(): String = "${mirrorManager.getBaseUrl()}/forum/login.php"

        /**
         * Get URL for opening topic in browser using current mirror.
         */
        public fun getTopicUrl(): String {
            if (com.jabook.app.jabook.compose.domain.model.RutorTopic
                    .isRutor(topicId)
            ) {
                return com.jabook.app.jabook.compose.domain.model.RutorTopic
                    .pageUrl(topicId)
            }
            val baseUrl = mirrorManager.getBaseUrl()
            return "$baseUrl/forum/viewtopic.php?t=$topicId"
        }
    }
