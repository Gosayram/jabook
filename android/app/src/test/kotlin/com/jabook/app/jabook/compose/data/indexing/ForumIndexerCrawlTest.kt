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

package com.jabook.app.jabook.compose.data.indexing

import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.network.MirrorManager
import com.jabook.app.jabook.compose.data.network.RutrackerRequestGate
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.remote.model.SearchResult
import com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser
import com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository
import com.jabook.app.jabook.compose.domain.model.AuthStatus
import com.jabook.app.jabook.compose.domain.model.CaptchaData
import com.jabook.app.jabook.compose.domain.model.UserCredentials
import com.jabook.app.jabook.compose.domain.repository.AuthRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import retrofit2.Response
import java.util.Collections

/**
 * Crawl-loop regressions: resume page after a mid-run re-login, and failures
 * that must not be reported as a successfully indexed forum.
 */
class ForumIndexerCrawlTest {
    private val requestedStarts: MutableList<Int> = Collections.synchronizedList(mutableListOf())

    @Test
    fun `re-login resumes the crawl at the page that hit the auth wall`() =
        runBlocking {
            var authWallShown = false
            val indexer =
                newIndexer { start ->
                    when {
                        // Fresh phase page 1: session dies once.
                        start == TOPICS_PER_PAGE && !authWallShown -> {
                            authWallShown = true
                            page(AUTH_WALL)
                        }
                        start < 2 * TOPICS_PER_PAGE -> page("topic-$start")
                        else -> page(END_OF_LISTING)
                    }
                }

            indexer.indexForums("42")

            // Before the fix the retry restarted at the phase's first page (0).
            assertEquals(listOf(0, TOPICS_PER_PAGE, TOPICS_PER_PAGE), requestedStarts.take(3))
        }

    @Test
    fun `server error is reported as a failed forum, not as indexed`() =
        runBlocking {
            val indexer = newIndexer { Response.error(500, "boom".toResponseBody()) }

            // With every forum failed the run now reports failure instead of success.
            val error = runCatching { indexer.indexForums("42") }.exceptionOrNull()

            assertTrue("expected run failure, got $error", error is IllegalStateException)
            val status = indexer.forumStatuses.value.single()
            assertEquals(ForumState.FAILED, status.state)
        }

    private fun newIndexer(respond: (start: Int) -> Response<okhttp3.ResponseBody>): ForumIndexer {
        val api = mock<RutrackerApi>()
        val parser = mock<RutrackerParser>()
        runBlocking {
            whenever(api.getForumPage(any(), any())).thenAnswer {
                val start = it.getArgument<Int>(1)
                requestedStarts += start
                respond(start)
            }
        }
        whenever(parser.decodeBytes(any(), anyOrNull())).thenAnswer { String(it.getArgument<ByteArray>(0)) }
        whenever(parser.parseForumPageFromBytes(any(), anyOrNull(), any())).thenAnswer {
            val body = String(it.getArgument<ByteArray>(0))
            val topics = if (body.startsWith("topic-")) listOf(topic(body)) else emptyList()
            RutrackerParser.ForumPageResult(topics = topics, hasMorePages = topics.isNotEmpty())
        }
        val preferences = mock<UserPreferencesRepository>()
        runBlocking { whenever(preferences.getIndexingPageCursors()).thenReturn(emptyMap()) }
        val forumCatalog = mock<ForumCatalog>()
        runBlocking { whenever(forumCatalog.namesById()).thenReturn(mapOf("42" to "Forum")) }
        val dao = mock<OfflineSearchDao>()
        runBlocking {
            whenever(dao.getMaxIndexVersion()).thenReturn(0)
            whenever(dao.getTopicCount()).thenReturn(0)
        }
        return ForumIndexer(
            api = api,
            parser = parser,
            offlineSearchDao = dao,
            mirrorManager = mock<MirrorManager>(),
            forumCatalog = forumCatalog,
            userPreferencesRepository = preferences,
            authRepository = ReloginSucceeds,
            loggerFactory = NoOpLoggerFactory,
            requestGate = RutrackerRequestGate(),
        )
    }

    private fun page(body: String): Response<okhttp3.ResponseBody> = Response.success(body.toResponseBody())

    private fun topic(id: String) =
        SearchResult(
            topicId = id,
            title = "Book",
            author = "Author",
            category = "Audiobooks",
            size = "1 GB",
            seeders = 1,
            leechers = 0,
            magnetUrl = null,
            torrentUrl = "dl.php?t=$id",
        )

    /** Only the members the indexer uses are meaningful. */
    private object ReloginSucceeds : AuthRepository {
        override val authStatus: Flow<AuthStatus> = emptyFlow()

        override suspend fun login(credentials: UserCredentials): Result<Boolean> = Result.success(true)

        override suspend fun loginWithCaptcha(
            credentials: UserCredentials,
            captchaCode: String,
            captchaData: CaptchaData,
        ): Result<Boolean> = Result.success(true)

        override suspend fun logout() = Unit

        override suspend fun clearSession() = Unit

        override suspend fun isLoggedIn(): Boolean = true

        override suspend fun saveCredentials(credentials: UserCredentials) = Unit

        override suspend fun getStoredCredentials(): UserCredentials = UserCredentials("user", "pass")

        override suspend fun syncCookiesFromWebView(url: String?) = Unit

        override suspend fun syncCookiesToWebView() = Unit

        override suspend fun syncCookiesToWebView(url: String) = Unit

        override suspend fun clearStoredCredentials() = Unit
    }

    private companion object {
        const val TOPICS_PER_PAGE = 50
        const val AUTH_WALL = "<html>Войдите в систему</html>"
        const val END_OF_LISTING = "<html>no topics</html>"
    }
}
