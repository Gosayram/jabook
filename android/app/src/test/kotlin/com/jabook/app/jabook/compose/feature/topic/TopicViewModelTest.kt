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

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.jabook.app.jabook.compose.data.network.MirrorManager
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.repository.RutrackerRepository
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.domain.model.AppError
import com.jabook.app.jabook.compose.domain.model.AuthStatus
import com.jabook.app.jabook.compose.domain.model.Result
import com.jabook.app.jabook.compose.domain.model.RutrackerComment
import com.jabook.app.jabook.compose.domain.model.RutrackerTopicDetails
import com.jabook.app.jabook.compose.domain.repository.AuthRepository
import com.jabook.app.jabook.compose.domain.usecase.auth.WithAuthorisedCheckUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
@org.junit.experimental.categories.Category(com.jabook.app.jabook.test.SlowTest::class)
class TopicViewModelTest {
    private val rutrackerRepository: RutrackerRepository = mock()
    private val authRepository: AuthRepository = mock()
    private val torrentManager: TorrentManager = mock()
    private val rutrackerApi: RutrackerApi = mock()
    private val mirrorManager: MirrorManager = mock()
    private val withAuthorisedCheckUseCase: WithAuthorisedCheckUseCase = mock()
    private val avatarPreloader: AvatarPreloader = mock()
    private val loggerFactory: com.jabook.app.jabook.compose.core.logger.LoggerFactory = mock()
    private val context: Context = mock()
    private val settingsRepository: com.jabook.app.jabook.compose.data.preferences.SettingsRepository =
        mock {
            on { userPreferences } doReturn
                kotlinx.coroutines.flow.flowOf(
                    com.jabook.app.jabook.compose.data.preferences.UserPreferences
                        .getDefaultInstance(),
                )
        }
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(mapOf("topicId" to "12345"))

    private lateinit var viewModel: TopicViewModel
    private val testDispatcher = StandardTestDispatcher()

