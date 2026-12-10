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

import android.content.Context
import com.jabook.app.jabook.compose.core.di.AppDispatchers
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicStats
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** manifest.json of the daily snapshot built by tools/rutracker-index/build_index.py. */
@Serializable
internal data class RemoteIndexManifest(
    val v: Int,
    val generated: Long,
    val count: Int,
    val titles: Boolean,
    val forums: Map<String, String>,
    val sha256: String,
    val file: String,
)

internal data class SnapshotTopic(
    val topicId: String,
    val forumId: String,
    val seeders: Int,
    val leechers: Int,
    val regTimeSec: Long,
    val sizeBytes: Long,
    val infoHash: String,
    val title: String?,
) {
    val magnetUrl: String get() = "magnet:?xt=urn:btih:$infoHash"
}

internal data class RemoteSyncPlan(
    val toDelete: List<String>,
    val toUpdate: List<SnapshotTopic>,
    val newTopics: List<SnapshotTopic>,
)

private val HASH = Regex("[0-9A-Fa-f]{40}")

/** One TSV line → topic; null for malformed lines (the file is untrusted input). */
internal fun parseSnapshotLine(line: String): SnapshotTopic? {
    val cols = line.split('\t')
    if (cols.size != 8) return null
    val topicId = cols[0].takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val forumId = cols[1].takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val hash = cols[6].takeIf { HASH.matches(it) } ?: return null
    return SnapshotTopic(
        topicId = topicId,
        forumId = forumId,
        seeders = cols[2].toIntOrNull() ?: 0,
        leechers = cols[3].toIntOrNull() ?: 0,
        regTimeSec = cols[4].toLongOrNull() ?: 0L,
        sizeBytes = cols[5].toLongOrNull() ?: 0L,
        infoHash = hash.uppercase(),
        title = cols[7].trim().ifEmpty { null },
    )
}

/**
 * Local rows absent from the snapshot are deleted, present ones get fresh stats, unknown ones
 * are new. A snapshot under half the local count is treated as partial: nothing is deleted.
 */
internal fun planRemoteSync(
    localIds: Collection<String>,
    snapshot: Map<String, SnapshotTopic>,
): RemoteSyncPlan {
    val local = localIds.toHashSet()
    val trustDeletes = snapshot.size * 2 >= local.size
    return RemoteSyncPlan(
        toDelete = if (trustDeletes) local.filter { it !in snapshot } else emptyList(),
        toUpdate = snapshot.values.filter { it.topicId in local },
        newTopics = snapshot.values.filter { it.topicId !in local },
    )
}

/**
 * Pulls the daily RuTracker snapshot (GitHub Pages, built by a scheduled Action from the public
 * RuTracker API) and reconciles the offline index: removes topics that no longer exist, refreshes
 * seeders/leechers, adds a magnet where missing, and inserts new topics when the snapshot has titles.
 * Topics without titles stay for [ForumIndexer] to fill from forum pages.
 */
@Singleton
public class RemoteIndexSync
    @Inject
    constructor(
        // Plain client: no RuTracker cookies, auth or mirror rewriting for a third-party host.
        @Named("coverDownload") private val httpClient: OkHttpClient,
        private val offlineSearchDao: OfflineSearchDao,
        @ApplicationContext private val context: Context,
        private val dispatchers: AppDispatchers,
        loggerFactory: LoggerFactory,
    ) {
        private val logger = loggerFactory.get("RemoteIndexSync")
        private val json = Json { ignoreUnknownKeys = true }
        private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

        /** Returns the number of local topics changed, or null when nothing was applied. */
        public suspend fun sync(): Int? =
            withContext(dispatchers.io) {
                val manifest = json.decodeFromString<RemoteIndexManifest>(fetch(MANIFEST).use { it.readBytes() }.decodeToString())
                if (manifest.v != FORMAT_VERSION || !manifest.file.matches(FILE_NAME)) {
                    logger.w { "Unsupported snapshot v=${manifest.v} file=${manifest.file}" }
                    return@withContext null
                }
                if (manifest.generated <= prefs.getLong(KEY_GENERATED, 0L)) return@withContext null

                val snapshot = HashMap<String, SnapshotTopic>(manifest.count * 4 / 3 + 1)
                val digest = MessageDigest.getInstance("SHA-256")
                fetch(manifest.file).use { body ->
                    val hashed = DigestInputStream(body, digest)
                    GZIPInputStream(hashed).bufferedReader().forEachLine { line ->
                        parseSnapshotLine(line)?.let { snapshot[it.topicId] = it }
                    }
                    hashed.readBytes() // digest must cover any bytes after the gzip trailer too
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(manifest.sha256, ignoreCase = true) || snapshot.isEmpty()) {
                    logger.w { "Snapshot rejected: sha256 mismatch or empty (${snapshot.size} rows)" }
                    return@withContext null
                }

                val plan = planRemoteSync(offlineSearchDao.getTopicIdsInCategories(manifest.forums.values.toList()), snapshot)
                plan.toDelete.chunked(CHUNK).forEach { offlineSearchDao.deleteTopicsByIds(it) }
                plan.toUpdate.chunked(CHUNK).forEach { chunk ->
                    offlineSearchDao.updateTopicStats(chunk.map { RemoteTopicStats(it.topicId, it.seeders, it.leechers, it.magnetUrl) })
                }
                val inserts = plan.newTopics.mapNotNull { it.toEntity(manifest.forums[it.forumId]) }
                inserts.chunked(CHUNK).forEach { offlineSearchDao.upsertTopics(it) }

                prefs.edit().putLong(KEY_GENERATED, manifest.generated).apply()
                logger.i {
                    "Snapshot applied: ${snapshot.size} remote, -${plan.toDelete.size} gone, " +
                        "${plan.toUpdate.size} refreshed, +${inserts.size} new, " +
                        "${plan.newTopics.size - inserts.size} new without title (left to the crawler)"
                }
                plan.toDelete.size + plan.toUpdate.size + inserts.size
            }

        private fun fetch(name: String): InputStream {
            val response = httpClient.newCall(Request.Builder().url(BASE_URL + name).build()).execute()
            if (!response.isSuccessful) {
                response.close()
                error("GET $name -> HTTP ${response.code}")
            }
            return response.body.byteStream()
        }

        private fun SnapshotTopic.toEntity(forumName: String?): CachedTopicEntity? {
            val title = title ?: return null
            val now = System.currentTimeMillis()
            return CachedTopicEntity(
                topicId = topicId,
                title = title,
                author = RutrackerTitleParts.parse(title).author.orEmpty(),
                category = forumName ?: "",
                size = UiFormatters.formatFileSize(sizeBytes),
                seeders = seeders,
                leechers = leechers,
                magnetUrl = magnetUrl,
                timestamp = now,
                topicDate = regTimeSec.takeIf { it > 0 }?.times(1000),
                lastUpdated = now,
            )
        }

        private companion object {
            // shortcut: hard-coded Pages host; move to BuildConfig if the data repo ever moves.
            const val BASE_URL = "https://atlet99.github.io/quiet-moss-ledger/"
            const val MANIFEST = "manifest.json"
            const val FORMAT_VERSION = 1
            const val PREFS = "remote_index_sync"
            const val KEY_GENERATED = "applied_generated"
            const val CHUNK = 500
            val FILE_NAME = Regex("[a-z0-9.]+")
        }
    }
