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

import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

/**
 * Silent cover lookup: the local public catalog first, then public sources (Author.Today, OpenLibrary,
 * Google Books, iTunes audiobooks). Only documented public APIs: scraping a search
 * engine (e.g. DuckDuckGo images) hits its anti-bot challenge and its terms.
 *
 * Three metadata GETs max per lookup (one search page per source); candidates
 * from all sources are scored by [CoverMatchPolicy], ranked, and the top ones
 * are downloaded and validated by [CoverImageValidator] (at most
 * [MAX_IMAGE_DOWNLOADS] image GETs). Network failures never throw — callers
 * get null and the book stays without a cover.
 */
public class RemoteCoverProvider(
    private val client: OkHttpClient,
    loggerFactory: LoggerFactory,
    olBaseUrl: String = OPENLIBRARY_BASE,
    googleBaseUrl: String = GOOGLE_BOOKS_BASE,
    olCoverBaseUrl: String = OPENLIBRARY_COVER_BASE,
    authorTodayBaseUrl: String = AuthorTodayCoverSource.SEARCH_URL_BASE,
    /** iTunes Search (audiobooks: narrated editions, square art); null disables the source. */
    itunesBaseUrl: String? = ITUNES_BASE,
    /** knigavuhe.org (Russian audiobooks); null disables the source. */
    knigavuheBaseUrl: String? = KNIGAVUHE_BASE,
    /** The local public cover catalog ([CoverCatalog]): tried first, no request to any site. */
    private val catalogLookup: (suspend (title: String, author: String, narrator: String?) -> String?)? = null,
) {
    private val knigavuheSearchUrl = knigavuheBaseUrl?.trimEnd('/')?.plus("/search/?q=")
    private val logger = loggerFactory.get(TAG)
    private val json = Json { ignoreUnknownKeys = true }

    /** Host -> epoch millis until which it asked us (HTTP 429) to stop sending lookups. */
    private val rateLimitedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val openLibraryUrl = olBaseUrl.trimEnd('/') + "/search.json"
    private val googleBooksUrl = googleBaseUrl.trimEnd('/') + "/books/v1/volumes"
    private val openLibraryCoverUrl = olCoverBaseUrl.trimEnd('/')
    private val itunesSearchUrl = itunesBaseUrl?.trimEnd('/')?.plus("/search")
    private val authorToday =
        AuthorTodayCoverSource(client, loggerFactory, searchUrlBase = authorTodayBaseUrl)

    /**
     * Look up a cover URL for the given title/author.
     *
     * @return direct image URL (validated at byte level), or null when nothing matched accurately.
     */
    public suspend fun lookup(
        title: String,
        author: String,
        /** Known narrator (RuTracker performer): picks the matching edition in the catalog. */
        narrator: String? = null,
    ): String? =
        withContext(Dispatchers.IO) {
            catalogLookup?.let { catalog ->
                runCatching { catalog(title, author, narrator) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                    ?.let { return@withContext it }
            }
            // An audiobook edition from knigavuhe is the best match and one GET: skip the other four sources when it has one.
            firstPlausible(collectKnigavuhe(title, author))?.let { return@withContext it }
            val candidates =
                buildList {
                    addAll(collectAuthorToday(title, author))
                    addAll(collectOpenLibrary(title, author))
                    addAll(collectGoogleBooks(title, author))
                    addAll(collectItunesAudiobooks(title, author))
                }
            firstPlausible(candidates) ?: run {
                logger.d { "No plausible cover for \"$title\"" }
                null
            }
        }

    private fun firstPlausible(candidates: List<Pair<String, Float>>): String? =
        candidates
            .sortedByDescending { it.second }
            .take(MAX_IMAGE_DOWNLOADS)
            .firstOrNull { (url, _) -> fetchImageBytes(url)?.let(CoverImageValidator::isPlausibleCover) == true }
            ?.first

    /**
     * knigavuhe.org search (robots allow /search/): Russian audiobook editions with their own covers,
     * the best source for RuTracker titles. Audiobook art gets a small bonus over print editions.
     */
    private fun collectKnigavuhe(
        title: String,
        author: String,
    ): List<Pair<String, Float>> {
        val searchUrl = knigavuheSearchUrl ?: return emptyList()
        val url = searchUrl + URLEncoder.encode("$title $author".trim(), "UTF-8")
        val html = fetchText(url) ?: return emptyList()
        return parseKnigavuhe(html, url).mapNotNull { (cover, resultTitle, resultAuthor) ->
            val score = CoverMatchPolicy.score(resultTitle, listOfNotNull(resultAuthor.takeIf(String::isNotBlank)), title, author)
            if (score > 0f) cover to score + AUDIOBOOK_SOURCE_BONUS else null
        }
    }

    private fun fetchText(url: String): String? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        if (System.currentTimeMillis() < (rateLimitedUntil[host] ?: 0L)) return null
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.code == HTTP_TOO_MANY_REQUESTS) {
                    // Honour the rate limit: no more lookups to this host until it says so (or a default pause).
                    val waitSec = response.header("Retry-After")?.trim()?.toLongOrNull() ?: DEFAULT_RATE_LIMIT_PAUSE_SEC
                    rateLimitedUntil[host] = System.currentTimeMillis() + waitSec.coerceIn(1, MAX_RATE_LIMIT_PAUSE_SEC) * 1000
                    logger.w { "Cover source $host rate-limited us; pausing it for ${waitSec}s" }
                    null
                } else if (response.isSuccessful) {
                    RutrackerParser.readCappedBody(response.body).decodeToString()
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            logger.w({ "Cover lookup request failed: $url" }, e)
            null
        }
    }

    /** @return (image url, match score) pairs, highest evidence last — callers sort. */
    private fun collectAuthorToday(
        title: String,
        author: String,
    ): List<Pair<String, Float>> =
        authorToday
            .findCandidates(title, author)
            .mapNotNull { candidate ->
                val score =
                    CoverMatchPolicy.score(
                        candidate.resultTitle,
                        listOfNotNull(candidate.resultAuthor.takeIf(String::isNotBlank)),
                        title,
                        author,
                    )
                if (score > 0f) candidate.url to score else null
            }

    /** @return (image url, match score) pairs, highest evidence last — callers sort. */
    private fun collectOpenLibrary(
        title: String,
        author: String,
    ): List<Pair<String, Float>> {
        val query = "title:${escape(title)} author:${escape(author)}"
        val url =
            "$openLibraryUrl?q=${URLEncoder.encode(query, "UTF-8")}" +
                "&fields=cover_i,title,author_name&limit=3"
        val root = fetchJson(url) ?: return emptyList()
        val docs = root.jsonObject["docs"]?.jsonArray ?: return emptyList()
        val candidates = mutableListOf<Pair<String, Float>>()
        for (doc in docs) {
            val obj = doc.jsonObject
            val coverId = obj["cover_i"]?.jsonPrimitive?.longOrNull ?: continue
            val candidateTitle = obj["title"]?.jsonPrimitive?.content
            val candidateAuthors =
                obj["author_name"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
            val match =
                CoverMatchPolicy.score(candidateTitle, candidateAuthors, title, author)
            if (match > 0f) candidates.add("$openLibraryCoverUrl/b/id/$coverId-L.jpg" to match)
        }
        return candidates
    }

    /**
     * iTunes Search for audiobooks: the audio edition's square art, often the exact cover of
     * the narrated release. `artworkUrl100` is resized to 600px by its path segment.
     */
    private fun collectItunesAudiobooks(
        title: String,
        author: String,
    ): List<Pair<String, Float>> {
        val searchUrl = itunesSearchUrl ?: return emptyList()
        val url =
            "$searchUrl?term=${URLEncoder.encode("$title $author", "UTF-8")}" +
                "&media=audiobook&limit=5&country=US"
        val root = fetchJson(url) ?: return emptyList()
        val results = root.jsonObject["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { item ->
            val obj = item.jsonObject
            val artwork = obj["artworkUrl100"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val match =
                CoverMatchPolicy.score(
                    obj["collectionName"]?.jsonPrimitive?.content,
                    listOfNotNull(obj["artistName"]?.jsonPrimitive?.content),
                    title,
                    author,
                )
            if (match > 0f) itunesArtworkAt600(artwork) to match else null
        }
    }

    private fun collectGoogleBooks(
        title: String,
        author: String,
    ): List<Pair<String, Float>> {
        val query = "intitle:${escape(title)} inauthor:${escape(author)}"
        val url =
            "$googleBooksUrl?q=${URLEncoder.encode(query, "UTF-8")}" +
                "&maxResults=5&printType=books"
        val root = fetchJson(url) ?: return emptyList()
        val items = root.jsonObject["items"]?.jsonArray ?: return emptyList()
        val candidates = mutableListOf<Pair<String, Float>>()
        for (item in items) {
            val volumeInfo = item.jsonObject["volumeInfo"]?.jsonObject ?: continue
            val candidateTitle = volumeInfo["title"]?.jsonPrimitive?.content
            val candidateAuthors =
                volumeInfo["authors"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
            val match =
                CoverMatchPolicy.score(candidateTitle, candidateAuthors, title, author)
            if (match <= 0f) continue
            val thumbnail =
                volumeInfo["imageLinks"]
                    ?.jsonObject
                    ?.get("thumbnail")
                    ?.jsonPrimitive
                    ?.content
            if (!thumbnail.isNullOrBlank()) {
                candidates.add(thumbnail.replace("http://", "https://") to match)
            }
        }
        return candidates
    }

    private fun fetchJson(url: String): kotlinx.serialization.json.JsonElement? =
        fetchText(url)?.let { body -> runCatching { json.parseToJsonElement(body) }.getOrNull() }

    private fun fetchImageBytes(url: String): ByteArray? =
        try {
            client
                .newCall(Request.Builder().url(url).build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) return null
                    readCappedBody(response.body)
                }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            logger.w({ "Cover image download failed: $url" }, e)
            null
        }

    /**
     * Reads a response body with [MAX_IMAGE_BYTES] cap, mirroring
     * RutrackerParser.readCappedBody: the guard holds DURING the copy so an
     * unbounded body cannot materialize before the check runs.
     */
    private fun readCappedBody(body: ResponseBody): ByteArray {
        val contentLength = body.contentLength()
        check(contentLength <= MAX_IMAGE_BYTES) { "Image too large: $contentLength bytes" }
        return body.use { bounded ->
            val input = bounded.byteStream()
            val output = ByteArrayOutputStream(if (contentLength > 0) contentLength.toInt() else 16 * 1024)
            val chunk = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                check(total <= MAX_IMAGE_BYTES) { "Image too large: $total bytes" }
                output.write(chunk, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun escape(raw: String): String = raw.trim().replace(':', ' ')

    private companion object {
        const val TAG = "RemoteCoverProvider"
        const val OPENLIBRARY_BASE = "https://openlibrary.org"
        const val OPENLIBRARY_COVER_BASE = "https://covers.openlibrary.org"
        const val GOOGLE_BOOKS_BASE = "https://www.googleapis.com"
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val DEFAULT_RATE_LIMIT_PAUSE_SEC = 15 * 60L
        const val MAX_RATE_LIMIT_PAUSE_SEC = 24 * 60 * 60L
        const val ITUNES_BASE = "https://itunes.apple.com"
        const val KNIGAVUHE_BASE = "https://knigavuhe.org"
        const val AUDIOBOOK_SOURCE_BONUS = 0.05f
        const val MAX_IMAGE_DOWNLOADS = 3
        const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    }
}

private val KNIGAVUHE_THUMB = Regex("""-\d+\.jpg""")

/** (cover url, title, author) of each `.bookitem` on a knigavuhe.org search page. */
internal fun parseKnigavuhe(
    html: String,
    baseUri: String,
): List<Triple<String, String, String>> =
    org.jsoup.Jsoup
        .parse(html, baseUri)
        .select(".bookitem")
        .mapNotNull { item ->
            val img = item.selectFirst("img.bookitem_cover_img") ?: return@mapNotNull null
            // "<id>-1.jpg" is a 154px thumbnail; "<id>.jpg" is the full cover (380x550).
            val cover = img.absUrl("src").ifBlank { return@mapNotNull null }.replace(KNIGAVUHE_THUMB, ".jpg")
            // Desktop and mobile (m.knigavuhe.org, served to phone UAs) share these links; the mobile img alt is just "img".
            val title =
                item
                    .selectFirst("a.bookitem_name")
                    ?.text()
                    ?.trim()
                    .orEmpty()
                    .ifBlank { img.attr("alt").trim() }
            Triple(
                cover,
                title,
                item
                    .selectFirst("a[href^=/author/]")
                    ?.text()
                    .orEmpty()
                    .trim(),
            )
        }

/** iTunes art URLs carry their size as a path segment ("100x100bb"): ask for 600px instead. */
internal fun itunesArtworkAt600(url: String): String = url.replace(Regex("/\\d+x\\d+bb\\."), "/600x600bb.")
