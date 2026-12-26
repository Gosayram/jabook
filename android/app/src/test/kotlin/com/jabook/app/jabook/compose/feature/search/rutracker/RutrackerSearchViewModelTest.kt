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

import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import com.jabook.app.jabook.compose.data.repository.BooksRepository
import com.jabook.app.jabook.compose.data.repository.RutrackerRepository
import com.jabook.app.jabook.compose.domain.model.AppError
import com.jabook.app.jabook.compose.domain.model.Result
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class RutrackerSearchViewModelTest {
    private val repository: RutrackerRepository = mock()
    private val booksRepository: BooksRepository = mock()
    private val coverLoader: CoverLoader = mock()
    private val coverEvents = MutableSharedFlow<CoverLoader.CoverLoadedEvent>()
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModel: RutrackerSearchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        whenever(booksRepository.getAllBooks()).thenReturn(flowOf(emptyList()))
        whenever(coverLoader.coverLoadedEvents).thenReturn(coverEvents)
        viewModel = RutrackerSearchViewModel(repository, booksRepository, coverLoader, NoOpLoggerFactory)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `failed remote search is shown as an error instead of empty results`() =
        runTest(testDispatcher.scheduler) {
            whenever(repository.searchAudiobooksFlow(any(), any(), any(), any())).thenReturn(
                flowOf(Result.Error(AppError.NetworkError.HttpError(code = 400))),
            )

            viewModel.search("query")
            advanceUntilIdle()

            val state = viewModel.searchState.value
            assertTrue(state is SearchState.Error)
            assertEquals(R.string.serverError, (state as SearchState.Error).messageRes)
        }

    @Test
    fun `new search cancels the previous search`() =
        runTest(testDispatcher.scheduler) {
            val first = MutableSharedFlow<Result<List<RutrackerSearchResult>, AppError>>(replay = 1)
            val second = MutableSharedFlow<Result<List<RutrackerSearchResult>, AppError>>(replay = 1)
            whenever(repository.searchAudiobooksFlow(eq("first"), any(), any(), any())).thenReturn(first)
            whenever(repository.searchAudiobooksFlow(eq("second"), any(), any(), any())).thenReturn(second)

            viewModel.search("first")
            runCurrent()
            viewModel.search("second")
            runCurrent()
            second.emit(Result.Success(listOf(searchResult("second"))))
            runCurrent()
            first.emit(Result.Success(listOf(searchResult("first"))))
            runCurrent()

            val state = viewModel.searchState.value as SearchState.Success
            assertEquals(
                "second",
                state.results
                    .single()
                    .result.topicId,
            )
        }

    @Test
    fun `cover event from old results does not replace a new loading search`() =
        runTest(testDispatcher.scheduler) {
            val first = MutableSharedFlow<Result<List<RutrackerSearchResult>, AppError>>(replay = 1)
            val second = MutableSharedFlow<Result<List<RutrackerSearchResult>, AppError>>()
            whenever(repository.searchAudiobooksFlow(eq("first"), any(), any(), any())).thenReturn(first)
            whenever(repository.searchAudiobooksFlow(eq("second"), any(), any(), any())).thenReturn(second)

            viewModel.search("first")
            runCurrent()
            first.emit(Result.Success(listOf(searchResult("first"))))
            runCurrent()
            viewModel.search("second")
            runCurrent()
            coverEvents.emit(CoverLoader.CoverLoadedEvent("first", "https://example.com/cover.jpg"))
            runCurrent()

            assertTrue(viewModel.searchState.value is SearchState.Loading)
        }

    @Test
    fun `empty first result shows NoResults instead of an endless spinner`() =
        runTest(testDispatcher.scheduler) {
            whenever(repository.searchAudiobooksFlow(any(), any(), any(), any())).thenReturn(
                MutableSharedFlow<Result<List<RutrackerSearchResult>, AppError>>(replay = 1).apply {
                    tryEmit(Result.Success(emptyList()))
                },
            )

            viewModel.search("query")
            runCurrent()

            assertEquals(SearchState.NoResults("query", filteredOut = false), viewModel.searchState.value)
        }

    @Test
    fun `a new sort order reads the open category again from its first page`() =
        runTest(testDispatcher.scheduler) {
            whenever(repository.browseIndexCategory(any(), any(), any(), any(), eq(SearchSortOrder.RELEVANCE), any()))
                .thenReturn(listOf(searchResult("popular")))
            whenever(repository.browseIndexCategory(any(), any(), any(), eq(0), eq(SearchSortOrder.DATE_DESC), any()))
                .thenReturn(listOf(searchResult("newest")))

            viewModel.openCategory("Русская литература")
            advanceUntilIdle()
            viewModel.updateSortOrder(SearchSortOrder.DATE_DESC)
            advanceUntilIdle()

            assertEquals(listOf("newest"), (viewModel.searchState.value as SearchState.Success).results.map { it.result.topicId })
        }

    @Test
    fun `filters read the open category again and say when they hide everything`() =
        runTest(testDispatcher.scheduler) {
            val limits = SearchFilters(minSeeders = 5, minSize = 100L * 1024 * 1024)
            whenever(repository.browseIndexCategory(any(), any(), any(), any(), any(), eq(SearchFilters())))
                .thenReturn(listOf(searchResult("any")))
            whenever(repository.browseIndexCategory(any(), any(), any(), eq(0), any(), eq(limits))).thenReturn(emptyList())

            viewModel.openCategory("Русская литература")
            advanceUntilIdle()
            viewModel.updateFilters(RutrackerSearchFilters(minSeeders = 5, minSizeMb = 100))
            advanceUntilIdle()

            assertEquals(SearchState.NoResults("Русская литература", filteredOut = true), viewModel.searchState.value)
        }

    @Test
    fun `filters run the text search again`() =
        runTest(testDispatcher.scheduler) {
            whenever(repository.searchAudiobooksFlow(eq("query"), any(), any(), eq(SearchFilters())))
                .thenReturn(flowOf(Result.Success(listOf(searchResult("popular")))))
            whenever(repository.searchAudiobooksFlow(eq("query"), any(), any(), eq(SearchFilters(maxSize = 5L * 1024 * 1024 * 1024))))
                .thenReturn(flowOf(Result.Success(listOf(searchResult("beyond the first 200")))))

            viewModel.search("query")
            advanceUntilIdle()
            viewModel.updateFilters(RutrackerSearchFilters(maxSizeMb = 5 * 1024))
            advanceUntilIdle()

            assertEquals(
                listOf("beyond the first 200"),
                (viewModel.searchState.value as SearchState.Success).results.map { it.result.topicId },
            )
        }

    @Test
    fun `a new sort order runs the text search again`() =
        runTest(testDispatcher.scheduler) {
            whenever(repository.searchAudiobooksFlow(eq("query"), any(), eq(SearchSortOrder.RELEVANCE), any()))
                .thenReturn(flowOf(Result.Success(listOf(searchResult("popular")))))
            whenever(repository.searchAudiobooksFlow(eq("query"), any(), eq(SearchSortOrder.DATE_DESC), any()))
                .thenReturn(flowOf(Result.Success(listOf(searchResult("newest")))))

            viewModel.search("query")
            advanceUntilIdle()
            viewModel.updateSortOrder(SearchSortOrder.DATE_DESC)
            advanceUntilIdle()

            assertEquals(listOf("newest"), (viewModel.searchState.value as SearchState.Success).results.map { it.result.topicId })
        }

    @Test
    fun `a category opens as an index browse and pages on until a short page`() =
        runTest(testDispatcher.scheduler) {
            val fullPage = (1..100).map { searchResult("a$it") }
            val lastPage = (1..7).map { searchResult("b$it") }
            whenever(repository.browseIndexCategory(eq("Русская литература"), eq(""), eq(100), eq(0), any(), any())).thenReturn(fullPage)
            whenever(repository.browseIndexCategory(eq("Русская литература"), eq(""), eq(100), eq(100), any(), any())).thenReturn(lastPage)

            viewModel.openCategory("Русская литература")
            advanceUntilIdle()
            assertEquals(100, (viewModel.searchState.value as SearchState.Success).results.size)

            viewModel.loadMoreCategory()
            advanceUntilIdle()
            assertEquals(107, (viewModel.searchState.value as SearchState.Success).results.size)

            // A short page was the last one: no further request.
            viewModel.loadMoreCategory()
            advanceUntilIdle()
            org.mockito.kotlin
                .verify(repository, org.mockito.kotlin.times(2))
                .browseIndexCategory(eq("Русская литература"), eq(""), eq(100), any(), any(), any())
        }

    @Test
    fun `category names shorten to the part before the first comma`() {
        assertEquals("Российская фантастика", shortCategoryName("Российская фантастика, фэнтези, мистика, ужасы, фанфики"))
        assertEquals("Русская литература", shortCategoryName("Русская литература"))
        assertEquals(", странное", shortCategoryName(", странное"))
    }

    private fun searchResult(
        topicId: String,
        size: String = "1 MB",
    ): RutrackerSearchResult =
        RutrackerSearchResult(
            topicId = topicId,
            title = topicId,
            author = "author",
            category = "category",
            size = size,
            seeders = 1,
            leechers = 0,
            magnetUrl = null,
            torrentUrl = "https://example.com/$topicId.torrent",
        )
}
