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

package com.jabook.app.jabook.compose.data.worker

import android.content.Context
import android.net.ConnectivityManager
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.local.dao.CoverCatalogDao
import com.jabook.app.jabook.compose.data.remote.cover.CoverCatalog
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Named

/**
 * Daily refresh of the public cover catalog (audiobook_covers_parser on GitHub: `data/audiobooks.tsv.gz`,
 * `data/books.tsv.gz`, `data/SHA256SUMS`). Reads the small checksum file first and downloads only the dumps whose
 * hash changed; a dump is applied only when its bytes match the published SHA-256, in one transaction.
 */
@HiltWorker
public class CoverCatalogWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val dao: CoverCatalogDao,
        private val booksDao: com.jabook.app.jabook.compose.data.local.dao.BooksDao,
        private val coverCatalog: CoverCatalog,
        @param:Named("coverDownload") private val client: OkHttpClient,
        loggerFactory: LoggerFactory,
    ) : CoroutineWorker(appContext, params) {
        private val logger = loggerFactory.get(TAG)
        private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val cacheDir = appContext.cacheDir

        override suspend fun doWork(): Result =
            withContext(Dispatchers.IO) {
                try {
                    val now = System.currentTimeMillis()
                    // The app-start run is a safety net, not a second schedule: once filled, at most every few hours.
                    if (inputData.getBoolean(KEY_ON_START, false) &&
                        now - prefs.getLong(KEY_LAST_CHECK, 0L) < ON_START_MIN_INTERVAL_MS &&
                        dao.count() > 0
                    ) {
                        return@withContext Result.success()
                    }
                    val sums = fetchSums()
                    prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
                    if (sums == null) {
                        logger.d { "Cover catalog unchanged (304, no body)" }
                        return@withContext Result.success()
                    }
                    val (text, etag) = sums
                    val metered = applicationContext.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
                    var upToDate = true
                    var changed = false
                    for ((file, kind) in DUMPS) {
                        val expected = parseSha256Sums(text)[file] ?: continue
                        val hasRows = dao.hasKind(kind)
                        if (prefs.getString(file, null) == applied(expected) && hasRows) continue
                        // Mobile data: only the very first audiobook fill (~1 MB); updates and the book dump wait for Wi-Fi.
                        if (metered && (hasRows || kind != CoverCatalog.KIND_AUDIOBOOK)) {
                            upToDate = false
                            continue
                        }
                        if (applyDump(file, kind, expected)) changed = true else upToDate = false
                    }
                    // Remember the checksum file only when every dump matches it: a 304 must not hide a dump left for Wi-Fi.
                    if (upToDate && etag != null) prefs.edit().putString(KEY_SUMS_ETAG, etag).apply()
                    if (changed) fillLibraryCovers()
                    Result.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    logger.w { "Cover catalog refresh failed: ${e.message}" }
                    if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                }
            }

        /**
         * What is remembered per dump: its hash plus the parser format, so an app update that reads more columns
         * re-imports an unchanged dump once instead of leaving the new columns empty until the source changes.
         */
        private fun applied(hash: String): String = "$PARSER_FORMAT:$hash"

        /** True when [file] was downloaded, verified against [expected] and stored. */
        private suspend fun applyDump(
            file: String,
            kind: String,
            expected: String,
        ): Boolean {
            // To disk, not the heap: the dump and its rows together outgrow a small phone's heap.
            val tmp = java.io.File.createTempFile("cover-catalog", ".gz", cacheDir)
            try {
                if (download(BASE_URL + file, MAX_DUMP_BYTES, tmp) != expected) {
                    logger.w { "Cover catalog $file does not match its SHA-256, skipped" }
                    return false
                }
                val count =
                    try {
                        GZIPInputStream(tmp.inputStream()).bufferedReader(Charsets.UTF_8).useLines {
                            dao.replaceKindFrom(kind, CoverCatalog.parseTsvRows(it, kind))
                        }
                    } catch (e: com.jabook.app.jabook.compose.data.local.dao.EmptyCatalogException) {
                        // A format this version cannot read: the swap was rolled back, try again on the next run.
                        logger.w { "Cover catalog $file has no readable rows, kept the previous catalog" }
                        return false
                    }
                prefs.edit().putString(file, applied(expected)).apply()
                logger.i { "Cover catalog $file: $count rows" }
                return true
            } finally {
                tmp.delete()
            }
        }

        /**
         * Library books still without a cover or an annotation, looked up in the fresh catalog: local only, so books
         * whose remote lookup already failed (and is never repeated) get them the day the catalog learns them.
         */
        private suspend fun fillLibraryCovers() {
            var found = 0
            booksDao.getBooksWithoutCovers().forEach { book ->
                coverCatalog.lookup(book.title, book.author)?.let { url ->
                    booksDao.updateCoverUrl(book.id, url)
                    found++
                }
            }
            var described = 0
            booksDao.getBooksWithoutDescription().forEach { book ->
                coverCatalog
                    .lookupDetails(book.title, book.author)
                    .first
                    ?.let { text ->
                        booksDao.updateDescription(book.id, text)
                        described++
                    }
            }
            if (found > 0 || described > 0) logger.i { "Cover catalog filled $found covers, $described descriptions in the library" }
        }

        /** The checksum file and its ETag, or null when the server says it did not change (304, empty body). */
        private fun fetchSums(): Pair<String, String?>? {
            val request =
                Request
                    .Builder()
                    .url(BASE_URL + SUMS_FILE)
                    .apply { prefs.getString(KEY_SUMS_ETAG, null)?.let { header("If-None-Match", it) } }
                    .build()
            client.newCall(request).execute().use { response ->
                if (response.code == HTTP_NOT_MODIFIED) return null
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $SUMS_FILE")
                val source = response.body.source()
                if (source.request(MAX_SUMS_BYTES + 1)) throw IOException("$SUMS_FILE is larger than $MAX_SUMS_BYTES bytes")
                return source.buffer.readUtf8() to response.header("ETag")
            }
        }

        /** Streams [url] into [target] (at most [maxBytes]) and returns its SHA-256 hex. */
        private fun download(
            url: String,
            maxBytes: Long,
            target: java.io.File,
        ): String =
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
                val body = response.body
                if (body.contentLength() > maxBytes) throw IOException("$url is larger than $maxBytes bytes")
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            // A body without a declared length must not grow without bound.
                            if (total > maxBytes) throw IOException("$url is larger than $maxBytes bytes")
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }

        public companion object {
            private const val TAG = "CoverCatalogWorker"
            private const val WORK_NAME = "cover_catalog_refresh"
            private const val WORK_NAME_ON_START = "cover_catalog_on_start"
            private const val PREFS = "cover_catalog"
            private const val BASE_URL = "https://raw.githubusercontent.com/atlet99/audiobook_covers_parser/main/data/"
            private const val SUMS_FILE = "SHA256SUMS"
            private const val MAX_SUMS_BYTES = 16L * 1024
            private const val MAX_DUMP_BYTES = 32L * 1024 * 1024
            private const val BUFFER_BYTES = 64 * 1024
            private const val MAX_ATTEMPTS = 3
            private const val HTTP_NOT_MODIFIED = 304

            /** Bump when [CoverCatalog.parseTsv] starts reading new columns. 3: narrator, description, genre. */
            private const val PARSER_FORMAT = 3
            private const val KEY_ON_START = "on_start"
            private const val KEY_LAST_CHECK = "last_check_ms"

            // Per parser format: after an update that reads new columns, a 304 must not skip the one re-import.
            private const val KEY_SUMS_ETAG = "sums_etag_v$PARSER_FORMAT"
            private const val ON_START_MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L
            private val DUMPS =
                listOf(
                    "audiobooks.tsv.gz" to CoverCatalog.KIND_AUDIOBOOK,
                    "books.tsv.gz" to CoverCatalog.KIND_BOOK,
                )

            /** `<sha256>  <file>` per line (sha256sum format) to file -> hash. */
            internal fun parseSha256Sums(text: String): Map<String, String> =
                text
                    .lineSequence()
                    .mapNotNull { line ->
                        val parts = line.trim().split(Regex("\\s+"), limit = 2)
                        val hash = parts.getOrNull(0)?.lowercase()
                        val file = parts.getOrNull(1)?.trimStart('*')
                        if (hash != null &&
                            file != null &&
                            hash.length == 64 &&
                            hash.all { it in "0123456789abcdef" }
                        ) {
                            file to hash
                        } else {
                            null
                        }
                    }.toMap()

            internal fun sha256Hex(bytes: ByteArray): String =
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

            /**
             * Daily, plus an app-start safety net (at most every 6 h once filled). An unchanged catalog costs one
             * conditional request answered by 304 with no body; changed dumps download on Wi-Fi only (mobile data gets
             * just the first ~1 MB audiobook fill), are verified by SHA-256 and swapped in one transaction.
             */
            public fun schedule(context: Context) {
                val constraints =
                    Constraints
                        .Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                val workManager = WorkManager.getInstance(context)
                workManager.enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<CoverCatalogWorker>(1, TimeUnit.DAYS).setConstraints(constraints).build(),
                )
                workManager.enqueueUniqueWork(
                    WORK_NAME_ON_START,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<CoverCatalogWorker>()
                        .setConstraints(constraints)
                        .setInputData(androidx.work.workDataOf(KEY_ON_START to true))
                        .build(),
                )
            }
        }
    }
