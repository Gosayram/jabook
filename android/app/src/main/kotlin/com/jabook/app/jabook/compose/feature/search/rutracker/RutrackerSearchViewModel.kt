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

package com.jabook.app.jabook.compose.feature.search.rutracker

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.repository.BooksRepository
import com.jabook.app.jabook.compose.data.repository.RutrackerRepository
import com.jabook.app.jabook.compose.domain.model.AppError
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import com.jabook.app.jabook.compose.feature.userMessageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.jabook.app.jabook.compose.domain.model.Result as DomainResult

/**
 * UI model for search result with library status.
 */
public data class SearchResultUi(
    val result: RutrackerSearchResult,
    val isInLibrary: Boolean = false,
)

/**
 * ViewModel for RuTracker search functionality.
 *
 * Manages search state and communicates with RutrackerRepository.
 */
@HiltViewModel
public class RutrackerSearchViewModel
    @Inject
    constructor(
        private val repository: RutrackerRepository,
        private val booksRepository: BooksRepository,
        private val coverLoader: CoverLoader,
        private val loggerFactory: LoggerFactory,
    ) : ViewModel() {
        private val logger = loggerFactory.get("RutrackerSearchViewModel")

        private val _searchState = MutableStateFlow<SearchState>(SearchState.Empty)
        private var lastQuery: String = ""
        private var lastForumIds: String? = null
        public val searchState: StateFlow<SearchState> = _searchState.asStateFlow()

        private val _filters = MutableStateFlow(RutrackerSearchFilters())
        public val filters: StateFlow<RutrackerSearchFilters> = _filters.asStateFlow()

        private val _sortOrder = MutableStateFlow(SearchSortOrder.RELEVANCE)
        public val sortOrder: StateFlow<SearchSortOrder> = _sortOrder.asStateFlow()

        // By publication date, see OfflineSearchDao.getRecentTopics.
        private val _recentTopics = MutableStateFlow<List<SearchResultUi>>(emptyList())
        public val recentTopics: StateFlow<List<SearchResultUi>> = _recentTopics.asStateFlow()

        // Store original results (already sorted by the index) for client-side filtering
        private var originalResults: List<RutrackerSearchResult> = emptyList()
        private var searchJob: Job? = null
        private val eagerCoverBatchSize = 24

        // Cache of library book source URLs to check "In Library" status against
        private val librarySourceUrls: StateFlow<Set<String>> =
            booksRepository
                .getAllBooks()
                .map { books -> books.mapNotNull { it.sourceUrl }.toSet() }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = emptySet(),
                )

        init {
            viewModelScope.launch {
                coverLoader.coverLoadedEvents.collect { event ->
                    applyCoverUpdate(
                        topicId = event.topicId,
                        coverUrl = event.coverUrl,
                    )
                }
            }
        }

        /**
         * Search for audiobooks.
         *
         * @param query Search query
         * @param forumIds Optional forum IDs filter (defaults to audiobooks forums only)
         */
        public fun search(
            query: String,
            forumIds: String? = RutrackerApi.AUDIOBOOKS_FORUM_IDS,
        ) {
            if (query.isBlank()) {
                searchJob?.cancel()
                searchJob = null
                logger.d { "Empty query, clearing search state" }
                _searchState.value = SearchState.Empty
                return
            }

            logger.d { "Starting search: query='$query', forumIds=$forumIds" }
            lastQuery = query
            lastForumIds = forumIds
            categoryCategory = null
            searchJob?.cancel()
            loadMoreJob?.cancel()
            originalResults = emptyList()
            searchJob =
                viewModelScope.launch {
                    _searchState.value = SearchState.Loading

                    try {
                        var isFirstEmission: Boolean = true
                        // Combine search results flow with library books flow
                        combine(
                            repository.searchAudiobooksFlow(query, forumIds, _sortOrder.value),
                            librarySourceUrls,
                        ) {
                            result: DomainResult<List<RutrackerSearchResult>, AppError>,
                            libraryUrls: Set<String>,
                            ->
                            result to libraryUrls
                        }.collect { (result, libraryUrls) ->
                            val isCachedEmission = isFirstEmission
                            isFirstEmission = false

                            when (result) {
                                is DomainResult.Success -> {
                                    val results = result.data
                                    logger.d {
                                        "Search results received: ${results.size} results " +
                                            "(cached: $isCachedEmission, libraryUrls: ${libraryUrls.size})"
                                    }
                                    originalResults = results
                                    val filtered = applyFilters(results)
                                    logger.d {
                                        "After filters: ${filtered.size} results " +
                                            "(from ${results.size} original)"
                                    }

                                    // Map to UI model
                                    val uiResults =
                                        filtered.map {
                                            val inLib =
                                                libraryUrls.contains(it.topicId) ||
                                                    libraryUrls.any { url -> url.contains(it.topicId) }
                                            SearchResultUi(
                                                result = it,
                                                isInLibrary = inLib,
                                            )
                                        }

                                    logger.d {
                                        "UI results: ${uiResults.size} items, " +
                                            "${uiResults.count { it.isInLibrary }} in library"
                                    }

                                    _searchState.value =
                                        // The index-backed flow's first emission is the real answer; waiting for a
                                        // "fresh" one on empty left the spinner running forever (the flow never completes).
                                        if (filtered.isEmpty()) {
                                            SearchState.NoResults(query, filteredOut = results.isNotEmpty())
                                        } else {
                                            logger.d { "Setting Success state with ${uiResults.size} results" }
                                            SearchState.Success(uiResults, isCached = isCachedEmission)
                                        }

                                    // Eager-load only first visible-ish batch to avoid network fan-out stalls.
                                    if (filtered.isNotEmpty()) {
                                        filtered.take(eagerCoverBatchSize).forEach { item ->
                                            if (item.coverUrl.isNullOrBlank()) {
                                                coverLoader.loadCover(item.topicId)
                                            }
                                        }
                                    }
                                }
                                is DomainResult.Error -> {
                                    logger.e {
                                        "Search failed for query '$query': ${result.error.message}"
                                    }
                                    val currentState = _searchState.value
                                    if (currentState !is SearchState.Success) {
                                        _searchState.value =
                                            SearchState.Error(result.error.userMessageRes())
                                    } else {
                                        logger.d { "Keeping current Success state despite error" }
                                    }
                                }
                                is DomainResult.Loading -> {}
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.e(e) { "Search flow failed for query '$query'" }
                        _searchState.value = SearchState.Error(R.string.unknownError)
                    }
                    // Flow completed without a fresh network result (e.g. offline
                    // cache-only emission) — don't leave the user on an eternal spinner.
                    if (_searchState.value is SearchState.Loading) {
                        logger.w { "Search flow completed while still Loading; transitioning to Empty" }
                        _searchState.value = SearchState.Empty
                    }
                }
        }

        /**
         * Clear search results.
         */
        public fun clearSearch() {
            searchJob?.cancel()
            searchJob = null
            _searchState.value = SearchState.Empty
            originalResults = emptyList()
        }

        public fun requestCoverLoad(topicId: String) {
            if (topicId.isBlank()) return
            coverLoader.loadCover(topicId)
        }

        public fun requestCoverLoads(topicIds: List<String>) {
            if (topicIds.isEmpty()) return
            topicIds
                .asSequence()
                .filter { it.isNotBlank() }
                .distinct()
                .forEach(coverLoader::loadCover)
        }

        // Category browse (offline index): which category and query are shown, how far the pages went.
        private var categoryCategory: String? = null
        private var initialRequestConsumed = false

        /** True once: the screen opens its initial query or category only the first time it is shown. */
        public fun consumeInitialRequest(): Boolean = !initialRequestConsumed.also { initialRequestConsumed = true }

        private var categoryQuery: String = ""
        private var categoryExhausted = false
        private var categoryLoadingMore = false
        private var loadMoreJob: Job? = null

        /**
         * Opens an index category: its most seeded releases, or those matching [query] inside it. Offline and paged
         * ([CATEGORY_PAGE] at a time, [loadMoreCategory] for the next page).
         */
        public fun openCategory(
            category: String,
            query: String = "",
        ) {
            categoryCategory = category
            categoryQuery = query.trim()
            categoryExhausted = false
            categoryLoadingMore = false
            searchJob?.cancel()
            loadMoreJob?.cancel()
            originalResults = emptyList()
            searchJob =
                viewModelScope.launch {
                    _searchState.value = SearchState.Loading
                    val page =
                        repository.browseIndexCategory(
                            category,
                            categoryQuery,
                            CATEGORY_PAGE,
                            0,
                            _sortOrder.value,
                            _filters.value.toIndexFilters(),
                        )
                    categoryExhausted = page.size < CATEGORY_PAGE
                    showCategoryResults(page, category)
                }
        }

        /** Next page of the open category; no-op while one is loading or after the last. */
        public fun loadMoreCategory() {
            val category = categoryCategory ?: return
            if (categoryExhausted || categoryLoadingMore || _searchState.value !is SearchState.Success) return
            categoryLoadingMore = true
            loadMoreJob =
                viewModelScope.launch {
                    try {
                        val page =
                            repository.browseIndexCategory(
                                category,
                                categoryQuery,
                                CATEGORY_PAGE,
                                originalResults.size,
                                _sortOrder.value,
                                _filters.value.toIndexFilters(),
                            )
                        categoryExhausted = page.size < CATEGORY_PAGE
                        val known = originalResults.mapTo(HashSet()) { it.topicId }
                        showCategoryResults(originalResults + page.filter { it.topicId !in known }, category)
                    } finally {
                        categoryLoadingMore = false
                    }
                }
        }

        private fun showCategoryResults(
            results: List<RutrackerSearchResult>,
            category: String,
        ) {
            if (categoryCategory != category) return
            originalResults = results
            val filtered = applyFilters(results)
            val libraryUrls = librarySourceUrls.value
            _searchState.value =
                if (filtered.isEmpty()) {
                    SearchState.NoResults(categoryQuery.ifEmpty { category }, filteredOut = _filters.value.isActive())
                } else {
                    SearchState.Success(
                        filtered.map { SearchResultUi(it, isInLibrary = libraryUrls.any { url -> url.contains(it.topicId) }) },
                    )
                }
            filtered.take(eagerCoverBatchSize).forEach { if (it.coverUrl.isNullOrBlank()) coverLoader.loadCover(it.topicId) }
        }

        /**
         * Load most recently indexed topics for the "Новые поступления" shelf.
         * No-op when already loaded; call again after indexing completes.
         */
        public fun loadRecentTopics(limit: Int = 20) {
            if (_recentTopics.value.isNotEmpty()) return
            viewModelScope.launch {
                try {
                    val result = repository.getRecentTopics(limit, 0)
                    if (result is DomainResult.Success) {
                        val libraryUrls = librarySourceUrls.value
                        _recentTopics.value =
                            result.data.map {
                                SearchResultUi(
                                    result = it,
                                    isInLibrary = libraryUrls.any { url -> url.contains(it.topicId) },
                                )
                            }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(e) { "Failed to load recent topics" }
                }
            }
        }

        /**
         * Update search filters: a category is read again (the index filters all of it, not only the loaded pages), search
         * results are filtered in place.
         */
        public fun updateFilters(newFilters: RutrackerSearchFilters) {
            if (_filters.value == newFilters) return
            _filters.value = newFilters
            categoryCategory?.let { openCategory(it, categoryQuery) } ?: reapplyFilters()
        }

        /**
         * Update sort order and read the results again: the index sorts all of them, not only the loaded pages.
         */
        public fun updateSortOrder(newSortOrder: SearchSortOrder) {
            if (_sortOrder.value == newSortOrder) return
            _sortOrder.value = newSortOrder
            val category = categoryCategory
            when {
                category != null -> openCategory(category, categoryQuery)
                _searchState.value !is SearchState.Empty -> search(lastQuery, lastForumIds)
            }
        }

        /**
         * Reapply current filters to stored results.
         */
        private fun reapplyFilters() {
            if (originalResults.isEmpty()) return

            val filtered = applyFilters(originalResults)
            // Preserve isCached state
            val currentIsCached = (_searchState.value as? SearchState.Success)?.isCached ?: false
            val libraryUrls = librarySourceUrls.value

            val uiResults =
                filtered.map {
                    val inLib = libraryUrls.any { url -> url.contains(it.topicId) }
                    SearchResultUi(
                        result = it,
                        isInLibrary = inLib,
                    )
                }

            _searchState.value =
                if (filtered.isEmpty()) {
                    SearchState.NoResults(lastQuery, filteredOut = true)
                } else {
                    SearchState.Success(uiResults, isCached = currentIsCached)
                }
        }

        private fun applyCoverUpdate(
            topicId: String,
            coverUrl: String,
        ) {
            if (originalResults.none { it.topicId == topicId && it.coverUrl != coverUrl }) {
                return
            }
            originalResults =
                originalResults.map { item ->
                    if (item.topicId == topicId) {
                        item.copy(coverUrl = coverUrl)
                    } else {
                        item
                    }
                }
            reapplyFilters()
        }

        /**
         * Apply filters to results.
         */
        private fun applyFilters(results: List<RutrackerSearchResult>): List<RutrackerSearchResult> {
            var filtered = results

            // Apply filters
            val currentFilters = _filters.value
            if (currentFilters.isActive()) {
                filtered =
                    filtered.filter { result ->
                        val passesSeederFilter =
                            currentFilters.minSeeders?.let { min ->
                                result.seeders >= min
                            } ?: true

                        val passesSizeFilter =
                            if (currentFilters.minSizeMb != null || currentFilters.maxSizeMb != null) {
                                val sizeMb = parseSizeToMb(result.size)
                                val passesMin = currentFilters.minSizeMb?.let { sizeMb >= it } ?: true
                                val passesMax = currentFilters.maxSizeMb?.let { sizeMb <= it } ?: true
                                passesMin && passesMax
                            } else {
                                true
                            }

                        passesSeederFilter && passesSizeFilter
                    }
            }

            return filtered
        }

        /**
         * Parse size string to MB for filtering.
         * Handles formats like "1.5 GB", "500 MB", etc.
         */
        private fun parseSizeToMb(sizeStr: String): Double =
            (
                com.jabook.app.jabook.compose.core.util.UiFormatters
                    .parseSizeBytes(sizeStr) ?: 0L
            ) / (1024.0 * 1024.0)
    }

/**
 * State for RuTracker search.
 */
public sealed class SearchState {
    /** No search performed yet */
    public data object Empty : SearchState()

    /** Search in progress */
    public data object Loading : SearchState()

    /** A search ran and found nothing ([filteredOut]: it found topics, the filters hid them all). */
    public data class NoResults(
        val query: String,
        val filteredOut: Boolean,
    ) : SearchState()

    /** Search completed successfully */
    public data class Success(
        val results: List<SearchResultUi>,
        val isCached: Boolean = false,
    ) : SearchState()

    /** Search failed */
    public data class Error(
        @param:StringRes val messageRes: Int,
    ) : SearchState()
}

/** Releases per page of a category browse. */
private const val CATEGORY_PAGE = 100
