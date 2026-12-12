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
import java.io.ByteArrayInputStream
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
        @param:Named("coverDownload") private val client: OkHttpClient,
        loggerFactory: LoggerFactory,
    ) : CoroutineWorker(appContext, params) {
        private val logger = loggerFactory.get(TAG)
        private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        override suspend fun doWork(): Result =
            withContext(Dispatchers.IO) {
                try {
                    val sums = parseSha256Sums(fetch(BASE_URL + SUMS_FILE, MAX_SUMS_BYTES).decodeToString())
                    for ((file, kind) in DUMPS) {
                        val expected = sums[file] ?: continue
                        // The checksum already applied, and rows still there (cleared app data resets both).
                        if (prefs.getString(file, null) == expected && dao.count() > 0) continue
                        val bytes = fetch(BASE_URL + file, MAX_DUMP_BYTES)
                        if (sha256Hex(bytes) != expected) {
                            logger.w { "Cover catalog $file does not match its SHA-256, skipped" }
                            continue
                        }
                        val rows =
                            GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).useLines {
                                CoverCatalog.parseTsv(it, kind)
                            }
                        if (rows.isEmpty()) {
                            // A format this version cannot read: keep the old rows, try again on the next run.
                            logger.w { "Cover catalog $file has no readable rows, kept the previous catalog" }
                            continue
                        }
                        dao.replaceKind(kind, rows)
                        prefs.edit().putString(file, expected).apply()
                        logger.i { "Cover catalog $file: ${rows.size} rows" }
                    }
                    Result.success()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    logger.w { "Cover catalog refresh failed: ${e.message}" }
                    if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                }
            }

        private fun fetch(
            url: String,
            maxBytes: Long,
        ): ByteArray =
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
                val body = response.body
                if (body.contentLength() > maxBytes) throw IOException("$url is larger than $maxBytes bytes")
                // Buffer one byte past the cap: a body without a declared length must not grow without bound.
                val source = body.source()
                if (source.request(maxBytes + 1)) throw IOException("$url is larger than $maxBytes bytes")
                source.buffer.readByteArray()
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
            private const val MAX_ATTEMPTS = 3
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
             * Daily, on any network (the dumps are ~3 MB together and fetched only when they change), plus one run per
             * app start: a failed first download or cleared data must not wait a day. An unchanged dump costs one
             * request for the small checksum file.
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
                    OneTimeWorkRequestBuilder<CoverCatalogWorker>().setConstraints(constraints).build(),
                )
            }
        }
    }
