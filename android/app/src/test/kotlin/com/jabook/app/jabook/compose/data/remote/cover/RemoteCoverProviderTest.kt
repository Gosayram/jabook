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

package com.jabook.app.jabook.compose.data.remote.cover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class RemoteCoverProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: RemoteCoverProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/").toString()
        // Provider upgrades http thumbnails to https; in tests we serve plain http,
        // so bounce https requests for the local mock host back to http.
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    if (request.url.isHttps && request.url.host == server.hostName) {
                        chain.proceed(
                            request
                                .newBuilder()
                                .url(
                                    request.url
                                        .newBuilder()
                                        .scheme("http")
                                        .build(),
                                ).build(),
                        )
                    } else {
                        chain.proceed(request)
                    }
                }.build()
        provider =
            RemoteCoverProvider(
                client,
                NoopLoggerFactory,
                olBaseUrl = base,
                googleBaseUrl = base,
                olCoverBaseUrl = base,
                authorTodayBaseUrl = server.url("/search").toString(),
                // Most tests script the first three sources; iTunes has its own tests below.
                itunesBaseUrl = null,
                knigavuheBaseUrl = null,
            )
    }

    private fun providerWithItunes() =
        RemoteCoverProvider(
            OkHttpClient(),
            NoopLoggerFactory,
            olBaseUrl = server.url("/").toString(),
            googleBaseUrl = server.url("/").toString(),
            olCoverBaseUrl = server.url("/").toString(),
            authorTodayBaseUrl = server.url("/search").toString(),
            itunesBaseUrl = server.url("/").toString(),
            knigavuheBaseUrl = null,
        )

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `openlibrary hit returns covers url`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(jsonBody("""{"docs":[{"cover_i":12345,"title":"Война и мир","author_name":["Лев Толстой"]}]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/12345-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
            assertEquals(4, server.requestCount)
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes", "/b/id/12345-L.jpg"),
                recordedPaths(4),
            )
        }

    @Test
    fun `openlibrary miss falls back to google and upgrades http thumbnail to https`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(jsonBody("""{"docs":[{"title":"Другая книга","author_name":["Ктото Другой"]}]}"""))
            val thumbnailUrl = server.url("/content?id=x").toString()
            server.enqueue(
                jsonBody(
                    """{"items":[{"volumeInfo":{"title":"Мастер и Маргарита","authors":["Булгаков"],""" +
                        """"imageLinks":{"thumbnail":"$thumbnailUrl"}}}]}""",
                ),
            )
            server.enqueue(portraitImage())

            assertEquals(
                thumbnailUrl.replace("http://", "https://"),
                provider.lookup("Мастер и Маргарита", "Булгаков"),
            )
            assertEquals(4, server.requestCount)
        }

    @Test
    fun `both sources miss returns null`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(jsonBody("""{"docs":[]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))

            assertNull(provider.lookup("Незнакомая книга", "Незнакомый Автор"))
        }

    @Test
    fun `a 429 pauses that host for the Retry-After window instead of asking again`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "60"))
            server.enqueue(atEmpty())

            assertNull(provider.lookup("Война и мир", "Лев Толстой"))
            assertNull(provider.lookup("Мастер и Маргарита", "Булгаков"))

            // First lookup: author.today + the rate-limited OpenLibrary call; Google Books (same host) is skipped.
            // Second lookup: only author.today, which does not go through the paused JSON/HTML sources.
            assertEquals(listOf("/search", "/search.json", "/search"), recordedPaths(3))
            assertEquals(3, server.requestCount)
        }

    @Test
    fun `network errors never throw and return null`() =
        runBlocking {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

            assertNull(provider.lookup("Война и мир", "Лев Толстой"))
        }

    @Test
    fun `http error responses are treated as a miss`() =
        runBlocking {
            server.enqueue(MockResponse().setResponseCode(500))
            server.enqueue(MockResponse().setResponseCode(500))
            server.enqueue(MockResponse().setResponseCode(404))

            assertNull(provider.lookup("Война и мир", "Лев Толстой"))
        }

    @Test
    fun `inaccurate candidate is skipped in favour of the next one`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(
                jsonBody(
                    """{"docs":[""" +
                        """{"cover_i":1,"title":"Совершенно другое произведение","author_name":["Ктото"]},""" +
                        """{"cover_i":2,"title":"Война и мир (роман)","author_name":["Толстой"]}]}""",
                ),
            )
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/2-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes", "/b/id/2-L.jpg"),
                recordedPaths(4),
            )
        }

    @Test
    fun `higher scored candidate image is fetched first`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(
                jsonBody(
                    """{"docs":[""" +
                        """{"cover_i":1,"title":"Война и мир (роман)","author_name":["Толстой"]},""" +
                        """{"cover_i":2,"title":"Война и мир","author_name":["Лев Толстой"]}]}""",
                ),
            )
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/2-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
            // Exact match (score 1.0) outranks the partial one: only its image is fetched.
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes", "/b/id/2-L.jpg"),
                recordedPaths(4),
            )
            assertEquals(4, server.requestCount)
        }

    @Test
    fun `tiny placeholder image falls through to the next candidate`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(
                jsonBody(
                    """{"docs":[""" +
                        """{"cover_i":1,"title":"Война и мир","author_name":["Лев Толстой"]},""" +
                        """{"cover_i":2,"title":"Война и мир (роман)","author_name":["Толстой"]}]}""",
                ),
            )
            server.enqueue(jsonBody("""{"items":[]}"""))
            // 1x1 tracking gif: plausible-looking candidate, useless image.
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "image/gif")
                    .setBody(
                        okio.Buffer().write(
                            Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"),
                        ),
                    ),
            )
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/2-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes", "/b/id/1-L.jpg", "/b/id/2-L.jpg"),
                recordedPaths(5),
            )
        }

    @Test
    fun `image download budget is capped at three`() =
        runBlocking {
            server.enqueue(atEmpty())
            val docs = (1..4).joinToString(",") { """{"cover_i":$it,"title":"Война и мир","author_name":["Лев Толстой"]}""" }
            server.enqueue(jsonBody("""{"docs":[$docs]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            repeat(3) {
                server.enqueue(MockResponse().setBody(okio.Buffer().write(Random(1).nextBytes(4096))))
            }

            assertNull(provider.lookup("Война и мир", "Лев Толстой"))
            // 3 metadata GETs + 3 image GETs; the 4th candidate is never fetched.
            assertEquals(6, server.requestCount)
            assertEquals(
                listOf(
                    "/search",
                    "/search.json",
                    "/books/v1/volumes",
                    "/b/id/1-L.jpg",
                    "/b/id/2-L.jpg",
                    "/b/id/3-L.jpg",
                ),
                recordedPaths(6),
            )
        }

    @Test
    fun `author today candidate outranks google when scored higher`() =
        runBlocking {
            val coverUrl = server.url("/cm/cover.jpg?width=153&height=200&rmode=max").toString()
            server.enqueue(atPage(atCard(coverUrl, "Война и мир", "Лев Толстой")))
            server.enqueue(jsonBody("""{"docs":[]}"""))
            // Google's partial match (tom-marker title) scores below the exact AT hit.
            server.enqueue(
                jsonBody(
                    """{"items":[{"volumeInfo":{"title":"Война и мир (роман)","authors":["Толстой"],""" +
                        """"imageLinks":{"thumbnail":"${server.url("/g/thumb.jpg")}"}}}]}""",
                ),
            )
            server.enqueue(portraitImage())

            assertEquals(coverUrl, provider.lookup("Война и мир", "Лев Толстой"))
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes", "/cm/cover.jpg"),
                recordedPaths(4),
            )
        }

    @Test
    fun `malformed author today page falls through to openlibrary`() =
        runBlocking {
            server.enqueue(htmlBody("<div><p>broken markup & <img>"))
            server.enqueue(jsonBody("""{"docs":[{"cover_i":12345,"title":"Война и мир","author_name":["Лев Толстой"]}]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/12345-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
        }

    @Test
    fun `author today candidate with junk title is rejected by policy`() =
        runBlocking {
            server.enqueue(atPage(atCard(server.url("/cm/other.jpg").toString(), "Совершенно другое произведение", "Ктото СовсемДругой")))
            server.enqueue(jsonBody("""{"docs":[]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))

            assertNull(provider.lookup("Война и мир", "Лев Толстой"))
            assertEquals(
                listOf("/search", "/search.json", "/books/v1/volumes"),
                recordedPaths(3),
            )
        }

    @Test
    fun `author today network error falls through silently`() =
        runBlocking {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            server.enqueue(jsonBody("""{"docs":[{"cover_i":12345,"title":"Война и мир","author_name":["Лев Толстой"]}]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/b/id/12345-L.jpg").toString(),
                provider.lookup("Война и мир", "Лев Толстой"),
            )
            // 1 failed AT search + OL search + Google search + image.
            assertEquals(4, server.requestCount)
        }

    /** Drains [count] recorded requests in order, query strings stripped. */
    private fun recordedPaths(count: Int): List<String> =
        List(count) {
            server
                .takeRequest()
                .path
                .orEmpty()
                .substringBefore('?')
        }

    private fun jsonBody(body: String): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun htmlBody(body: String): MockResponse = MockResponse().setHeader("Content-Type", "text/html").setBody(body)

    /** Author.Today result card snippet mirroring the live page shape (img + work anchor + author). */
    private fun atCard(
        coverUrl: String,
        title: String,
        author: String,
    ): String =
        """<div class="search-result">""" +
            """<a href="/work/12345"><img data-src="$coverUrl"></a>""" +
            """<h4><a href="/work/12345">$title</a></h4>""" +
            """<div class="book-author">$author</div>""" +
            """</div>"""

    private fun atPage(vararg cards: String): MockResponse = htmlBody("<html><body>${cards.joinToString("")}</body></html>")

    private fun atEmpty(): MockResponse = atPage()

    private fun portraitImage(): MockResponse =
        MockResponse().setHeader("Content-Type", "image/jpeg").setBody(okio.Buffer().write(portraitJpeg()))

    private fun portraitJpeg(
        width: Int = 200,
        height: Int = 300,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.DKGRAY)
        // Scatter noise so the payload clears the minimum-byte threshold.
        val random = Random(7)
        repeat(width * height / 8) {
            bitmap.setPixel(
                random.nextInt(width),
                random.nextInt(height),
                Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)),
            )
        }
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
        bitmap.recycle()
        return output.toByteArray()
    }

    internal object NoopLoggerFactory : com.jabook.app.jabook.compose.core.logger.LoggerFactory {
        override fun get(tag: String): com.jabook.app.jabook.compose.core.logger.Logger = NoopLogger

        override fun get(clazz: kotlin.reflect.KClass<*>): com.jabook.app.jabook.compose.core.logger.Logger = NoopLogger
    }

    private object NoopLogger : com.jabook.app.jabook.compose.core.logger.Logger {
        override fun d(message: () -> String) = Unit

        override fun d(
            message: () -> String,
            throwable: Throwable?,
        ) = Unit

        override fun d(
            throwable: Throwable?,
            message: () -> String,
        ) = Unit

        override fun e(message: () -> String) = Unit

        override fun e(
            message: () -> String,
            throwable: Throwable?,
        ) = Unit

        override fun e(
            throwable: Throwable?,
            message: () -> String,
        ) = Unit

        override fun i(message: () -> String) = Unit

        override fun i(
            message: () -> String,
            throwable: Throwable?,
        ) = Unit

        override fun i(
            throwable: Throwable?,
            message: () -> String,
        ) = Unit

        override fun w(message: () -> String) = Unit

        override fun w(
            message: () -> String,
            throwable: Throwable?,
        ) = Unit

        override fun w(
            throwable: Throwable?,
            message: () -> String,
        ) = Unit

        override fun v(message: () -> String) = Unit

        override fun v(
            message: () -> String,
            throwable: Throwable?,
        ) = Unit

        override fun v(
            throwable: Throwable?,
            message: () -> String,
        ) = Unit
    }

    @Test
    fun `itunes audiobook art is requested at 600px`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(jsonBody("""{"docs":[]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            val art = server.url("/image/thumb/Music126/v4/ab/source/100x100bb.jpg").toString()
            server.enqueue(
                jsonBody("""{"results":[{"collectionName":"Война и мир","artistName":"Лев Толстой","artworkUrl100":"$art"}]}"""),
            )
            server.enqueue(portraitImage())

            assertEquals(
                server.url("/image/thumb/Music126/v4/ab/source/600x600bb.jpg").toString(),
                providerWithItunes().lookup("Война и мир", "Лев Толстой"),
            )
            val itunesRequest = recordedPaths(4)[3]
            assertEquals("/search", itunesRequest)
        }

    @Test
    fun `itunes result for another book is ignored`() =
        runBlocking {
            server.enqueue(atEmpty())
            server.enqueue(jsonBody("""{"docs":[]}"""))
            server.enqueue(jsonBody("""{"items":[]}"""))
            server.enqueue(
                jsonBody(
                    """{"results":[{"collectionName":"Совсем другая книга","artistName":"Кто-то","artworkUrl100":"https://x/100x100bb.jpg"}]}""",
                ),
            )

            assertEquals(null, providerWithItunes().lookup("Война и мир", "Лев Толстой"))
        }

    @Test
    fun `itunes artwork size segment is rewritten`() {
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/a/b/source/600x600bb.jpg",
            itunesArtworkAt600("https://is1-ssl.mzstatic.com/image/thumb/a/b/source/100x100bb.jpg"),
        )
    }

    @Test
    fun `knigavuhe search items give cover, title and author`() {
        val html =
            """<div class="bookitem"><a class="bookitem_cover" href="/book/metro-2033/">
            <img class="bookitem_cover_img" src="/1/covers/1/1-1.jpg?v=2" alt="Метро 2033" /></a>
            <span class="bookitem_author"><a href="/author/g/">Дмитрий Глуховский</a></span></div>
            <div class="bookitem"><a class="bookitem_cover" href="/book/x/"></a></div>"""
        assertEquals(
            listOf(Triple("https://knigavuhe.org/1/covers/1/1.jpg?v=2", "Метро 2033", "Дмитрий Глуховский")),
            parseKnigavuhe(html, "https://knigavuhe.org/search/?q=x"),
        )
        val mobile =
            """<span class="bookitem" id="book1"><a class="bookitem_cover" href="/book/m/">
            <img class="bookitem_cover_img" src="https://s5.knigavuhe.org/1/covers/1/2-1.jpg" alt="img" /></a>
            <span class="bookitem_right"><div class="bookitem_name"><a href="/book/m/" class="bookitem_name"> <span>Метро</span> 2034</a></div>
            <div class="bookitem_meta_block"><a href="/author/g/">Дмитрий Глуховский</a></div>
            <div class="bookitem_meta_block"><a href="/reader/v/">Вячеслав Герасимов</a></div></span></span>"""
        assertEquals(
            listOf(Triple("https://s5.knigavuhe.org/1/covers/1/2.jpg", "Метро 2034", "Дмитрий Глуховский")),
            parseKnigavuhe(mobile, "https://m.knigavuhe.org/search/?q=x"),
        )
    }
}
