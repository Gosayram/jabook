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

import com.jabook.app.jabook.BuildConfig
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.local.dao.toOrderBy
import com.jabook.app.jabook.compose.data.local.dao.toWhere
import com.jabook.app.jabook.compose.data.local.entity.toSearchResult
import com.jabook.app.jabook.compose.data.network.ConnectivityAwareRequestScheduler
import com.jabook.app.jabook.compose.data.network.ParserVersionPolicy
import com.jabook.app.jabook.compose.data.network.SiteCheck
import com.jabook.app.jabook.compose.data.network.isSiteCheck
import com.jabook.app.jabook.compose.data.remote.api.RutrackerApi
import com.jabook.app.jabook.compose.data.remote.mapper.toDomain
import com.jabook.app.jabook.compose.data.remote.mapper.toDomainFromIndex
import com.jabook.app.jabook.compose.data.remote.parser.ParsingValidators
import com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser
import com.jabook.app.jabook.compose.domain.model.AppError
import com.jabook.app.jabook.compose.domain.model.Result
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.domain.model.RutrackerTopicDetails
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import com.jabook.app.jabook.compose.domain.model.toAppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository for Rutracker data.
 *
 * Handles network requests and HTML parsing for Rutracker search and details.
 */
public interface RutrackerRepository {
    /**
     * Search for audiobooks on Rutracker.
     *
     * @param query Search query
     * @param query Search query
     * @return Flow of Result with list of search results
     */
    public fun search(query: String): Flow<Result<List<RutrackerSearchResult>, AppError>>

    /**
     * Fetch topic details and save cover URL to database.
     *
     * @param topicId Topic ID
     * @return Result with the resolved cover URL when found, otherwise null
     */
    public suspend fun fetchAndSaveCover(topicId: String): Result<String?, AppError>

    /**
     * Get topic details.
     *
     * @param topicId Topic ID
     * @return Result with topic details
     */
    public suspend fun getTopicDetails(topicId: String): Result<RutrackerTopicDetails, AppError>

    /** The release card from the local index (no network), or null when the topic is not indexed. */
    public suspend fun getIndexedTopicDetails(topicId: String): RutrackerTopicDetails?

    /**
     * Get topic details at a specific page.
     *
     * @param topicId Topic ID
     * @param page Page number (1-indexed)
     * @return Result with topic details for that page
     */
    public suspend fun getTopicDetailsPage(
        topicId: String,
        page: Int,
    ): Result<RutrackerTopicDetails, AppError>

    /**
     * Search for audiobooks using indexed topics with optional network refresh.
     *
     * @param query Search query
     * @param forumIds Optional forum IDs filter
     * @param sort Order of the results; it also decides which ones fit the result limit
     * @return Flow of search results
     */
    public fun searchAudiobooksFlow(
        query: String,
        forumIds: String? = null,
        sort: SearchSortOrder = SearchSortOrder.RELEVANCE,
        filters: SearchFilters = SearchFilters(),
    ): Flow<Result<List<RutrackerSearchResult>, AppError>>

    /**
     * Most recently indexed topics.
     *
     * By publication date, see OfflineSearchDao.getRecentTopics.
     */
    public suspend fun getRecentTopics(
        limit: Int = 20,
        offset: Int = 0,
    ): Result<List<RutrackerSearchResult>, AppError>

    /** Top releases of the local index in the [sort] order (most seeded by default), for browsing without a query. */
    public suspend fun getPopularTopics(
        limit: Int = 30,
        sort: SearchSortOrder = SearchSortOrder.RELEVANCE,
        filters: SearchFilters = SearchFilters(),
    ): Result<List<RutrackerSearchResult>, AppError>

    /** Categories of the offline index with their release counts, largest first; empty without an index. */
    public suspend fun getIndexCategories(): List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount>

    /**
     * One page of an index category in the [sort] order, offline: everything, or what matches [query] within the
     * category (full-text, the same matching as the index search) when it is not blank.
     */
    public suspend fun browseIndexCategory(
        category: String,
        query: String,
        limit: Int,
        offset: Int,
        sort: SearchSortOrder = SearchSortOrder.RELEVANCE,
        filters: SearchFilters = SearchFilters(),
    ): List<RutrackerSearchResult>
}

/**
 * Implementation of RutrackerRepository.
 */
