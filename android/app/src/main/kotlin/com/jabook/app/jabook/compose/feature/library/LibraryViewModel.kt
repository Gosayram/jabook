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

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.jabook.app.jabook.audio.domain.usecase.ListeningStatsUseCase
import com.jabook.app.jabook.compose.core.SideEffect
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.core.util.runCatchingCancelable
import com.jabook.app.jabook.compose.data.model.BookSortOrder
import com.jabook.app.jabook.compose.data.model.LibraryViewMode
import com.jabook.app.jabook.compose.data.repository.FavoritesRepository
import com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository
import com.jabook.app.jabook.compose.data.worker.LibraryScanWorker
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.Chapter
import com.jabook.app.jabook.compose.domain.model.toFavoriteItem
import com.jabook.app.jabook.compose.domain.usecase.library.DeleteBookFilesUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.DeleteBookUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.GetFavoriteBooksUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.GetInProgressBooksUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.GetLibraryUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.GetRecentlyPlayedBooksUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.SearchBooksUseCase
import com.jabook.app.jabook.compose.domain.usecase.library.ToggleFavoriteUseCase
import com.jabook.app.jabook.compose.domain.usecase.player.GetChaptersUseCase
import com.jabook.app.jabook.compose.feature.player.controller.AudioPlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * ViewModel for the Library screen.
 *
 * Uses domain layer use cases to manage library state following
 * Clean Architecture principles.
 *
 * Manages:
 * - Book list via GetLibraryUseCase
 * - Search and sorting (in-memory)
 * - Book deletion via DeleteBookUseCase
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
public class LibraryViewModel
    @Inject
    constructor(
        private val getLibraryUseCase: GetLibraryUseCase,
        private val searchBooksUseCase: SearchBooksUseCase,
        private val getFavoriteBooksUseCase: GetFavoriteBooksUseCase,
        private val getRecentlyPlayedBooksUseCase: GetRecentlyPlayedBooksUseCase,
        private val getInProgressBooksUseCase: GetInProgressBooksUseCase,
        private val toggleFavoriteUseCase: ToggleFavoriteUseCase,
        private val getChaptersUseCase: GetChaptersUseCase,
        private val deleteBookUseCase: DeleteBookUseCase,
        private val deleteBookFilesUseCase: DeleteBookFilesUseCase,
        private val audioPlayerController: AudioPlayerController,
        private val favoritesRepository: FavoritesRepository,
        private val workManager: WorkManager,
        private val userPreferencesRepository: UserPreferencesRepository,
        private val booksDao: com.jabook.app.jabook.compose.data.local.dao.BooksDao,
        private val playbackPositionDao: com.jabook.app.jabook.audio.data.local.dao.PlaybackPositionDao,
        private val application: android.app.Application,
        private val listeningStatsUseCase: ListeningStatsUseCase,
        private val dispatchers: com.jabook.app.jabook.compose.core.di.AppDispatchers,
    ) : ViewModel() {
        // Search query state
        private val _searchQuery = MutableStateFlow("")
        public val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

        // Sort order state
        private val _sortOrder = MutableStateFlow(BookSortOrder.BY_ACTIVITY)
        public val sortOrder: StateFlow<BookSortOrder> = _sortOrder.asStateFlow()

        // View mode state
        private val _viewMode = MutableStateFlow(LibraryViewMode.LIST_COMPACT)
        public val viewMode: StateFlow<LibraryViewMode> = _viewMode.asStateFlow()

        // Selected book for properties dialog
        private val _selectedBookForProperties = MutableStateFlow<Book?>(null)
        public val selectedBookForProperties: StateFlow<Book?> = _selectedBookForProperties.asStateFlow()

        // Spotlight coachmarks completed state
        private val _spotlightCompleted = MutableStateFlow(false)
        public val spotlightCompleted: StateFlow<Boolean> = _spotlightCompleted.asStateFlow()

        init {
            // Load saved settings from preferences
            viewModelScope.launch {
                userPreferencesRepository.userData.collect { userData ->
                    _viewMode.value = userData.viewMode
                    _sortOrder.value = userData.sortOrder
                    _spotlightCompleted.value = userData.spotlightCompleted
                }
            }
        }

        private fun hasStorageAccess(): Boolean {
            if (android.os.Environment.isExternalStorageManager()) return true
            val permission =
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    android.Manifest.permission.READ_MEDIA_AUDIO
                } else {
                    android.Manifest.permission.READ_EXTERNAL_STORAGE
                }
            return androidx.core.content.ContextCompat
                .checkSelfPermission(application, permission) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }

        /**
         * Mark spotlight coachmarks as completed and persist.
         */
        public fun completeSpotlight() {
            viewModelScope.launch {
                userPreferencesRepository.setSpotlightCompleted(true)
                _spotlightCompleted.value = true
            }
        }

        /**
         * UI state combining books data with loading/error states.
         */
        public val uiState: StateFlow<LibraryUiState> =
            _sortOrder
                .flatMapLatest { order ->
                    combine(
                        getLibraryUseCase(order),
                        _searchQuery,
                    ) { books, query ->
                        try {
                            val filteredBooks =
                                if (query.isBlank()) {
                                    books
                                } else {
                                    books.filter { book ->
                                        book.title.contains(query, ignoreCase = true) ||
                                            book.author.contains(query, ignoreCase = true)
                                    }
                                }

                            if (filteredBooks.isEmpty()) {
                                LibraryUiState.Empty
                            } else {
                                LibraryUiState.Success(filteredBooks.toImmutableList())
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LibraryUiState.Error(application.getString(com.jabook.app.jabook.R.string.unknown_error))
                        }
                    }
                }.catch { e ->
                    if (e is CancellationException) throw e
                    emit(LibraryUiState.Error(application.getString(com.jabook.app.jabook.R.string.unknown_error)))
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = LibraryUiState.Loading,
                )

        public val weeklyRecapState: StateFlow<WeeklyRecapState?> =
            // Open upper bound: a fixed "now" left out every session started after the screen was opened.
            // instead of freezing at ViewModel construction.
            uiState
                .flatMapLatest { state ->
                    val fromEpochMs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
                    val toEpochMs = Long.MAX_VALUE
                    listeningStatsUseCase
                        .observeSummary(
                            fromEpochMs = fromEpochMs,
                            toEpochMs = toEpochMs,
                        ).combine(
                            listeningStatsUseCase.observePeakListeningHour(
                                fromEpochMs = fromEpochMs,
                                toEpochMs = toEpochMs,
                            ),
                        ) { summary, peakHour ->
                            val books = (state as? LibraryUiState.Success)?.books ?: return@combine null
                            val weeklyCompletedBooks =
                                books.count { it.isCompleted && (it.lastPlayedDate ?: 0L) >= fromEpochMs }
                            WeeklyRecapState(
                                minutesListened = recapMinutes(summary.totalContentTimeMs),
                                booksCompleted = weeklyCompletedBooks,
                                productivePeriod = resolveProductivePeriodFromHour(peakHour),
                                streakDays = summary.activeDays.coerceAtLeast(0),
                            )
                        }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = null,
                )

        public val yearRecapState: StateFlow<YearRecapState?> =
            uiState
                .flatMapLatest { state ->
                    listeningStatsUseCase
                        .observeSummary(
                            fromEpochMs = resolveYearStartEpochMs(),
                            toEpochMs = Long.MAX_VALUE,
                        ).map { summary ->
                            val books = (state as? LibraryUiState.Success)?.books ?: return@map null
                            val yearStartEpochMs = resolveYearStartEpochMs()
                            val completedBooks =
                                books.count { it.isCompleted && (it.lastPlayedDate ?: 0L) >= yearStartEpochMs }
                            val topAuthor =
                                books
                                    .groupingBy {
                                        it.author.ifBlank {
                                            application.getString(
                                                com.jabook.app.jabook.R.string.unknownAuthor,
                                            )
                                        }
                                    }.eachCount()
                                    .maxByOrNull { it.value }
                                    ?.key
                                    ?: application.getString(com.jabook.app.jabook.R.string.unknownAuthor)

                            YearRecapState(
                                year =
                                    java.time.LocalDate
                                        .now()
                                        .year,
                                totalMinutesListened = recapMinutes(summary.totalContentTimeMs),
                                booksCompleted = completedBooks.coerceAtLeast(0),
                                activeDays = summary.activeDays.coerceAtLeast(0),
                                sessions = summary.totalSessions.coerceAtLeast(0),
                                topAuthor = topAuthor,
                            )
                        }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = null,
                )

        /**
         * Update search query.
         */
        public fun onSearchQueryChanged(query: String) {
            _searchQuery.value = query
        }

        /**
         * Update sort order.
         */
        public fun onSortOrderChanged(order: BookSortOrder) {
            _sortOrder.value = order
            viewModelScope.launch {
                userPreferencesRepository.setSortOrder(order)
            }
        }

        /**
         * Update view mode.
         */
        public fun onViewModeChanged(mode: LibraryViewMode) {
            viewModelScope.launch {
                _viewMode.value = mode
                userPreferencesRepository.setViewMode(mode)
            }
        }

        /**
         * Get favorite books reactively.
         */
        public val favoriteBooks: StateFlow<List<Book>> =
            getFavoriteBooksUseCase()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        /**
         * Get recently played books.
         */
        public val recentlyPlayed: StateFlow<List<Book>> =
            getRecentlyPlayedBooksUseCase(limit = 10)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        /**
         * Get in-progress books.
         */
        public val inProgress: StateFlow<List<Book>> =
            getInProgressBooksUseCase()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        /**
         * Toggle favorite status of a book.
         * Synchronizes with favorites repository for unified favorites system.
         */
        public fun toggleFavorite(
            bookId: String,
            isFavorite: Boolean,
        ) {
            viewModelScope.launch {
                // CRITICAL: Get book data BEFORE updating, as we need current book info
                // Use current sort order to get book from the same Flow that UI uses
                val currentBooks = getLibraryUseCase(_sortOrder.value).first()
                val book = currentBooks.find { it.id == bookId }

                // Update local book favorite status in database
                // This will trigger Flow update automatically
                toggleFavoriteUseCase(bookId, isFavorite)

                // Synchronize with favorites repository for unified favorites system
                if (isFavorite) {
                    // Add to favorites storage if book exists
                    if (book != null) {
                        book.toFavoriteItem()?.let { favoriteItem ->
                            favoritesRepository.addToFavorites(favoriteItem)
                        }
                    } else {
                        // If book not found in current list, try to get it from database directly
                        // This can happen if book is filtered out by search
                        val allBooks = getLibraryUseCase(BookSortOrder.BY_ACTIVITY).first()
                        val foundBook = allBooks.find { it.id == bookId }
                        if (foundBook != null) {
                            foundBook.toFavoriteItem()?.let { favoriteItem ->
                                favoritesRepository.addToFavorites(favoriteItem)
                            }
                        }
                    }
                } else {
                    // Remove from favorites storage
                    favoritesRepository.removeFromFavorites(bookId)
                }
            }
        }

        /**
         * Delete a book, with [deleteFiles] also its audio files. When some file cannot be deleted
         * the book stays in the library, so the user still sees it and can try again.
         */
        public fun deleteBook(
            bookId: String,
            deleteFiles: Boolean = false,
        ) {
            viewModelScope.launch {
                if (audioPlayerController.currentBookId.value == bookId) audioPlayerController.pause()
                if (deleteFiles && !deleteBookFilesUseCase(bookId)) {
                    _sideEffects.send(
                        SideEffect.ShowSnackbar(application.getString(com.jabook.app.jabook.R.string.deleteBookFilesFailed)),
                    )
                    return@launch
                }
                deleteBookUseCase(bookId)
                // Clean up rows/files not covered by the books-table FK cascade
                favoritesRepository.removeFromFavorites(bookId)
                runCatching { playbackPositionDao.deletePosition(bookId) }.onFailure { it.rethrowCancellation() }
                // ponytail: covers are named "$bookId.$ext" with unknown ext — glob by prefix
                // A scan of every cover file: off the main thread.
                withContext(dispatchers.io) {
                    File(application.filesDir, "covers")
                        .listFiles { file -> file.nameWithoutExtension == bookId }
                        ?.forEach { it.delete() }
                }
                com.jabook.app.jabook.compose.core.util.CoverUtils
                    .invalidateCover(bookId)
            }
        }

        /**
         * Marks a book finished (position at the end of its last chapter) or resets it to the start.
         * Both the library row and the player's saved position are written, so reopening the
         * player does not bring the old position back.
         * shortcut: a book playing right now keeps its live position and saves it over this.
         */
        public fun setBookFinished(
            bookId: String,
            finished: Boolean,
        ) {
            viewModelScope.launch {
                try {
                    val (chapterIndex, positionMs) =
                        if (finished) {
                            finishedPosition(getChaptersUseCase(bookId).first()) ?: return@launch
                        } else {
                            0 to 0L
                        }
                    booksDao.updatePlaybackProgress(
                        bookId = bookId,
                        position = positionMs,
                        progress = if (finished) 1f else 0f,
                        chapterIndex = chapterIndex,
                        timestamp = System.currentTimeMillis(),
                    )
                    booksDao.setAllChaptersCompleted(bookId, finished)
                    playbackPositionDao.upsertPosition(
                        com.jabook.app.jabook.audio.data.local.database.entity
                            .PlaybackPositionEntity(bookId = bookId, trackIndex = chapterIndex, position = positionMs),
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    com.jabook.app.jabook.util.LogUtils
                        .e("LibraryViewModel", "Failed to set book finished=$finished", e)
                }
            }
        }

        /**
         * Observe chapters for a specific book.
         */
        public fun observeBookChapters(bookId: String): kotlinx.coroutines.flow.Flow<List<Chapter>> = getChaptersUseCase(bookId)

        /**
         * Show book properties dialog.
         */
        public fun showBookProperties(bookId: String) {
            viewModelScope.launch {
                // Find book from current UI state
                val book =
                    (uiState.value as? LibraryUiState.Success)?.books?.find {
                        it.id == bookId
                    }
                _selectedBookForProperties.value = book
            }
        }

        /**
         * Hide book properties dialog.
         */
        public fun hideBookProperties() {
            _selectedBookForProperties.value = null
        }

        /**
         * Imports a custom cover image selected via Photo Picker and binds it to the book.
         */
        public suspend fun importBookCoverFromPicker(
            bookId: String,
            coverUri: Uri,
        ): Result<Unit> =
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatchingCancelable {
                    val resolver = application.contentResolver
                    val extension = resolveCoverExtension(resolver.getType(coverUri))
                    val coversDir = File(application.filesDir, "covers").apply { mkdirs() }
                    val targetFile = File(coversDir, "$bookId.$extension")

                    resolver.openInputStream(coverUri).use { input ->
                        requireNotNull(input) { "Unable to read selected image" }
                        targetFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    // Keep both fields aligned atomically to avoid inconsistent cover state.
                    booksDao.updateCoverPathAndUrl(bookId, targetFile.absolutePath)
                    com.jabook.app.jabook.compose.core.util.CoverUtils
                        .invalidateCover(bookId)
                }
            }

        private fun resolveCoverExtension(mimeType: String?): String {
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            return extension?.lowercase()?.takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        }

        // Library scan state
        private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
        public val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

        // One-shot UI events (scan result snackbars). Channel so each is consumed
        // exactly once and buffered while the screen is detached — no loss across
        // recomposition, unlike SharedFlow(replay = 0).
        private val _sideEffects = Channel<SideEffect>(Channel.BUFFERED)
        public val sideEffects: Flow<SideEffect> = _sideEffects.receiveAsFlow()

        // Track current scan work for cancellation
        private var currentScanWorkId: java.util.UUID? = null
        private var scanObservationJob: Job? = null

        /**
         * Start library scan for local audiobooks.
         */
        public fun startLibraryScan() {
            scanObservationJob?.cancel()
            scanObservationJob =
                viewModelScope.launch {
                    // No configured folders is fine: the scanner then reads the default locations
                    // (Audiobooks/Books/JabookAudio), where torrent downloads land.
                    val scanWorkId = LibraryScanWorker.enqueue(workManager)
                    // Track work ID for cancellation
                    currentScanWorkId = scanWorkId

                    // Observe work progress
                    workManager.getWorkInfoByIdFlow(scanWorkId).collect { workInfo ->
                        _scanState.value =
                            when (workInfo?.state) {
                                WorkInfo.State.RUNNING -> {
                                    val status =
                                        workInfo.progress.getString("status")
                                            ?: application.getString(com.jabook.app.jabook.R.string.scanningLibrary)
                                    ScanState.Scanning(status)
                                }
                                WorkInfo.State.SUCCEEDED -> {
                                    val count = workInfo.outputData.getInt("booksFound", 0)
                                    if (count > 0) {
                                        // New books must be visible immediately — a stale
                                        // search query buries them under the old filter.
                                        _searchQuery.value = ""
                                    }
                                    emitSideEffect(
                                        SideEffect.ShowSnackbar(
                                            if (count == 0) {
                                                application.getString(com.jabook.app.jabook.R.string.scanCompleteNoBooks)
                                            } else {
                                                application.getString(
                                                    com.jabook.app.jabook.R.string.foundBooksMessage,
                                                    count,
                                                )
                                            },
                                        ),
                                    )
                                    ScanState.Completed(count)
                                }
                                WorkInfo.State.FAILED -> {
                                    val error =
                                        workInfo.outputData.getString("error")
                                            ?: application.getString(com.jabook.app.jabook.R.string.libraryUnknownError)
                                    emitSideEffect(
                                        SideEffect.ShowSnackbar(
                                            application.getString(com.jabook.app.jabook.R.string.scanFailedMessage, error),
                                        ),
                                    )
                                    ScanState.Failed(error)
                                }
                                else -> ScanState.Idle
                            }
                    }
                }
        }

        /** The screen has handled the finished scan. */
        public fun consumeScanCompleted() {
            if (_scanState.value is ScanState.Completed) _scanState.value = ScanState.Idle
        }

        /**
         * Cancel the currently running library scan.
         */
        public fun cancelLibraryScan() {
            scanObservationJob?.cancel()
            scanObservationJob = null
            workManager.cancelUniqueWork(LibraryScanWorker.WORK_NAME)
            currentScanWorkId = null
            _scanState.value = ScanState.Idle
        }

        // ponytail: trySend on BUFFERED(64); UNLIMITED if a burst is ever observed.
        private fun emitSideEffect(effect: SideEffect) {
            _sideEffects.trySend(effect)
        }

        private var autoScanStarted = false

        /**
         * First run / reinstall: books already sitting in the default folders must show up
         * without the user discovering pull-to-refresh. Runs once, as soon as storage access
         * exists; called on screen resume because access is usually granted after this
         * ViewModel is created (the library sits under onboarding / the permission screen).
         */
        public fun autoScanIfLibraryEmpty() {
            if (autoScanStarted || !hasStorageAccess()) return
            autoScanStarted = true
            viewModelScope.launch {
                if (getLibraryUseCase(BookSortOrder.BY_ACTIVITY).first().isEmpty()) startLibraryScan()
            }
        }
    }

/**
 * UI state for the Library screen.
 */
public sealed interface LibraryUiState {
    /**
     * Loading state - initial load or refreshing.
     */
    public data object Loading : LibraryUiState

    /**
     * Success state with books.
     */
    @Immutable
    public data class Success(
        val books: ImmutableList<Book>,
    ) : LibraryUiState

    /**
     * Empty state - no books found.
     */
    public data object Empty : LibraryUiState

    /**
     * Error state.
     */
    @Immutable
    public data class Error(
        val message: String,
    ) : LibraryUiState
}

@Immutable
public data class WeeklyRecapState(
    val minutesListened: Int,
    val booksCompleted: Int,
    val productivePeriod: ProductivePeriod,
    val streakDays: Int,
)

/** Partial minutes count as one, so a short session never shows "0 minutes" next to an active day. */
internal fun recapMinutes(contentTimeMs: Long): Int = ((contentTimeMs.coerceAtLeast(0L) + 59_999L) / 60_000L).toInt()

@Immutable
public data class YearRecapState(
    val year: Int,
    val totalMinutesListened: Int,
    val booksCompleted: Int,
    val activeDays: Int,
    val sessions: Int,
    val topAuthor: String,
)

public enum class ProductivePeriod {
    MORNING,
    DAY,
    EVENING,
    NIGHT,
    UNKNOWN,
}

private fun resolveProductivePeriodFromHour(peakHour: Int): ProductivePeriod {
    if (peakHour < 0) return ProductivePeriod.UNKNOWN
    return when (peakHour) {
        in 5..11 -> ProductivePeriod.MORNING
        in 12..16 -> ProductivePeriod.DAY
        in 17..22 -> ProductivePeriod.EVENING
        else -> ProductivePeriod.NIGHT
    }
}

private fun resolveYearStartEpochMs(): Long =
    java.time.LocalDate
        .now()
        .withDayOfYear(1)
        .atStartOfDay(java.time.ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

/**
 * State of library scanning operation.
 */
public sealed interface ScanState {
    public data object Idle : ScanState

    @Immutable
    public data class Scanning(
        val message: String,
    ) : ScanState

    @Immutable
    public data class Completed(
        val booksFound: Int,
        val noFoldersConfigured: Boolean = false,
    ) : ScanState

    @Immutable
    public data class Failed(
        val error: String,
    ) : ScanState
}

/**
 * Creates a BookActionsProvider from the current ViewModel state.
 *
 * This extension function consolidates all book actions into a single provider
 * that can be passed to UI components, ensuring consistent behavior across
 * all display modes.
 *
 * @param onBookClick Optional override for book click action
 * @return BookActionsProvider configured with current ViewModel state
 */
public fun LibraryViewModel.createBookActionsProvider(
    onBookClick: (String) -> Unit,
    onBookLongPress: ((String) -> Unit)? = null,
): com.jabook.app.jabook.compose.domain.model.BookActionsProvider {
    val favoriteIds = favoriteBooks.value.map { it.id }.toSet()

    return com.jabook.app.jabook.compose.domain.model.BookActionsProvider(
        onBookClick = onBookClick,
        onBookLongPress = onBookLongPress ?: { bookId -> showBookProperties(bookId) },
        onToggleFavorite = ::toggleFavorite,
        favoriteIds = favoriteIds,
        showProgress = true,
        showFavoriteButton = true,
        showDownloadStatus = true,
        onDeleteBook = ::deleteBook,
    )
}

/** Where a finished book stands: the end of its last chapter, or null for a book without chapters. */
internal fun finishedPosition(chapters: List<Chapter>): Pair<Int, Long>? =
    chapters.maxByOrNull { it.chapterIndex }?.let { it.chapterIndex to it.duration.inWholeMilliseconds }
