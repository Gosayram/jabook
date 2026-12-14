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
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicDetails
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicMeta
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicStats
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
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

/** One file of a v2 snapshot shard. */
@Serializable
internal data class RemoteShardFile(
    val file: String,
    val sha256: String,
    val count: Int = 0,
)

/** Per-forum shard: daily stats (v1 line format) and dump metadata (changes only with a new dump). */
@Serializable
internal data class RemoteShard(
    val forum: String,
    val stats: RemoteShardFile,
    val meta: RemoteShardFile,
    // Verified cover links (live image, priority rutracker > fantlab > itunes > openlibrary); absent in older snapshots.
    val covers: RemoteShardFile? = null,
    // Validated description, narrator, duration, year, genre (post fields + open catalogs); absent in older snapshots.
    val details: RemoteShardFile? = null,
)

/** manifest2.json: per-forum shards so the app downloads only what changed, several at a time. */
@Serializable
internal data class RemoteIndexManifestV2(
    val v: Int,
    val generated: Long,
    val forums: Map<String, String>,
    val shards: List<RemoteShard>,
)

/**
 * One details line (topic_id, description, narrator, duration, year, genre, catalog_url, cover_url, checked);
 * null when malformed or when it carries no field at all. Values were validated by the builder; lengths are capped here.
 */
internal fun parseDetailsLine(line: String): RemoteTopicDetails? {
    val cols = line.split('\t')
    if (cols.size != 9) return null
    val topicId = cols[0].takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null

    fun field(
        index: Int,
        max: Int,
    ) = cols[index].trim().takeIf { it.isNotEmpty() && it.length <= max }
    val details =
        RemoteTopicDetails(
            topicId = topicId,
            description = field(1, MAX_DESCRIPTION),
            narrator = field(2, 120),
            duration = field(3, 12)?.takeIf { DURATION.matches(it) },
            year = field(4, 4)?.takeIf { it.all(Char::isDigit) },
            genre = field(5, 160),
        )
    return details.takeIf { listOfNotNull(it.description, it.narrator, it.duration, it.year, it.genre).isNotEmpty() }
}

private val DURATION = Regex("\\d{1,3}:[0-5]\\d:[0-5]\\d")
private const val MAX_DESCRIPTION = 2000

/** One covers line (topic_id, cover_url, source, checked) → topic and verified cover; null when none or malformed. */
internal fun parseCoverLine(line: String): Pair<String, String>? {
    val cols = line.split('\t')
    if (cols.size != 4) return null
    val topicId = cols[0].takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val url = cols[1].takeIf { POSTER.matches(it) } ?: return null
    return topicId to url
}

/**
 * Streams the gzip lines of [body] into [onLine] and returns the sha256 (hex) of the raw bytes.
 * Lines are read without closing the stream (forEachLine/readLines would), so the trailing bytes
 * can still be hashed; [body] is left for the caller to close.
 */
