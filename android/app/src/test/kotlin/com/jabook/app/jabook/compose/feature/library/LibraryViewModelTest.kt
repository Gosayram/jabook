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

import android.app.Application
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.cash.turbine.test
import com.jabook.app.jabook.audio.domain.usecase.ListeningStatsSummary
import com.jabook.app.jabook.audio.domain.usecase.ListeningStatsUseCase
import com.jabook.app.jabook.compose.data.local.dao.BooksDao
import com.jabook.app.jabook.compose.data.model.BookSortOrder
import com.jabook.app.jabook.compose.data.model.DownloadStatus
import com.jabook.app.jabook.compose.data.model.LibraryViewMode
import com.jabook.app.jabook.compose.data.model.UserData
import com.jabook.app.jabook.compose.data.repository.FavoritesRepository
import com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository
import com.jabook.app.jabook.compose.domain.model.Book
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    private val getLibraryUseCase: GetLibraryUseCase = mock()
    private val searchBooksUseCase: SearchBooksUseCase = mock()
    private val getFavoriteBooksUseCase: GetFavoriteBooksUseCase = mock()
    private val getRecentlyPlayedBooksUseCase: GetRecentlyPlayedBooksUseCase = mock()
    private val getInProgressBooksUseCase: GetInProgressBooksUseCase = mock()
    private val toggleFavoriteUseCase: ToggleFavoriteUseCase = mock()
    private val getChaptersUseCase: GetChaptersUseCase = mock()
    private val deleteBookUseCase: DeleteBookUseCase = mock()
    private val deleteBookFilesUseCase: DeleteBookFilesUseCase = mock()
    private val audioPlayerController: AudioPlayerController =
        mock { on { currentBookId } doReturn MutableStateFlow<String?>(null) }
    private val favoritesRepository: FavoritesRepository = mock()
    private val workManager: WorkManager = mock()
    private val userPreferencesRepository: UserPreferencesRepository = mock()
    private val booksDao: BooksDao = mock()
    private val playbackPositionDao: com.jabook.app.jabook.audio.data.local.dao.PlaybackPositionDao = mock()
    private val application: Application = mock()
    private val listeningStatsUseCase: ListeningStatsUseCase = mock()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val userDataFlow = MutableStateFlow(UserData())

    private lateinit var viewModel: LibraryViewModel

    private val bookAlpha =
        Book(
            id = "1",
            title = "Alpha Book",
            author = "Author A",
            coverUrl = null,
            description = "desc",
            totalDuration = 1.hours,
            currentPosition = 900000L.milliseconds,
            progress = 0.25f,
            currentChapterIndex = 0,
            downloadStatus = DownloadStatus.NOT_DOWNLOADED,
            downloadProgress = 0f,
            localPath = null,
            addedDate = 1000L,
            lastPlayedDate = 3000L,
            isFavorite = false,
            sourceUrl = null,
        )

    private val bookBeta =
        Book(
            id = "2",
            title = "Beta Novel",
            author = "Author B",
            coverUrl = null,
            description = "desc",
            totalDuration = 2.hours,
            currentPosition = 2.hours,
            progress = 1.0f,
            currentChapterIndex = 5,
            downloadStatus = DownloadStatus.DOWNLOADED,
            downloadProgress = 1.0f,
            localPath = "/books/beta",
            addedDate = 2000L,
            lastPlayedDate = 5000L,
            isFavorite = true,
            sourceUrl = null,
        )

    private val bookGamma =
        Book(
            id = "3",
            title = "Gamma Guide",
            author = "Author C",
            coverUrl = null,
            description = "desc",
            totalDuration = 3.hours,
            currentPosition = 0.milliseconds,
            progress = 0f,
            currentChapterIndex = 0,
            downloadStatus = DownloadStatus.NOT_DOWNLOADED,
            downloadProgress = 0f,
            localPath = null,
            addedDate = 3000L,
            lastPlayedDate = null,
            isFavorite = false,
            sourceUrl = null,
        )

    private val allBooks = listOf(bookAlpha, bookBeta, bookGamma)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        whenever(userPreferencesRepository.userData).thenReturn(userDataFlow)
        whenever(listeningStatsUseCase.observeSummary(any(), any()))
            .thenReturn(flowOf(ListeningStatsSummary(0L, 0L, 0, 0)))
        // A bare mock answers 0 (= PERMISSION_GRANTED); default to no storage access so an
        // empty library does not auto-start a scan in unrelated tests.
        whenever(application.checkPermission(any(), any(), any()))
            .thenReturn(android.content.pm.PackageManager.PERMISSION_DENIED)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(books: List<Book> = allBooks): LibraryViewModel {
        whenever(getLibraryUseCase(any())).thenReturn(flowOf(books))
        whenever(getFavoriteBooksUseCase()).thenReturn(flowOf(books.filter { it.isFavorite }))
        whenever(getRecentlyPlayedBooksUseCase(any())).thenReturn(flowOf(books.filter { it.lastPlayedDate != null }))
        whenever(getInProgressBooksUseCase()).thenReturn(flowOf(books.filter { it.isStarted && !it.isCompleted }))
        return LibraryViewModel(
            getLibraryUseCase,
            searchBooksUseCase,
            getFavoriteBooksUseCase,
            getRecentlyPlayedBooksUseCase,
            getInProgressBooksUseCase,
            toggleFavoriteUseCase,
            getChaptersUseCase,
            deleteBookUseCase,
            deleteBookFilesUseCase,
            audioPlayerController,
            favoritesRepository,
            workManager,
            userPreferencesRepository,
            booksDao,
            playbackPositionDao,
            application,
            listeningStatsUseCase,
            object : com.jabook.app.jabook.compose.core.di.AppDispatchers {
                override val io = testDispatcher
                override val default = testDispatcher
                override val main = testDispatcher
                override val unconfined = testDispatcher
            },
        )
    }

    // --- Initial load ---

    @Test
    fun `initial state is Loading`() =
        runTest {
            viewModel = createViewModel()
            assertEquals(LibraryUiState.Loading, viewModel.uiState.value)
        }

    @Test
    fun `initial load emits success with all books`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Success)
                assertEquals(3, (state as LibraryUiState.Success).books.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initial load with empty library emits Empty state`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel(books = emptyList())

            viewModel.uiState.test {
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Empty)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Search filtering ---

    @Test
    fun `search query filters books by title`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSearchQueryChanged("Alpha")
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Success)
                val books = (state as LibraryUiState.Success).books
                assertEquals(1, books.size)
                assertEquals("Alpha Book", books[0].title)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `search query filters books by author`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSearchQueryChanged("Author C")
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Success)
                val books = (state as LibraryUiState.Success).books
                assertEquals(1, books.size)
                assertEquals("Gamma Guide", books[0].title)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `search query is case insensitive`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSearchQueryChanged("alpha")
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Success)
                assertEquals(1, (state as LibraryUiState.Success).books.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `search query with no matches emits Empty`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSearchQueryChanged("ZZZZZ")
                advanceUntilIdle()
                val state = expectMostRecentItem()
                assertTrue(state is LibraryUiState.Empty)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `clearing search query restores all books`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSearchQueryChanged("Alpha")
                advanceUntilIdle()
                val filtered = expectMostRecentItem() as LibraryUiState.Success
                assertEquals(1, filtered.books.size)

                viewModel.onSearchQueryChanged("")
                advanceUntilIdle()
                val restored = expectMostRecentItem() as LibraryUiState.Success
                assertEquals(3, restored.books.size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Sort modes ---

    @Test
    fun `sort order change triggers library reload`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSortOrderChanged(BookSortOrder.TITLE_ASC)
                advanceUntilIdle()

                verify(getLibraryUseCase).invoke(BookSortOrder.TITLE_ASC)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `sort order change persists to preferences`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onSortOrderChanged(BookSortOrder.AUTHOR_ASC)
                advanceUntilIdle()

                verify(userPreferencesRepository).setSortOrder(BookSortOrder.AUTHOR_ASC)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Quick filter lists (use case delegation) ---

    @Test
    fun `favorite books use case is invoked`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()
            advanceUntilIdle()

            verify(getFavoriteBooksUseCase).invoke()
        }

    @Test
    fun `in progress books use case is invoked`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()
            advanceUntilIdle()

            verify(getInProgressBooksUseCase).invoke()
        }

    @Test
    fun `recently played use case is invoked`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()
            advanceUntilIdle()

            verify(getRecentlyPlayedBooksUseCase).invoke(any())
        }

    // --- Book deletion ---

    @Test
    fun `delete book calls delete use case`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.deleteBook("1")
                advanceUntilIdle()

                verify(deleteBookUseCase).invoke("1")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `book stays in the library when its files cannot be deleted`() =
        runTest(testDispatcher.scheduler) {
            whenever(deleteBookFilesUseCase.invoke("1")).thenReturn(false)
            whenever(application.getString(any())).thenReturn("not deleted")
            viewModel = createViewModel()

            viewModel.deleteBook("1", deleteFiles = true)
            advanceUntilIdle()

            verify(deleteBookUseCase, never()).invoke("1")
        }

    // --- Favorite toggle ---

    @Test
    fun `toggle favorite calls use case`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.toggleFavorite("1", true)
                advanceUntilIdle()

                verify(toggleFavoriteUseCase).invoke("1", true)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `toggle favorite remove calls repository remove`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.toggleFavorite("2", false)
                advanceUntilIdle()

                verify(toggleFavoriteUseCase).invoke("2", false)
                verify(favoritesRepository).removeFromFavorites("2")
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Book properties dialog ---

    @Test
    fun `show book properties sets selected book`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.showBookProperties("1")
                advanceUntilIdle()

                val selected = viewModel.selectedBookForProperties.value
                assertEquals("1", selected?.id)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `hide book properties clears selected book`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.showBookProperties("1")
                advanceUntilIdle()
                viewModel.hideBookProperties()

                assertNull(viewModel.selectedBookForProperties.value)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- View mode ---

    @Test
    fun `view mode change persists to preferences`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.onViewModeChanged(LibraryViewMode.GRID_COMPACT)
                advanceUntilIdle()

                verify(userPreferencesRepository).setViewMode(LibraryViewMode.GRID_COMPACT)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Spotlight ---

    @Test
    fun `complete spotlight persists and updates state`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.uiState.test {
                advanceUntilIdle()
                expectMostRecentItem()

                viewModel.completeSpotlight()
                advanceUntilIdle()

                verify(userPreferencesRepository).setSpotlightCompleted(true)
                assertTrue(viewModel.spotlightCompleted.value)
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Library scan ---

    private fun stubSucceededScan(booksFound: Int) {
        val workInfo: WorkInfo = mock()
        whenever(workInfo.state).thenReturn(WorkInfo.State.SUCCEEDED)
        whenever(workInfo.outputData).thenReturn(workDataOf("booksFound" to booksFound))
        whenever(workManager.getWorkInfoByIdFlow(any<UUID>())).thenReturn(flowOf(workInfo))
    }

    @Test
    fun `scan completion with new books resets search query`() =
        runTest(testDispatcher.scheduler) {
            stubSucceededScan(booksFound = 2)
            whenever(application.getString(any(), any())).thenReturn("found")
            viewModel = createViewModel()

            viewModel.onSearchQueryChanged("Alpha")
            viewModel.startLibraryScan()
            advanceUntilIdle()

            assertEquals("", viewModel.searchQuery.value)
            assertEquals(ScanState.Completed(2), viewModel.scanState.value)
        }

    @Test
    fun `scan completion with no books keeps search query`() =
        runTest(testDispatcher.scheduler) {
            stubSucceededScan(booksFound = 0)
            whenever(application.getString(any())).thenReturn("none")
            viewModel = createViewModel()

            viewModel.onSearchQueryChanged("Alpha")
            viewModel.startLibraryScan()
            advanceUntilIdle()

            assertEquals("Alpha", viewModel.searchQuery.value)
        }

    @Test
    fun `empty library starts one scan once storage access exists`() =
        runTest(testDispatcher.scheduler) {
            stubSucceededScan(booksFound = 0)
            whenever(application.getString(any())).thenReturn("none")
            whenever(application.checkPermission(any(), any(), any()))
                .thenReturn(android.content.pm.PackageManager.PERMISSION_GRANTED)

            viewModel = createViewModel(books = emptyList())
            viewModel.autoScanIfLibraryEmpty()
            viewModel.autoScanIfLibraryEmpty() // second resume must not rescan
            advanceUntilIdle()

            verify(workManager).enqueueUniqueWork(any<String>(), any(), any<androidx.work.OneTimeWorkRequest>())
        }

    // --- Mark finished / reset progress ---

    @Test
    fun `mark as finished puts the book and the player at the end of the last chapter`() =
        runTest(testDispatcher.scheduler) {
            val chapters =
                listOf(
                    com.jabook.app.jabook.compose.domain.model.Chapter
                        .preview()
                        .copy(chapterIndex = 0, duration = 60_000.milliseconds),
                    com.jabook.app.jabook.compose.domain.model.Chapter
                        .preview()
                        .copy(chapterIndex = 1, duration = 90_000.milliseconds),
                )
            whenever(getChaptersUseCase.invoke("book-1")).thenReturn(flowOf(chapters))
            viewModel = createViewModel()

            viewModel.setBookFinished("book-1", finished = true)
            advanceUntilIdle()

            verify(booksDao).updatePlaybackProgress(eq("book-1"), eq(90_000L), eq(1f), eq(1), any())
            verify(booksDao).setAllChaptersCompleted("book-1", true)
            verify(playbackPositionDao).upsertPosition(
                argThat { bookId == "book-1" && trackIndex == 1 && position == 90_000L },
            )
        }

    @Test
    fun `reset progress puts the book and the player back at the start`() =
        runTest(testDispatcher.scheduler) {
            viewModel = createViewModel()

            viewModel.setBookFinished("book-1", finished = false)
            advanceUntilIdle()

            verify(booksDao).updatePlaybackProgress(eq("book-1"), eq(0L), eq(0f), eq(0), any())
            verify(booksDao).setAllChaptersCompleted("book-1", false)
            verify(playbackPositionDao).upsertPosition(
                argThat { bookId == "book-1" && trackIndex == 0 && position == 0L },
            )
        }

    @Test
    fun `finished position is the end of the highest chapter, none without chapters`() {
        val chapters =
            listOf(
                com.jabook.app.jabook.compose.domain.model.Chapter
                    .preview()
                    .copy(chapterIndex = 2, duration = 5_000.milliseconds),
                com.jabook.app.jabook.compose.domain.model.Chapter
                    .preview()
                    .copy(chapterIndex = 0, duration = 9_000.milliseconds),
            )

        org.junit.Assert.assertEquals(2 to 5_000L, finishedPosition(chapters))
        org.junit.Assert.assertNull(finishedPosition(emptyList()))
    }
}
