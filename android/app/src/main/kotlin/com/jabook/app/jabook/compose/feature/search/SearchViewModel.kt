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

package com.jabook.app.jabook.compose.feature.search

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.repository.FavoritesRepository
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.FavoriteItem
import com.jabook.app.jabook.compose.domain.model.Result
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchHistoryItem
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import com.jabook.app.jabook.compose.domain.usecase.library.SearchBooksUseCase
import com.jabook.app.jabook.compose.domain.usecase.search.SearchRutrackerUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * UI state for search.
 */
public sealed interface SearchUiState {
    public data object Idle : SearchUiState

    public data object Loading : SearchUiState

    @Immutable
    public data class Success(
        public val localResults: ImmutableList<Book>,
        public val onlineResults: ImmutableList<RutrackerSearchResult>,
    ) : SearchUiState

    @Immutable
    public data class Error(
        public val message: String,
    ) : SearchUiState
}

/**
 * ViewModel for the Search screen.
 *
 * Manages search query state and results from both local database
 * and online Rutracker search.
 * Implements debouncing to avoid excessive searches while typing.
 */
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
public class SearchViewModel
    @Inject
    constructor(
        private val searchBooksUseCase: SearchBooksUseCase,
        private val searchRutrackerUseCase: SearchRutrackerUseCase,
        private val searchHistoryRepository: com.jabook.app.jabook.compose.data.repository.SearchHistoryRepository,
        private val favoritesRepository: FavoritesRepository,
        private val coverLoader: com.jabook.app.jabook.compose.feature.search.rutracker.CoverLoader,
        private val rutrackerRepository: com.jabook.app.jabook.compose.data.repository.RutrackerRepository,
        loggerFactory: LoggerFactory,
    ) : ViewModel() {
        private val logger = loggerFactory.get("SearchViewModel")

        // Search query state
        private val _searchQuery = MutableStateFlow("")
        public val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

        // Filters and Sort state
        private val _filters = MutableStateFlow(SearchFilters())
        public val filters: StateFlow<SearchFilters> = _filters.asStateFlow()

        private val _sortOrder = MutableStateFlow(SearchSortOrder.RELEVANCE)
        public val sortOrder: StateFlow<SearchSortOrder> = _sortOrder.asStateFlow()

        // Raw results to support client-side filtering
        private val rawOnlineResults: MutableStateFlow<List<RutrackerSearchResult>> = MutableStateFlow(emptyList())
        private var onlineSearchJob: Job? = null
        private var popularJob: Job? = null

        // UI state - derived from raw results and filters
        private val _uiState: MutableStateFlow<SearchUiState> = MutableStateFlow(SearchUiState.Idle)
        public val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

        private val _popularTopics = MutableStateFlow<List<RutrackerSearchResult>>(emptyList())

        /** Top indexed releases in the chosen [sortOrder] that pass the [filters], shown under the genre chips while the query is empty. */
        public val popularTopics: StateFlow<List<RutrackerSearchResult>> = _popularTopics.asStateFlow()

        init {
            loadPopularTopics()
            // Index rows often have no cover: patch each result as soon as its topic poster is fetched.
            viewModelScope.launch {
                coverLoader.coverLoadedEvents.collect { event ->
                    _popularTopics.value =
                        _popularTopics.value.map { if (it.topicId == event.topicId) it.copy(coverUrl = event.coverUrl) else it }
                    val current = rawOnlineResults.value
                    if (current.none { it.topicId == event.topicId }) return@collect
                    rawOnlineResults.value =
                        current.map { if (it.topicId == event.topicId) it.copy(coverUrl = event.coverUrl) else it }
                    recalculateUiState()
                }
            }
        }

        /**
         * Local search results with debouncing (300ms).
         */
        public val localResults: StateFlow<List<Book>> =
            _searchQuery
                .debounce(300)
                .flatMapLatest { query ->
                    if (query.isBlank()) {
                        kotlinx.coroutines.flow.flowOf(emptyList())
                    } else {
                        searchBooksUseCase(query)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        /**
         * Recent search history.
         */
        public val searchHistory: StateFlow<List<SearchHistoryItem>> =
            searchHistoryRepository
                .getRecentSearches(limit = 10)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptyList(),
                )

        /**
         * Favorite IDs for checking status.
         */
        public val favoriteIds: StateFlow<Set<String>> =
            favoritesRepository.favoriteIds
                .map { it.toSet() }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptySet(),
                )

        /** Reloads the shelf; called again once an index sync has filled an empty index. */
        private val _indexCategories =
            MutableStateFlow<List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount>>(emptyList())

        /** Categories of the offline index, most wanted genres first ([IndexCategoryOrder]): the Search tab's entry into browsing. */
        public val indexCategories: StateFlow<List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount>> =
            _indexCategories.asStateFlow()

        /** Reads the index's categories (once it has topics); cheap enough to repeat after an index update. */
        public fun loadIndexCategories() {
            viewModelScope.launch {
                _indexCategories.value =
                    IndexCategoryOrder.sort(
                        runCatching {
                            rutrackerRepository.getIndexCategories()
                        }.onFailure { it.rethrowCancellation() }.getOrNull().orEmpty(),
                    )
            }
        }

        public fun loadPopularTopics() {
            popularJob?.cancel()
            popularJob =
                viewModelScope.launch {
                    val topics =
                        (rutrackerRepository.getPopularTopics(POPULAR_LIMIT, _sortOrder.value, _filters.value) as? Result.Success)
                            ?.data ?: return@launch
                    _popularTopics.value = topics
                    topics.filter { it.coverUrl.isNullOrBlank() }.forEach { coverLoader.loadCover(it.topicId) }
                }
        }

        /**
         * Update search query.
         */
        public fun onSearchQueryChanged(query: String) {
            if (query != _searchQuery.value) {
                onlineSearchJob?.cancel()
                rawOnlineResults.value = emptyList()
                // Reset stale Success/Error from previous query so local results are reachable
                if (_uiState.value !is SearchUiState.Idle) _uiState.value = SearchUiState.Idle
            }
            _searchQuery.value = query
        }

        /**
         * Update filters.
         */
        public fun updateFilters(newFilters: SearchFilters) {
            _filters.value = newFilters
            recalculateUiState()
            loadPopularTopics()
        }

        /**
         * Update sort order.
         */
        public fun updateSortOrder(order: SearchSortOrder) {
            _sortOrder.value = order
            recalculateUiState()
            loadPopularTopics()
        }

        /**
         * Clear search query.
         */
        public fun clearSearch() {
            onlineSearchJob?.cancel()
            onlineSearchJob = null
            _searchQuery.value = ""
            rawOnlineResults.value = emptyList()
            _uiState.value = SearchUiState.Idle
        }

        /**
         * Perform online search on Rutracker.
         */
        public fun searchOnline() {
            val query = _searchQuery.value
            if (query.isBlank()) return

            logger.d { "Starting online search for query: '$query'" }
            onlineSearchJob?.cancel()
            onlineSearchJob =
                viewModelScope.launch {
                    _uiState.value = SearchUiState.Loading

                    searchRutrackerUseCase(query).collect { result ->
                        if (_searchQuery.value != query) return@collect
                        when (result) {
                            is Result.Success -> {
                                logger.i { "Search successful: received ${result.data.size} results for query '$query'" }
                                // Log details about results
                                if (result.data.isNotEmpty()) {
                                    val sample = result.data.take(3)
                                    sample.forEachIndexed { index, item ->
                                        logger.d {
                                            "  Result[$index]: topicId='${item.topicId}', " +
                                                "title='${item.title.take(50)}', " +
                                                "author='${item.author.take(30)}', " +
                                                "coverUrl=${if (item.coverUrl.isNullOrBlank()) "null" else "present"}, " +
                                                "valid=${item.isValid()}"
                                        }
                                    }
                                } else {
                                    logger.w { "Search returned empty results for query '$query'" }
                                }
                                rawOnlineResults.value = result.data
                                recalculateUiState()
                                result.data
                                    .filter { it.coverUrl.isNullOrBlank() }
                                    .take(EAGER_COVER_LOADS)
                                    .forEach { coverLoader.loadCover(it.topicId) }
                                // ponytail: auto-save on successful search; trim handled in repo
                                saveSearchToHistory(query, result.data.size)
                            }
                            is Result.Error -> {
                                // Get error message from typed error
                                val errorMessage = result.error.message
                                val errorCause = result.error.cause
                                logger.e(
                                    errorCause,
                                    { "Search failed for query '$query': $errorMessage" },
                                )
                                rawOnlineResults.value = emptyList()
                                _uiState.value = SearchUiState.Error(errorMessage)
                            }
                            is Result.Loading -> {
                                // Already in loading state
                                logger.d { "Search in progress for query '$query'" }
                            }
                        }
                    }
                }
        }

        private fun recalculateUiState() {
            val currentRaw = rawOnlineResults.value
            if (currentRaw.isEmpty() && _uiState.value !is SearchUiState.Success) {
                logger.d { "Skipping UI state recalculation: no raw results" }
                return
            }

            logger.d {
                "Recalculating UI state: ${currentRaw.size} raw results, " +
                    "filters=${_filters.value}, sortOrder=${_sortOrder.value}"
            }
            val filtered = applyFiltersAndSort(currentRaw)
            logger.d {
                "UI state updated: ${filtered.size} filtered results (from ${currentRaw.size} raw)"
            }

            _uiState.value =
                SearchUiState.Success(
                    // Local results filtering is separate/implicit via query for now.
                    localResults = localResults.value.toImmutableList(),
                    onlineResults = filtered.toImmutableList(),
                )
        }

        private fun applyFiltersAndSort(results: List<RutrackerSearchResult>): List<RutrackerSearchResult> {
            var processing = results

            // Apply filters
            val f = _filters.value
            if (f.minSeeders != null) {
                processing = processing.filter { it.seeders >= f.minSeeders }
            }
            if (f.minSize != null || f.maxSize != null) {
                processing =
                    processing.filter { result ->
                        val sizeBytes = parseSize(result.size)
                        val minOk = f.minSize?.let { sizeBytes >= it } ?: true
                        val maxOk = f.maxSize?.let { sizeBytes <= it } ?: true
                        minOk && maxOk
                    }
            }
            if (f.qualityFilter != com.jabook.app.jabook.compose.domain.model.QualityFilter.ALL) {
                processing =
                    processing.filter { result ->
                        val bitrate = extractBitrate(result.title)
                        when (f.qualityFilter) {
                            com.jabook.app.jabook.compose.domain.model.QualityFilter.HIGH -> bitrate >= 256
                            com.jabook.app.jabook.compose.domain.model.QualityFilter.STANDARD -> bitrate >= 128
                            com.jabook.app.jabook.compose.domain.model.QualityFilter.LOW -> bitrate in 1..<128
                        }
                    }
            }

            // Apply sort
            processing =
                when (_sortOrder.value) {
                    SearchSortOrder.RELEVANCE -> processing // Default order
                    SearchSortOrder.DATE_DESC ->
                        processing.sortedWith(compareByDescending(nullsFirst<Long>()) { it.registeredAtEpochSec })
                    SearchSortOrder.DATE_ASC ->
                        processing.sortedWith(compareBy(nullsLast<Long>()) { it.registeredAtEpochSec })
                    SearchSortOrder.SIZE_DESC -> processing.sortedByDescending { parseSize(it.size) }
                    SearchSortOrder.SIZE_ASC -> processing.sortedBy { parseSize(it.size) }
                    SearchSortOrder.SEEDERS_DESC -> processing.sortedByDescending { it.seeders }
                    SearchSortOrder.TITLE_ASC -> processing.sortedBy { it.title }
                    SearchSortOrder.TITLE_DESC -> processing.sortedByDescending { it.title }
                }

            return processing
        }

        private fun parseSize(sizeStr: String): Long =
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .parseSizeBytes(sizeStr) ?: 0L

        /**
         * Save search to history.
         */
        public fun saveSearchToHistory(
            query: String,
            resultCount: Int = 0,
        ) {
            if (query.isBlank()) return
            viewModelScope.launch {
                searchHistoryRepository.saveSearch(query, resultCount)
            }
        }

        /**
         * Delete specific search history item.
         */
        public fun deleteSearchHistoryItem(id: Int) {
            viewModelScope.launch {
                searchHistoryRepository.deleteSearch(id.toLong())
            }
        }

        /**
         * Clear all search history.
         */
        public fun clearSearchHistory() {
            viewModelScope.launch {
                searchHistoryRepository.clearAll()
            }
        }

        /**
         * Toggle favorite status for a search result.
         */
        public fun toggleFavorite(result: RutrackerSearchResult) {
            viewModelScope.launch {
                if (favoriteIds.value.contains(result.topicId)) {
                    favoritesRepository.removeFromFavorites(result.topicId)
                } else {
                    val favorite =
                        FavoriteItem(
                            topicId = result.topicId,
                            title = result.title,
                            author = result.author,
                            category = result.category,
                            size = result.size,
                            seeders = result.seeders,
                            leechers = result.leechers,
                            magnetUrl = result.magnetUrl ?: "",
                            coverUrl = result.coverUrl,
                            performer = null,
                            genres = null,
                            addedDate =
                                java.time.Instant
                                    .now()
                                    .toString(),
                            addedToFavorites =
                                java.time.Instant
                                    .now()
                                    .toString(),
                        )
                    favoritesRepository.addToFavorites(favorite)
                }
            }
        }

        internal companion object {
            /** Covers fetched right away for the top of the list; CoverLoader queues and rate-limits them. */
            const val EAGER_COVER_LOADS = 40
            const val POPULAR_LIMIT = 30

            // "320 kbps", "128kbit/s", "192 kb/s"
            private val BITRATE_PATTERN = Regex("(\\d{2,3})\\s*k(?:bit|bps|b/s)")

            /** Bitrate in kbit/s from a search result title, for the quality filter; 128 (standard) when unknown. */
            internal fun extractBitrate(rawTitle: String): Int {
                val title = rawTitle.lowercase()
                BITRATE_PATTERN.find(title)?.let { return it.groupValues[1].toIntOrNull() ?: 128 }
                // Lossless reads as high quality.
                if (title.contains("flac") || title.contains("lossless") || title.contains("alac")) return 320
                return 128
            }
        }
    }