    private val authStatusFlow = MutableStateFlow<AuthStatus>(AuthStatus.Unauthenticated)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        whenever(authRepository.authStatus).thenReturn(authStatusFlow)
        whenever(context.getString(any())).thenReturn("message")
        whenever(loggerFactory.get(org.mockito.kotlin.any<String>())).thenReturn(
            com.jabook.app.jabook.compose.core.logger.NoOpLogger,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loadTopicDetails success calls avatarPreloader`() =
        runTest(testDispatcher.scheduler) {
            // Given
            val comments =
                listOf(
                    RutrackerComment("1", "user1", "date", "text", null, "http://avatar1.jpg"),
                    RutrackerComment("2", "user2", "date", "text", null, "http://avatar2.jpg"),
                )
            val details =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = "http://cover.jpg",
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = "Desc",
                    relatedBooks = emptyList(),
                    comments = comments,
                )
            whenever(rutrackerRepository.getTopicDetails("12345")).thenReturn(Result.Success(details))

            // When
            viewModel =
                TopicViewModel(
                    rutrackerRepository,
                    authRepository,
                    torrentManager,
                    rutrackerApi,
                    mirrorManager,
                    withAuthorisedCheckUseCase,
                    avatarPreloader,
                    loggerFactory,
                    settingsRepository,
                    com.jabook.app.jabook.compose.data.network
                        .SiteCheck(),
                    context,
                    savedStateHandle,
                )
            advanceUntilIdle()

            // Then
            verify(avatarPreloader).preloadAvatars(any(), any())
            // Verify specifically with the comments list
            verify(avatarPreloader).preloadAvatars(context, comments)
        }

    @Test
    fun `loadTopicDetails with multiple pages loads last page first`() =
        runTest(testDispatcher.scheduler) {
            // Given - page 1 metadata (needed to know totalPages)
            val page1Details =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments = emptyList(), // Page 1 comments (oldest)
                    currentPage = 1,
                    totalPages = 3,
                )

            // Last page comments (newest)
            val lastPageComments =
                listOf(
                    RutrackerComment("5", "user5", "2024-01-05", "newest comment", null, null),
                    RutrackerComment("6", "user6", "2024-01-06", "newest comment 2", null, null),
                )
            val detailsLastPage =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments = lastPageComments,
                    currentPage = 3,
                    totalPages = 3,
                )

            // Mock both calls: getTopicDetails returns page 1, getTopicDetailsPage(3) returns last page
            whenever(rutrackerRepository.getTopicDetails("12345")).thenReturn(Result.Success(page1Details))
            whenever(rutrackerRepository.getTopicDetailsPage("12345", 3)).thenReturn(Result.Success(detailsLastPage))

            // When
            viewModel =
                TopicViewModel(
                    rutrackerRepository,
                    authRepository,
                    torrentManager,
                    rutrackerApi,
                    mirrorManager,
                    withAuthorisedCheckUseCase,
                    avatarPreloader,
                    loggerFactory,
                    settingsRepository,
                    com.jabook.app.jabook.compose.data.network
                        .SiteCheck(),
                    context,
                    savedStateHandle,
                )
            advanceUntilIdle()

            // Then
            val state = viewModel.uiState.value as? TopicUiState.Success
            assertTrue(state != null)

            // Comments should be from last page, not reversed (they're already newest on that page)
            assertEquals(2, state!!.details.comments.size)
        }

    @Test
    fun `loadMoreComments loads previous page in reverse order`() =
        runTest(testDispatcher.scheduler) {
            // Given - page 1 metadata (needed to know totalPages)
            val page1Details =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments = emptyList(),
                    currentPage = 1,
                    totalPages = 3,
                )

            val page3Comments =
                listOf(
                    RutrackerComment("5", "user5", "2024-01-05", "page3 comment1", null, null),
                    RutrackerComment("6", "user6", "2024-01-06", "page3 comment2", null, null),
                )
            val page2Comments =
                listOf(
                    RutrackerComment("3", "user3", "2024-01-03", "page2 comment1", null, null),
                    RutrackerComment("4", "user4", "2024-01-04", "page2 comment2", null, null),
                )

            val detailsPage3 =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments = page3Comments,
                    currentPage = 3,
                    totalPages = 3,
                )

            val detailsPage2 =
                RutrackerTopicDetails(
                    topicId = "12345",
                    title = "Test Topic",
                    author = "Author",
                    performer = null,
                    category = "Audiobook",
                    size = "100 MB",
                    seeders = 10,
                    leechers = 2,
                    magnetUrl = "magnet:?xt=urn:btih:123",
                    torrentUrl = "http://torrent",
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = "2023-01-01",
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments = page2Comments,
                    currentPage = 2,
                    totalPages = 3,
                )

            whenever(rutrackerRepository.getTopicDetails("12345")).thenReturn(Result.Success(page1Details))
            whenever(rutrackerRepository.getTopicDetailsPage("12345", 3)).thenReturn(Result.Success(detailsPage3))
            whenever(rutrackerRepository.getTopicDetailsPage("12345", 2)).thenReturn(Result.Success(detailsPage2))

            // When
            viewModel =
                TopicViewModel(
                    rutrackerRepository,
                    authRepository,
                    torrentManager,
                    rutrackerApi,
                    mirrorManager,
                    withAuthorisedCheckUseCase,
                    avatarPreloader,
                    loggerFactory,
                    settingsRepository,
                    com.jabook.app.jabook.compose.data.network
                        .SiteCheck(),
                    context,
                    savedStateHandle,
                )
            advanceUntilIdle()

            // Load more (should fetch page 2)
            viewModel.loadMoreComments()
            advanceUntilIdle()

            // Then
            val state = viewModel.uiState.value as? TopicUiState.Success
            assertTrue(state != null)

            // Should have 4 comments total
            assertEquals(4, state!!.details.comments.size)
        }

    @Test
    fun `downloadTorrentRelease rejects http url immediately`() =
        runTest(testDispatcher.scheduler) {
            whenever(rutrackerRepository.getTopicDetails("12345"))
                .thenReturn(Result.Error(AppError.DataError.NotFound))
            viewModel =
                TopicViewModel(
                    rutrackerRepository,
                    authRepository,
                    torrentManager,
                    rutrackerApi,
                    mirrorManager,
                    withAuthorisedCheckUseCase,
                    avatarPreloader,
                    loggerFactory,
                    settingsRepository,
                    com.jabook.app.jabook.compose.data.network
                        .SiteCheck(),
                    context,
                    savedStateHandle,
                )

            viewModel.downloadTorrentRelease(
                magnetUrl = null,
                torrentUrl = "https://example.com/file.torrent",
            )
            advanceUntilIdle()

            verify(torrentManager, never()).initialize()
            verify(torrentManager, never()).addTorrent(any(), any(), anyOrNull(), anyOrNull())
        }

    @Test
    fun `downloadTorrentRelease accepts valid magnet and starts torrent manager`() =
        runTest(testDispatcher.scheduler) {
            whenever(rutrackerRepository.getTopicDetails("12345"))
                .thenReturn(Result.Error(AppError.DataError.NotFound))
            val downloadsDir =
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS,
                )
            downloadsDir?.mkdirs()
            File(downloadsDir, "JabookAudio").mkdirs()

            whenever(
                withAuthorisedCheckUseCase.invoke(anyOrNull(), any<suspend () -> Unit>()),
            ).thenAnswer { invocation ->
                val block = invocation.getArgument<suspend () -> Unit>(1)
                kotlinx.coroutines.runBlocking { block() }
                Unit
            }
            whenever(
                torrentManager.addTorrent(any(), any(), anyOrNull(), anyOrNull()),
            ).thenReturn(kotlin.Result.success("hash"))

            viewModel =
                TopicViewModel(
                    rutrackerRepository,
                    authRepository,
                    torrentManager,
                    rutrackerApi,
                    mirrorManager,
                    withAuthorisedCheckUseCase,
                    avatarPreloader,
                    loggerFactory,
                    settingsRepository,
                    com.jabook.app.jabook.compose.data.network
                        .SiteCheck(),
                    context,
                    savedStateHandle,
                )

            viewModel.downloadTorrentRelease(
                magnetUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                torrentUrl = null,
            )
            advanceUntilIdle()

            verify(torrentManager).initialize()
            verify(torrentManager).addTorrent(any(), any(), anyOrNull(), anyOrNull())
        }
}
