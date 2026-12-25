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

package com.jabook.app.jabook.compose.data.repository

import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.network.ConnectivityAwareRequestScheduler
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.remote.model.Comment
import com.jabook.app.jabook.compose.data.remote.model.TopicDetails
import com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser
import com.jabook.app.jabook.compose.domain.model.AppError
import com.jabook.app.jabook.compose.domain.model.Result
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RutrackerRepositoryTest {
    private val api: RutrackerApi = mock()
    private val parser: RutrackerParser = mock()
    private val offlineSearchDao: OfflineSearchDao = mock()
    private val connectivityScheduler: ConnectivityAwareRequestScheduler = mock()
    private val remoteCoverProvider: com.jabook.app.jabook.compose.data.remote.cover.RemoteCoverProvider = mock()

    private lateinit var repository: RutrackerRepositoryImpl

    @Before
    fun setup() {
        repository =
            RutrackerRepositoryImpl(
                api,
                parser,
                offlineSearchDao,
                connectivityScheduler,
                NoOpLoggerFactory,
                remoteCoverProvider,
                mock<com.jabook.app.jabook.compose.data.remote.cover.CoverCatalog>(),
                com.jabook.app.jabook.compose.data.network
                    .SiteCheck(),
            )
        runTest {
            whenever(connectivityScheduler.awaitOnline(any(), any())).thenReturn(true)
        }
    }

    @Test
    fun `getTopicDetailsPage returns success for page 2 with comments only`() =
        runTest {
            // Arrange
            val topicId = "123"
            val page = 2
            val html = "<html>...</html>"
            val responseBody = html.toByteArray(charset("windows-1251")).toResponseBody(null)
            val response = retrofit2.Response.success(responseBody)

            whenever(api.getTopicDetailsAtPage(topicId, 30)).thenReturn(response)

            // Mock parser to return a TopicDetails that is invalid for page 1 (no torrent) but has comments
            val mockDetails =
                TopicDetails(
                    topicId = topicId,
                    title = "Test Title",
                    category = "Books",
                    seeders = 0,
                    leechers = 0,
                    torrentUrl = "", // Empty for page > 1
                    magnetUrl = null,
                    size = "",
                    author = null,
                    performer = null,
                    coverUrl = null,
                    genres = emptyList(),
                    addedDate = null,
                    duration = null,
                    bitrate = null,
                    audioCodec = null,
                    description = null,
                    relatedBooks = emptyList(),
                    comments =
                        listOf(
                            Comment("1", "User", "Date", "Text"),
                        ),
                )
            whenever(parser.parseTopicDetails(any(), any())).thenReturn(mockDetails)

            // Act
            val result = repository.getTopicDetailsPage(topicId, page)

            // Assert
            assertTrue(result is Result.Success)
            val data = (result as Result.Success).data
            assertEquals("Test Title", data.title)
            assertEquals(1, data.comments.size)
        }

    @Test
    fun `getTopicDetailsPage returns NoConnection when scheduler timeout happens`() =
        runTest {
            whenever(connectivityScheduler.awaitOnline(any(), any())).thenReturn(false)

            val result = repository.getTopicDetailsPage(topicId = "123", page = 1)

            assertTrue(result is Result.Error)
            assertTrue((result as Result.Error).error is AppError.NetworkError.NoConnection)
            verify(api, never()).getTopicDetailsAtPage(any(), any())
        }

    @Test
    fun `cover falls back to public lookup when the topic page is blocked`() =
        runTest {
            whenever(api.getTopicDetails("7")).thenReturn(
                retrofit2.Response.error(403, "Just a moment...".toResponseBody(null)),
            )
            whenever(offlineSearchDao.getTopicById("7")).thenReturn(
                com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity(
                    topicId = "7",
                    title = "Атаманов Михаил - Стратег из ниоткуда [Иван Чабан, 2026, MP3]",
                    author = "Атаманов Михаил",
                    category = "Аудиокниги",
                    size = "1 MB",
                    seeders = 1,
                    leechers = 0,
                    timestamp = 0L,
                ),
            )
            whenever(
                remoteCoverProvider.lookup(eq("Стратег из ниоткуда"), eq("Атаманов Михаил"), anyOrNull()),
            ).thenReturn("https://c/1.jpg")

            val result = repository.fetchAndSaveCover("7")

            assertEquals("https://c/1.jpg", (result as Result.Success).data)
            verify(offlineSearchDao).updateCoverUrl("7", "https://c/1.jpg")
        }

    @Test
    fun `a topic page skipped during the refusal pause is retryable, not no-cover`() =
        runTest {
            whenever(api.getTopicDetails("8")).thenReturn(
                retrofit2.Response.error(403, "Just a moment...".toResponseBody(null)),
            )
            whenever(offlineSearchDao.getTopicById("8")).thenReturn(
                com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity(
                    topicId = "8",
                    title = "Автор - Книга [Чтец, 2026, MP3]",
                    author = "Автор",
                    category = "Аудиокниги",
                    size = "1 MB",
                    seeders = 1,
                    leechers = 0,
                    timestamp = 0L,
                ),
            )

            // First call: the page answered 403, nothing else had a cover.
            assertTrue(repository.fetchAndSaveCover("8") is Result.Success)
            // Within the pause the page is skipped: an error the cover loader retries later, not "no cover".
            val skipped = repository.fetchAndSaveCover("8")
            assertTrue(skipped is Result.Error)
            assertEquals(403, ((skipped as Result.Error).error as AppError.NetworkError.HttpError).code)
            verify(api, times(1)).getTopicDetails("8")
        }
}