@Singleton
public class RutrackerRepositoryImpl
    @Inject
    constructor(
        private val api: RutrackerApi,
        private val parser: RutrackerParser,
        private val offlineSearchDao: OfflineSearchDao,
        private val connectivityScheduler: ConnectivityAwareRequestScheduler,
        loggerFactory: LoggerFactory,
        private val remoteCoverProvider: com.jabook.app.jabook.compose.data.remote.cover.RemoteCoverProvider,
        private val coverCatalog: com.jabook.app.jabook.compose.data.remote.cover.CoverCatalog,
        private val siteCheck: SiteCheck,
    ) : RutrackerRepository {
        private val logger = loggerFactory.get("RutrackerRepositoryImpl")

        // A 403 on a topic page means RuTracker's challenge blocks this session (guests): the cover queue then
        // skips topic pages for a while instead of repeating a refused request for every visible card.
        @Volatile
        private var topicPagesRefusedUntilMs = 0L

        override fun search(query: String): Flow<Result<List<RutrackerSearchResult>, AppError>> =
            flow {
                // Use ONLY indexed search (no network)
                try {
                    val indexSize = offlineSearchDao.getTopicCount()

                    if (indexSize > 0) {
                        // Check for debug command (dev builds only)
                        if (BuildConfig.DEBUG && (query.trim() == "!index" || query.trim() == ":debug")) {
                            val sampleTopics = offlineSearchDao.getSampleTopics(10)
                            val domainResults =
                                sampleTopics
                                    .map {
                                        it.toSearchResult().copy(
                                            title = "[DEBUG] ${it.title}",
                                            author = "[${it.author}] (ID: ${it.topicId}, Ver: ${it.indexVersion})",
                                        )
                                    }.toDomainFromIndex()
                            emit(Result.Success(domainResults))
                            return@flow
                        }

                        // Tokenize query for fuzzy search
                        // ponytail: cap at 8 tokens — adversarial input could build unbounded SQL
                        val tokens =
                            query
                                .trim()
                                .split(Regex("\\s+"))
                                .filter { it.isNotEmpty() }
                                .take(8)

                        if (tokens.isEmpty()) {
                            emit(Result.Success(emptyList()))
                        } else {
                            // Build dynamic SQL query for token-based search
                            // Each token must be present in either title OR author
                            val sqlBuilder = StringBuilder("SELECT * FROM cached_topics WHERE ")
                            val args = ArrayList<Any>()

                            appendTokenConditions(sqlBuilder, args, tokens)

                            // Add ordering and limit
                            sqlBuilder.append(" ORDER BY seeders DESC, timestamp DESC LIMIT 200")

                            val simpleQuery =
                                androidx.sqlite.db.SimpleSQLiteQuery(
                                    sqlBuilder.toString(),
                                    args.toArray(),
                                )

                            // Emit Flow from Room
                            emitAll(
                                offlineSearchDao
                                    .searchIndexedTopicsRaw(simpleQuery)
                                    .map { entities ->
                                        val dtoResults = entities.map { it.toSearchResult() }
                                        val domainResults = dtoResults.toDomainFromIndex()
                                        Result.Success(domainResults)
                                    },
                            )
                        }
                    } else {
                        // Index is empty - return empty results
                        emit(Result.Success(emptyList()))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Search failed - return error
                    emit(Result.Error(e.toAppError()))
                }
            }

        override suspend fun fetchAndSaveCover(topicId: String): Result<String?, AppError> =
            try {
                // 1) the topic poster (blocked for guests by RuTracker's Cloudflare challenge), 2) the index's cover,
                // 3) public book APIs by title and author, so an index-only result still gets a cover right away.
                val live =
                    if (System.currentTimeMillis() < topicPagesRefusedUntilMs) {
                        null
                    } else {
                        fetchTopicDetails(topicId).also { result ->
                            val error = (result as? Result.Error)?.error
                            if (error is AppError.NetworkError.HttpError && error.code == HTTP_FORBIDDEN) {
                                topicPagesRefusedUntilMs = System.currentTimeMillis() + TOPIC_REFUSED_COOLDOWN_MS
                            }
                        }
                    }
                val cached = offlineSearchDao.getTopicById(topicId)
                val title = (live as? Result.Success)?.data?.title ?: cached?.title
                val coverUrl =
                    (live as? Result.Success)?.data?.coverUrl?.takeIf(String::isNotBlank)
                        ?: cached?.coverUrl?.takeIf(String::isNotBlank)
                        ?: title?.let { raw ->
                            val parts =
                                com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                                    .parse(raw)
                            // "(аудиокнига с музыкой)", "/ It": release notes and translations only blur the search.
                            val bookTitle =
                                parts.title
                                    .replace(TITLE_NOISE, " ")
                                    .trim()
                                    .ifEmpty { parts.title }
                            remoteCoverProvider.lookup(
                                bookTitle,
                                parts.author ?: cached?.author.orEmpty(),
                                // The narrator leads the bracket block ("[Иван Чабан, 2026, MP3]").
                                narrator = cached?.narrator ?: parts.details.firstOrNull()?.takeIf { detail -> detail.none(Char::isDigit) },
                            )
                        }
                logger.d {
                    "Cover $topicId: page=${live?.let {
                        it::class.simpleName
                    } ?: "skipped (refused)"}, indexed=${cached != null}, found=${coverUrl != null}"
                }
                when {
                    coverUrl != null -> {
                        offlineSearchDao.updateCoverUrl(topicId, coverUrl)
                        Result.Success(coverUrl)
                    }
                    live is Result.Error && cached == null -> Result.Error(live.error)
                    // The topic page was skipped (refused recently), not answered: retryable once the pause ends,
                    // indexed or not - Success(null) told the cover loader "no cover anywhere" for the whole session.
                    live == null -> Result.Error(AppError.NetworkError.HttpError(code = HTTP_FORBIDDEN))
                    else -> Result.Success(null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.Error(e.toAppError())
            }

        override suspend fun getIndexedTopicDetails(topicId: String): RutrackerTopicDetails? =
            try {
                offlineSearchDao.getTopicById(topicId)?.toOfflineTopicDetails()?.withCatalogFallback()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

        override suspend fun getTopicDetails(topicId: String): Result<RutrackerTopicDetails, AppError> {
            val live = fetchTopicDetails(topicId)
            val cached =
                try {
                    offlineSearchDao.getTopicById(topicId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            // The card shows everything known: the page's fields, gaps filled from the index (catalog data, cover, details).
            if (live is Result.Success) return Result.Success(live.data.withIndexFallback(cached).withCatalogFallback())
            if (live !is Result.Error) return live
            // Offline, logged out or a broken page: the index snapshot still has the release card.
            return cached?.let { Result.Success(it.toOfflineTopicDetails().withCatalogFallback()) } ?: live
        }

        /**
         * Gaps the page and the index left (no annotation, genre or cover) filled from the public cover catalog's
         * matching edition: local lookup, no request. Guests mostly get the index card without an annotation.
         */
        private suspend fun RutrackerTopicDetails.withCatalogFallback(): RutrackerTopicDetails {
            if (!description.isNullOrBlank() && genres.isNotEmpty() && hasCover()) return this
            val parts =
                com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                    .parse(title)
            val bookAuthor = author ?: parts.author.orEmpty()
            return runCatching {
                val (catalogDescription, catalogGenre) = coverCatalog.lookupDetails(parts.title, bookAuthor, performer)
                val cover = if (hasCover()) coverUrl else coverCatalog.lookup(parts.title, bookAuthor, performer)
                copy(
                    description = description?.takeIf(String::isNotBlank) ?: catalogDescription,
                    genres = genres.ifEmpty { listOfNotNull(catalogGenre) },
                    coverUrl = cover,
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(this)
        }

        private suspend fun fetchTopicDetails(topicId: String): Result<RutrackerTopicDetails, AppError> {
            // A rutor release has no RuTracker page: callers fall back to its index card (title, size, magnet).
            if (com.jabook.app.jabook.compose.domain.model.RutorTopic
                    .isRutor(topicId)
            ) {
                return Result.Error(AppError.DataError.NotFound)
            }
            return try {
                if (!connectivityScheduler.awaitOnline("getTopicDetails")) {
                    return Result.Error(AppError.NetworkError.NoConnection)
                }
                val response = api.getTopicDetails(topicId)

                if (!response.isSuccessful) {
                    if (response.headers().isSiteCheck()) siteCheck.onAnswer(blocked = true)
                    return Result.Error(
                        AppError.NetworkError.HttpError(
                            code = response.code(),
                            response = response.message(),
                        ),
                    )
                }

                // Get raw bytes and decode as Windows-1251
                val rawBytes =
                    response.body()?.let(com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser::readCappedBody)
                        ?: return Result.Error(AppError.NetworkError.Generic("Empty response body"))
                val html = String(rawBytes, charset("windows-1251"))

                val dtoDetails =
                    parser.parseTopicDetails(html, topicId)
                        ?: run {
                            val check =
                                ParserVersionPolicy.checkBreakage(
                                    parserName = "topic_details",
                                    parserVersion = ParserVersionPolicy.TOPIC_PARSER_VERSION,
                                    resultCount = 0,
                                    query = topicId,
                                    responseHtmlLength = html.length,
                                )
                            logger.w { ParserVersionPolicy.formatBreakageLog(check) }
                            // Not a changed layout but a check or the sign-in form in place of the topic
                            if (ParsingValidators.isCloudflareChallenge(html) || ParsingValidators.requiresAuthentication(html)) {
                                siteCheck.onAnswer(blocked = true)
                            }
                            return Result.Error(
                                AppError.ParsingError.Generic("Failed to parse topic details"),
                            )
                        }

                // Map DTO to domain model
                siteCheck.onAnswer(blocked = false)
                val domainDetails = dtoDetails.toDomain()
                if (domainDetails.isValid()) {
                    Result.Success(domainDetails)
                } else {
                    Result.Error(
                        AppError.ParsingError.Generic("Topic details failed validation"),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.Error(e.toAppError())
            }
        }

        override suspend fun getTopicDetailsPage(
            topicId: String,
            page: Int,
        ): Result<RutrackerTopicDetails, AppError> {
            if (com.jabook.app.jabook.compose.domain.model.RutorTopic
                    .isRutor(topicId)
            ) {
                return Result.Error(AppError.DataError.NotFound)
            }
            return try {
                if (!connectivityScheduler.awaitOnline("getTopicDetailsPage")) {
                    return Result.Error(AppError.NetworkError.NoConnection)
                }
                // Calculate offset: each page has 30 comments, offset = (page - 1) * 30
                val offset = (page - 1) * 30
                val response = api.getTopicDetailsAtPage(topicId, offset)

                if (!response.isSuccessful) {
                    return Result.Error(
                        AppError.NetworkError.HttpError(
                            code = response.code(),
                            response = response.message(),
                        ),
                    )
                }

                val rawBytes =
                    response.body()?.let(com.jabook.app.jabook.compose.data.remote.parser.RutrackerParser::readCappedBody)
                        ?: return Result.Error(AppError.NetworkError.Generic("Empty response body"))
                val html = String(rawBytes, charset("windows-1251"))

                val dtoDetails =
                    parser.parseTopicDetails(html, topicId)
                        ?: run {
                            val check =
                                ParserVersionPolicy.checkBreakage(
                                    parserName = "topic_details_page",
                                    parserVersion = ParserVersionPolicy.TOPIC_PARSER_VERSION,
                                    resultCount = 0,
                                    query = "$topicId:$page",
                                    responseHtmlLength = html.length,
                                )
                            logger.w { ParserVersionPolicy.formatBreakageLog(check) }
                            return Result.Error(
                                AppError.ParsingError.Generic("Failed to parse topic details"),
                            )
                        }

                val domainDetails = dtoDetails.toDomain()

                if (domainDetails.isValid() || (page > 1 && domainDetails.isValidForPagination())) {
                    Result.Success(domainDetails)
                } else {
                    Result.Error(
                        AppError.ParsingError.Generic("Topic details failed validation"),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.Error(e.toAppError())
            }
        }

        override fun searchAudiobooksFlow(
            query: String,
            forumIds: String?,
            sort: SearchSortOrder,
            filters: SearchFilters,
        ): Flow<Result<List<RutrackerSearchResult>, AppError>> =
            flow {
                try {
                    val indexSize = offlineSearchDao.getTopicCount()

                    if (indexSize > 0) {
                        val sqlBuilder = StringBuilder("SELECT t.* FROM cached_topics t WHERE ")
                        val args = ArrayList<Any>()
                        val tokens =
                            query
                                .trim()
                                .split(Regex("\\s+"))
                                .filter { it.isNotEmpty() }
                                .take(8) // each word adds up to 10 bound args; SQLite caps them

                        if (tokens.isEmpty()) {
                            emit(Result.Success(emptyList()))
                            return@flow
                        }

                        appendTokenConditions(sqlBuilder, args, tokens)

                        sqlBuilder.append(" AND ${filters.toWhere()} ORDER BY ${sort.toOrderBy()} LIMIT 200")

                        val simpleQuery =
                            androidx.sqlite.db.SimpleSQLiteQuery(
                                sqlBuilder.toString(),
                                args.toArray(),
                            )

                        emitAll(
                            offlineSearchDao
                                .searchIndexedTopicsRaw(simpleQuery)
                                .map { entities ->
                                    val dtoResults = entities.map { it.toSearchResult() }
                                    val domainResults = dtoResults.toDomainFromIndex()
                                    Result.Success(domainResults)
                                },
                        )
                    } else {
                        emit(Result.Success(emptyList()))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emit(Result.Error(e.toAppError()))
                }
            }

        /**
         * Every word must match the title or the author, in any of its forms ([SearchTokenPatterns]: case variants
         * and, for a Latin word, its Russian transliteration).
         */
        private fun appendTokenConditions(
            sql: StringBuilder,
            args: MutableList<Any>,
            tokens: List<String>,
        ) {
            tokens.forEachIndexed { index, token ->
                if (index > 0) sql.append(" AND ")
                val patterns = SearchTokenPatterns.of(token)
                sql.append(patterns.joinToString(" OR ", "(", ")") { "title LIKE ? ESCAPE '\\' OR author LIKE ? ESCAPE '\\'" })
                patterns.forEach {
                    args.add(it)
                    args.add(it)
                }
            }
        }

        override suspend fun getRecentTopics(
            limit: Int,
            offset: Int,
        ): Result<List<RutrackerSearchResult>, AppError> =
            try {
                val entities = offlineSearchDao.getRecentTopics(limit, offset)
                Result.Success(entities.map { it.toSearchResult() }.toDomainFromIndex())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.Error(e.toAppError())
            }

        override suspend fun getPopularTopics(
            limit: Int,
            sort: SearchSortOrder,
            filters: SearchFilters,
        ): Result<List<RutrackerSearchResult>, AppError> =
            try {
                val entities =
                    offlineSearchDao.searchIndexedTopicsFtsRaw(
                        androidx.sqlite.db.SimpleSQLiteQuery(
                            "SELECT t.* FROM cached_topics t WHERE ${filters.toWhere()} ORDER BY ${sort.toOrderBy()} LIMIT ?",
                            arrayOf<Any>(limit),
                        ),
                    )
                Result.Success(entities.map { it.toSearchResult() }.toDomainFromIndex())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.Error(e.toAppError())
            }

        override suspend fun getIndexCategories(): List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount> =
            try {
                offlineSearchDao.getCategoryCounts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w { "Index categories unavailable: ${e.message}" }
                emptyList()
            }

        override suspend fun browseIndexCategory(
            category: String,
            query: String,
            limit: Int,
            offset: Int,
            sort: SearchSortOrder,
            filters: SearchFilters,
        ): List<RutrackerSearchResult> =
            try {
                val entities =
                    if (query.isBlank()) {
                        offlineSearchDao.searchIndexedTopicsFtsRaw(
                            androidx.sqlite.db.SimpleSQLiteQuery(
                                "SELECT t.* FROM cached_topics t WHERE t.category = ? AND ${filters.toWhere()} " +
                                    "ORDER BY ${sort.toOrderBy()} LIMIT ? OFFSET ?",
                                arrayOf<Any>(category, limit, offset),
                            ),
                        )
                    } else {
                        try {
                            offlineSearchDao.searchIndexedTopicsFtsRaw(
                                androidx.sqlite.db.SimpleSQLiteQuery(
                                    "SELECT t.* FROM cached_topics t " +
                                        "JOIN topics_fts ON topics_fts.rowid = t.rowid " +
                                        "WHERE topics_fts MATCH ? AND t.category = ? AND ${filters.toWhere()} " +
                                        "ORDER BY ${sort.toOrderBy("bm25(topics_fts), t.seeders DESC")} LIMIT ? OFFSET ?",
                                    arrayOf<Any>(
                                        com.jabook.app.jabook.compose.data.remote.repository.RutrackerRepository
                                            .toFtsQuery(query),
                                        category,
                                        limit,
                                        offset,
                                    ),
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // No FTS table (older index): plain substring match.
                            logger.w { "FTS5 category search failed, falling back to LIKE: ${e.message}" }
                            val sql = StringBuilder("SELECT t.* FROM cached_topics t WHERE t.category = ? AND ${filters.toWhere()} AND ")
                            val args = arrayListOf<Any>(category)
                            appendTokenConditions(sql, args, query.trim().split(Regex("\\s+")).take(8))
                            sql.append(" ORDER BY ${sort.toOrderBy()} LIMIT ? OFFSET ?")
                            args.add(limit)
                            args.add(offset)
                            offlineSearchDao.searchIndexedTopicsFtsRaw(
                                androidx.sqlite.db.SimpleSQLiteQuery(sql.toString(), args.toArray()),
                            )
                        }
                    }
                entities.map { it.toSearchResult() }.toDomainFromIndex()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e({ "Index category '$category' failed: ${e.message}" }, e)
                emptyList()
            }
    }

/** Topic card built from the offline index (no network): the fields the snapshot carries, the rest empty. */

/** Parenthesized notes and a " / translated title" tail in RuTracker titles. */
private val TITLE_NOISE = Regex("""\([^()]*\)|\s/\s.*$""")

private val BITRATE = Regex("""\d{2,3}(?:-\d{2,3})?\s*kbps""", RegexOption.IGNORE_CASE)
private val CODEC = Regex("""\b(MP3|M4B|M4A|AAC|FLAC|OGG|OPUS)\b""", RegexOption.IGNORE_CASE)
private val YEAR = Regex("""\b(?:19|20)\d{2}\b""")

// "Год выпуска: 2018 Фамилия автора: …" — a field list stored by older snapshots, not an annotation.
private val INLINE_FIELD = Regex("""(?:^|[.;\s])[А-ЯЁ][а-яё]+(?: [а-яё]+)?: """)

internal fun annotationOrNull(text: String?): String? = text?.takeIf { it.isNotBlank() && INLINE_FIELD.findAll(it).count() < 3 }

/** Topic card built from the offline index (no network): index fields plus what the RuTracker title itself encodes. */
internal fun com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity.toOfflineTopicDetails(): RutrackerTopicDetails {
    val titleDetails =
        com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
            .parse(title)
            .details
    return RutrackerTopicDetails(
        topicId = topicId,
        title = title,
        author = author.ifBlank { null },
        // The narrator leads the bracket block ("[Литвинов Иван, 2005, MP3]"); a year or bitrate there means none.
        performer = narrator ?: titleDetails.firstOrNull()?.takeIf { detail -> detail.none(Char::isDigit) },
        category = category,
        size = size,
        seeders = seeders,
        leechers = leechers,
        magnetUrl = magnetUrl,
        torrentUrl = torrentUrl.orEmpty(),
        coverUrl = coverUrl,
        genres =
            genre
                ?.split(',')
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                .orEmpty(),
        addedDate = null,
        duration = duration,
        bitrate = BITRATE.find(title)?.value,
        audioCodec = CODEC.find(title)?.value?.uppercase(),
        description = annotationOrNull(description),
        relatedBooks = emptyList(),
        year = releaseYear ?: titleDetails.firstNotNullOfOrNull { YEAR.find(it)?.value },
        registeredAtEpochSec = topicDate?.div(1000),
    )
}

// RutrackerParser's value for a page without a size.
private const val UNKNOWN_SIZE = "Unknown"

/** Live page details with every empty field filled from the index entry (the page wins where it has a value). */
internal fun RutrackerTopicDetails.withIndexFallback(
    cached: com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity?,
): RutrackerTopicDetails {
    val pageYear = (allMetadata["Год выпуска"] ?: allMetadata["year"])?.let { YEAR.find(it)?.value }
    val index = cached?.toOfflineTopicDetails() ?: return copy(year = year ?: pageYear)
    // The guest page has neither the size nor the peer counts
    val hasTorrentInfo = size.isNotBlank() && size != UNKNOWN_SIZE
    return copy(
        size = if (hasTorrentInfo) size else index.size,
        seeders = if (hasTorrentInfo) seeders else index.seeders,
        leechers = if (hasTorrentInfo) leechers else index.leechers,
        author = author?.takeIf(String::isNotBlank) ?: index.author,
        performer = performer?.takeIf(String::isNotBlank) ?: index.performer,
        magnetUrl = magnetUrl ?: index.magnetUrl,
        coverUrl = coverUrl?.takeIf(String::isNotBlank) ?: index.coverUrl,
        genres = genres.ifEmpty { index.genres },
        duration = duration?.takeIf(String::isNotBlank) ?: index.duration,
        bitrate = bitrate?.takeIf(String::isNotBlank) ?: index.bitrate,
        audioCodec = audioCodec?.takeIf(String::isNotBlank) ?: index.audioCodec,
        description = annotationOrNull(description) ?: index.description,
        year = year ?: pageYear ?: index.year,
        registeredAtEpochSec = registeredAtEpochSec ?: index.registeredAtEpochSec,
    )
}

// A refused topic page (RuTracker challenge for guests) pauses topic-page cover lookups for this long.
private const val HTTP_FORBIDDEN = 403
private const val TOPIC_REFUSED_COOLDOWN_MS = 5 * 60_000L