/**
 * Creates a BookActionsProvider for local search results.
 */
public fun SearchViewModel.createLocalBookActionsProvider(
    onBookClick: (String) -> Unit,
): com.jabook.app.jabook.compose.domain.model.BookActionsProvider =
    com.jabook.app.jabook.compose.domain.model.BookActionsProvider(
        onBookClick = onBookClick,
        onBookLongPress = {}, // No long press for search results
        onToggleFavorite = { _, _ -> }, // No favorite for local books in search
        favoriteIds = emptySet(),
        showProgress = false, // Don't show progress in search
        showFavoriteButton = false, // Don't show favorite button for local results
    )

/**
 * Creates a BookActionsProvider for online search results (RutrackerSearchResult).
 *
 * Note: onBookClick takes the full RutrackerSearchResult instead of just ID.
 */
public fun SearchViewModel.createOnlineBookActionsProvider(
    onBookClick: (RutrackerSearchResult) -> Unit,
    onToggleFavorite: (RutrackerSearchResult) -> Unit,
): Pair<
    com.jabook.app.jabook.compose.domain.model.BookActionsProvider,
    (
        String,
    ) -> RutrackerSearchResult?,
> {
    // We need a way to map book ID back to RutrackerSearchResult for callbacks
    val currentResults = mutableMapOf<String, RutrackerSearchResult>()

    val provider =
        com.jabook.app.jabook.compose.domain.model.BookActionsProvider(
            onBookClick = { bookId ->
                currentResults[bookId]?.let(onBookClick)
            },
            onBookLongPress = {}, // No long press for online results
            onToggleFavorite = { bookId, _ ->
                currentResults[bookId]?.let(onToggleFavorite)
            },
            favoriteIds = favoriteIds.value,
            showProgress = false,
            showFavoriteButton = true, // Show favorite button for online results
        )

    return provider to { id -> currentResults[id] }
}