internal fun readGzipLinesHashed(
    body: InputStream,
    onLine: (String) -> Unit,
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val hashed = DigestInputStream(body, digest)
    GZIPInputStream(hashed).bufferedReader().lineSequence().forEach(onLine)
    hashed.readBytes() // digest must cover any bytes after the gzip trailer too
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal data class SnapshotMeta(
    val topicId: String,
    val posterUrl: String?,
    val description: String?,
)

private val POSTER = Regex("https?://[^\\s]{1,2040}")

/** One meta line (topic_id, title, poster_url, description) → poster and description; null when malformed. */
internal fun parseMetaLine(line: String): SnapshotMeta? {
    val cols = line.split('\t')
    if (cols.size != 4) return null
    val topicId = cols[0].takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val poster = cols[2].takeIf { POSTER.matches(it) }
    val description = cols[3].trim().takeIf { it.isNotEmpty() && it.length <= MAX_DESCRIPTION }
    if (poster == null && description == null) return null
    return SnapshotMeta(topicId, poster, description)
}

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
private val SNAPSHOT_ID = Regex("r?[0-9]+")

/** One TSV line → topic; null for malformed lines (the file is untrusted input). */
internal fun parseSnapshotLine(line: String): SnapshotTopic? {
    val cols = line.split('\t')
    if (cols.size != 8) return null
    // RuTracker ids are numeric; rutor.info rows carry an "r" prefix (topic "r1118842" in forum "r11").
    val topicId = cols[0].takeIf { SNAPSHOT_ID.matches(it) } ?: return null
    val forumId = cols[1].takeIf { SNAPSHOT_ID.matches(it) } ?: return null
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

/** What a forum choice keeps and drops: forum ids to download and names of forums whose topics leave the phone. */
internal data class ForumChoice(
    val kept: Set<String>,
    val droppedNames: List<String>,
)

/**
 * Applies the user's forum choice to a snapshot's [forums] (id → name). Empty [selected] keeps every forum. A choice
 * naming no forum of this snapshot (a subforum the tracker removed) also keeps every forum: it must never empty the
 * whole index.
 */
internal fun forumChoice(
    forums: Map<String, String>,
    selected: Set<String>,
): ForumChoice {
    val chosen = forums.keys.filterTo(HashSet()) { it in selected }
    val kept = if (chosen.isEmpty()) forums.keys else chosen
    return ForumChoice(kept, forums.filterKeys { it !in kept }.values.toList())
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

        // Shards are tens of MB: the shared client's 90 s cap on the whole call cut them off on slower networks
        // ("InterruptedIOException: timeout", a fresh install without search). No overall cap here; the read
        // timeout still ends a stalled transfer. Same connection pool.
        private val shardClient by lazy { httpClient.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build() }
        private val json = Json { ignoreUnknownKeys = true }
        private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

        /** Epoch seconds when the snapshot applied last was built; 0 when none was applied yet. */
        public fun appliedSnapshotGeneratedSec(): Long = prefs.getLong(KEY_GENERATED, 0L)

        /**
         * Returns the number of local topics changed, or null when nothing was applied. [selectedForums] are the forum
         * ids the user wants (empty = all): only their shards are downloaded and the other forums' topics are removed.
         */
        public suspend fun sync(selectedForums: Set<String> = emptySet()): SnapshotApplied? =
            withContext(dispatchers.io) {
                // Sharded v2 when published; the single-file v1 (all forums in one file) stays as the fallback.
                val v2 = runCatching { json.decodeFromString<RemoteIndexManifestV2>(fetchText(MANIFEST_V2)) }.getOrNull()
                if (v2?.v == FORMAT_VERSION_V2) syncV2(v2, selectedForums) else syncV1(selectedForums)
            }

        /** An applied snapshot: topics added or refreshed, and topics removed because their forum was turned off. */
        public data class SnapshotApplied(
            val changed: Int,
            val removed: Int,
        )

        /** False when this snapshot was applied already with the same forum choice (a changed choice applies at once). */
        private fun needsApply(
            generated: Long,
            selection: String,
        ): Boolean = selection != prefs.getString(KEY_SELECTION, "") || generated > prefs.getLong(KEY_GENERATED, 0L)

        private fun markSnapshotApplied(
            generated: Long,
            selection: String,
        ) = prefs
            .edit()
            .putLong(KEY_GENERATED, generated)
            .putString(KEY_SELECTION, selection)
            .apply()

        /** Forum names of the last snapshot by id (RuTracker subforums and Rutor), for the forum picker. */
        public fun forumNames(): Map<String, String> =
            runCatching { json.decodeFromString<Map<String, String>>(prefs.getString(KEY_FORUM_NAMES, null) ?: "{}") }
                .getOrDefault(emptyMap())

        /**
         * Marks [files] as applied right after their kind is in the database: a first sync downloads ~70 MB and can
         * outlive WorkManager's 10-minute job limit, so a stopped run resumes where it was instead of starting over.
         */
        private fun markApplied(files: List<RemoteShardFile>) {
            if (files.isEmpty()) return
            prefs.edit().apply { files.forEach { putString(KEY_SHA + it.file, it.sha256) } }.apply()
        }

        /** Temp shards left by a run that was killed mid-download (process death skips the finally block). */
        private fun deleteStaleShards() {
            val cutoff = System.currentTimeMillis() - STALE_SHARD_MS
            context.cacheDir
                .listFiles { file -> file.name.startsWith(SHARD_PREFIX) && file.lastModified() < cutoff }
                ?.forEach { it.delete() }
        }

        private suspend fun syncV2(
            manifest: RemoteIndexManifestV2,
            selectedForums: Set<String>,
        ): SnapshotApplied? {
            deleteStaleShards()
            prefs.edit().putString(KEY_FORUM_NAMES, json.encodeToString(manifest.forums)).apply()
            val selection = selectedForums.sorted().joinToString(",")
            if (!needsApply(manifest.generated, selection)) return null
            val choice = forumChoice(manifest.forums, selectedForums)
            val (shards, unwanted) =
                manifest.shards
                    .filter { shard ->
                        listOfNotNull(shard.stats, shard.meta, shard.covers, shard.details).all { it.file.matches(SHARD_FILE) }
                    }.partition { it.forum in choice.kept }
            forgetShards(unwanted)
            val purged = removeForums(choice.droppedNames)
            val statsToFetch = shards.filter { it.stats.sha256 != prefs.getString(KEY_SHA + it.stats.file, null) }
            com.jabook.app.jabook.crash.CrashBreadcrumbs
                .add("INDEX stats ${statsToFetch.size}/${shards.size} shards")
            var changed = 0
            val forumsWithInserts = HashSet<String>()
            val statsApplied =
                withVerifiedShards(statsToFetch.map { it.stats }) { files ->
                    for (shard in statsToFetch) {
                        val forumName = manifest.forums[shard.forum] ?: continue
                        // One forum at a time: its rows are short and must be compared as a whole.
                        val snapshot =
                            readShardLines(files.getValue(shard.stats.file)) { lines ->
                                lines.mapNotNull(::parseSnapshotLine).associateBy { it.topicId }
                            }
                        if (snapshot.isEmpty()) continue
                        val plan = planRemoteSync(offlineSearchDao.getTopicIdsInCategories(listOf(forumName)), snapshot)
                        val applied = applyPlan(plan, forumName)
                        if (applied.inserted > 0) forumsWithInserts += shard.forum
                        changed += applied.total
                    }
                }
            if (statsApplied == null) return null
            markApplied(statsToFetch.map { it.stats })

            // New rows need their poster/description even when the metadata file itself did not change.
            fun needs(
                file: RemoteShardFile,
                forum: String,
            ) = file.sha256 != prefs.getString(KEY_SHA + file.file, null) || forum in forumsWithInserts
            val metaToFetch = shards.filter { needs(it.meta, it.forum) }.map { it.meta }
            val coversToFetch = shards.mapNotNull { shard -> shard.covers?.takeIf { needs(it, shard.forum) } }
            val detailsToFetch = shards.mapNotNull { shard -> shard.details?.takeIf { needs(it, shard.forum) } }
            com.jabook.app.jabook.crash.CrashBreadcrumbs.add(
                "INDEX meta ${metaToFetch.size}, covers ${coversToFetch.size}, details ${detailsToFetch.size} shards",
            )
            var described = 0
            var covered = 0
            var detailed = 0
            // Descriptions run to ~100k rows of up to 2k chars: streamed in chunks, never held whole (OOM on first sync).
            withVerifiedShards(metaToFetch) { files ->
                files.values.forEach { file ->
                    readShardLines(file) { lines ->
                        lines
                            .mapNotNull(::parseMetaLine)
                            .filter { it.description != null }
                            .map { RemoteTopicMeta(it.topicId, null, it.description) }
                            .chunked(CHUNK)
                            .forEach {
                                offlineSearchDao.updateTopicMeta(it)
                                described += it.size
                            }
                    }
                }
            } ?: return null
            markApplied(metaToFetch)
            withVerifiedShards(coversToFetch) { files ->
                files.values.forEach { file ->
                    readShardLines(file) { lines ->
                        lines
                            .mapNotNull(::parseCoverLine)
                            .map { (topicId, url) -> RemoteTopicMeta(topicId, url, null) }
                            .chunked(CHUNK)
                            .forEach {
                                offlineSearchDao.updateTopicMeta(it)
                                covered += it.size
                            }
                    }
                }
            } ?: return null
            markApplied(coversToFetch)
            withVerifiedShards(detailsToFetch) { files ->
                files.values.forEach { file ->
                    readShardLines(file) { lines ->
                        lines.mapNotNull(::parseDetailsLine).chunked(CHUNK).forEach {
                            offlineSearchDao.updateTopicDetails(it)
                            detailed += it.size
                        }
                    }
                }
            } ?: return null

            markApplied(detailsToFetch)
            markSnapshotApplied(manifest.generated, selection)
            logger.i {
                "Snapshot v2 applied: ${statsToFetch.size}/${shards.size} stats, ${metaToFetch.size} meta, " +
                    "${coversToFetch.size} covers shards; " +
                    "$changed topics changed, $purged removed (forums off), $described described, $covered covers, $detailed detailed"
            }
            return SnapshotApplied(changed, purged)
        }

        /**
         * Forgets the shards of forums turned off, so turning one back on downloads it again. Committed before their
         * topics are deleted; both steps are idempotent and repeat on every applied sync until the choice is saved,
         * so a run killed in between is completed by the next one.
         */
        private fun forgetShards(unwanted: List<RemoteShard>) {
            if (unwanted.isEmpty()) return
            prefs
                .edit()
                .apply {
                    unwanted.forEach { shard ->
                        listOfNotNull(shard.stats, shard.meta, shard.covers, shard.details).forEach { remove(KEY_SHA + it.file) }
                    }
                }.commit()
        }

        /** Deletes the topics of forums turned off (by forum name: cached_topics.category); returns how many. */
        private suspend fun removeForums(names: List<String>): Int =
            if (names.isEmpty()) 0 else offlineSearchDao.deleteTopicsInCategories(names)

        /**
         * Downloads [files] in parallel to temp files, each verified against its sha256, runs [block] on them and
         * deletes them. Returns null (without running [block]) if any is missing or corrupt, so nothing is applied.
         * Shards go to disk, not the heap: together they hold far more text than the app's heap limit.
         */
        private suspend fun <T> withVerifiedShards(
            files: List<RemoteShardFile>,
            block: suspend (Map<String, File>) -> T,
        ): T? {
            val downloaded = ConcurrentHashMap<String, File>()
            try {
                val verified =
                    coroutineScope {
                        val gate = Semaphore(PARALLEL_DOWNLOADS)
                        files
                            .map { file ->
                                async {
                                    gate.withPermit {
                                        val tmp = File.createTempFile(SHARD_PREFIX, ".gz", context.cacheDir)
                                        downloaded[file.file] = tmp
                                        file.file to downloadVerified(file.file, file.sha256, tmp)
                                    }
                                }
                            }.awaitAll()
                    }
                val rejected = verified.filterNot { it.second }.map { it.first }
                if (rejected.isNotEmpty()) {
                    logger.w { "Snapshot shard rejected: sha256 mismatch in $rejected" }
                    return null
                }
                return block(downloaded)
            } finally {
                downloaded.values.forEach { it.delete() }
            }
        }

        /** Streams [name] into [target] while hashing; true when the sha256 matches. */
        private fun downloadVerified(
            name: String,
            sha256: String,
            target: File,
        ): Boolean {
            val digest = MessageDigest.getInstance("SHA-256")
            fetch(name).use { body -> target.outputStream().use { DigestInputStream(body, digest).copyTo(it) } }
            return digest.digest().joinToString("") { "%02x".format(it) }.equals(sha256, ignoreCase = true)
        }

        /** Reads the gzip lines of a verified shard lazily; [block] must consume them before returning. */
        private inline fun <T> readShardLines(
            file: File,
            block: (Sequence<String>) -> T,
        ): T = GZIPInputStream(file.inputStream()).bufferedReader().useLines(block)

        private data class Applied(
            val total: Int,
            val inserted: Int,
        )

        private suspend fun applyPlan(
            plan: RemoteSyncPlan,
            forumName: String?,
        ): Applied {
            plan.toDelete.chunked(CHUNK).forEach { offlineSearchDao.deleteTopicsByIds(it) }
            plan.toUpdate.chunked(CHUNK).forEach { chunk ->
                offlineSearchDao.updateTopicStats(
                    chunk.map {
                        RemoteTopicStats(
                            it.topicId,
                            it.seeders,
                            it.leechers,
                            it.magnetUrl,
                            it.regTimeSec
                                .takeIf { sec ->
                                    sec >
                                        0
                                }?.times(1000),
                        )
                    },
                )
            }
            val inserts = plan.newTopics.mapNotNull { it.toEntity(forumName) }
            inserts.chunked(CHUNK).forEach { offlineSearchDao.upsertTopics(it) }
            return Applied(plan.toDelete.size + plan.toUpdate.size + inserts.size, inserts.size)
        }

        private fun fetchText(name: String): String = fetch(name).use { it.readBytes() }.decodeToString()

        private suspend fun syncV1(selectedForums: Set<String>): SnapshotApplied? {
            val manifest = json.decodeFromString<RemoteIndexManifest>(fetchText(MANIFEST))
            if (manifest.v != FORMAT_VERSION || !manifest.file.matches(FILE_NAME)) {
                logger.w { "Unsupported snapshot v=${manifest.v} file=${manifest.file}" }
                return null
            }
            val selection = selectedForums.sorted().joinToString(",")
            if (!needsApply(manifest.generated, selection)) return null
            val choice = forumChoice(manifest.forums, selectedForums)

            val snapshot = HashMap<String, SnapshotTopic>(manifest.count * 4 / 3 + 1)
            val actual =
                fetch(manifest.file).use { body ->
                    readGzipLinesHashed(body) { line ->
                        // One file holds every forum: rows of forums turned off are skipped.
                        parseSnapshotLine(line)?.takeIf { it.forumId in choice.kept }?.let { snapshot[it.topicId] = it }
                    }
                }
            if (!actual.equals(manifest.sha256, ignoreCase = true) || snapshot.isEmpty()) {
                logger.w { "Snapshot rejected: sha256 mismatch or empty (${snapshot.size} rows)" }
                return null
            }

            val removed = removeForums(choice.droppedNames)
            val keptNames =
                manifest.forums
                    .filterKeys { it in choice.kept }
                    .values
                    .toList()
            val plan = planRemoteSync(offlineSearchDao.getTopicIdsInCategories(keptNames), snapshot)
            plan.toDelete.chunked(CHUNK).forEach { offlineSearchDao.deleteTopicsByIds(it) }
            plan.toUpdate.chunked(CHUNK).forEach { chunk ->
                offlineSearchDao.updateTopicStats(
                    chunk.map {
                        RemoteTopicStats(
                            it.topicId,
                            it.seeders,
                            it.leechers,
                            it.magnetUrl,
                            it.regTimeSec
                                .takeIf { sec ->
                                    sec >
                                        0
                                }?.times(1000),
                        )
                    },
                )
            }
            val inserts = plan.newTopics.mapNotNull { it.toEntity(manifest.forums[it.forumId]) }
            inserts.chunked(CHUNK).forEach { offlineSearchDao.upsertTopics(it) }

            markSnapshotApplied(manifest.generated, selection)
            logger.i {
                "Snapshot applied: ${snapshot.size} remote, -${plan.toDelete.size} gone, -$removed forums off, " +
                    "${plan.toUpdate.size} refreshed, +${inserts.size} new, " +
                    "${plan.newTopics.size - inserts.size} new without title (left to the crawler)"
            }
            return SnapshotApplied(plan.toDelete.size + plan.toUpdate.size + inserts.size, removed)
        }

        private fun fetch(name: String): InputStream {
            val response = shardClient.newCall(Request.Builder().url(BASE_URL + name).build()).execute()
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
            const val MANIFEST_V2 = "manifest2.json"
            const val FORMAT_VERSION = 1
            const val FORMAT_VERSION_V2 = 2
            const val KEY_SHA = "sha:"
            const val PARALLEL_DOWNLOADS = 4
            const val PREFS = "remote_index_sync"
            const val KEY_GENERATED = "applied_generated"
            const val KEY_SELECTION = "applied_forum_selection"
            const val KEY_FORUM_NAMES = "forum_names"
            const val CHUNK = 500
            const val SHARD_PREFIX = "index-shard"

            // Older than any live run's download (runs are capped at 10 minutes): safe to delete.
            const val STALE_SHARD_MS = 60 * 60 * 1000L
            val FILE_NAME = Regex("[a-z0-9.]+")
            val SHARD_FILE = Regex("[smcd]/r?[0-9]+\\.tsv\\.gz")
        }
    }
