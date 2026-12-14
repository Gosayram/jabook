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

import com.jabook.app.jabook.compose.data.local.dao.CoverCatalogDao
import com.jabook.app.jabook.compose.data.local.entity.CoverCatalogEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Covers from the public catalog of the audiobook_covers_parser project (litres, author.today, akniga, patephone,
 * knigavsluh, litnet, litrpg dumps), kept in Room by [com.jabook.app.jabook.compose.data.worker.CoverCatalogWorker].
 * A local lookup: no request to any site, so it goes before the remote sources.
 */
@Singleton
public class CoverCatalog
    @Inject
    constructor(
        private val dao: CoverCatalogDao,
    ) {
        /**
         * Best cover for [title] by [author] (accepted by [CoverMatchPolicy]), or null. Among accepted rows the edition
         * read by [narrator] wins (one book, several narrations, different covers), then the closer match, then
         * audiobook art over print.
         */
        public suspend fun lookup(
            title: String,
            author: String,
            narrator: String? = null,
        ): String? = lookupEntry(title, author, narrator)?.coverUrl

        /** The whole matched catalog row (cover, annotation, genre), chosen as in [lookup]. */
        public suspend fun lookupEntry(
            title: String,
            author: String,
            narrator: String? = null,
        ): CoverCatalogEntity? = lookupEntries(title, author, narrator).firstOrNull()

        /**
         * Annotation and genre for [title]: from the best accepted row that has them, but never from another
         * narrator's edition (a radio play's text and genre are not the plain reading's). Null fields when none fits.
         */
        public suspend fun lookupDetails(
            title: String,
            author: String,
            narrator: String? = null,
        ): Pair<String?, String?> {
            val narratorWords = authorTokens(narrator.orEmpty())
            val compatible =
                lookupEntries(title, author, narrator).filter { row ->
                    row.narratorKey.isBlank() || narratorWords.isEmpty() || narratorWords.any { it in row.narratorKey }
                }
            return compatible.firstOrNull { it.description.isNotBlank() }?.description to
                compatible.firstOrNull { it.genre.isNotBlank() }?.genre
        }

        /** Accepted rows, best first (narrator's edition, closer match, audiobook art). */
        private suspend fun lookupEntries(
            title: String,
            author: String,
            narrator: String?,
        ): List<CoverCatalogEntity> {
            val narratorWords = authorTokens(narrator.orEmpty())
            val tokens = authorTokens(author)
            val candidates =
                if (tokens.isEmpty()) {
                    listOfNotNull(title, seriesBookTitle(title)).flatMap { dao.findByTitleKey(CoverMatchPolicy.normalize(it)) }
                } else {
                    tokens.flatMap { dao.findByAuthorToken(it) }.distinctBy { it.id }
                }

            fun accepted(query: String) =
                candidates.mapNotNull { row ->
                    val authors = splitAuthors(row.author)
                    if (CoverMatchPolicy.isAcceptable(row.title, authors, query, author)) {
                        row to CoverMatchPolicy.score(row.title, authors, query, author)
                    } else {
                        null
                    }
                }
            // RuTracker names series books "Серия 03, Название"; catalogs list the book as "Название". The volume number
            // then disagrees and the full title matches nothing, so the book title alone gets a second try.
            val matches = accepted(title).ifEmpty { seriesBookTitle(title)?.let(::accepted).orEmpty() }
            return matches
                .sortedWith(
                    compareByDescending<Pair<CoverCatalogEntity, Float>> { (row, _) -> narratorWords.any { it in row.narratorKey } }
                        .thenByDescending { it.second }
                        .thenByDescending { it.first.kind == KIND_AUDIOBOOK },
                ).map { it.first }
        }

        public companion object {
            public const val KIND_AUDIOBOOK: String = "audiobook"
            public const val KIND_BOOK: String = "book"

            // 3: short surnames (Шэн, Ким, Ли) are the whole name to search by.
            private const val MIN_TOKEN = 3
            private const val MAX_DESCRIPTION = 2_000
            private const val MAX_GENRE = 80
            private const val MAX_TOKENS = 3

            // A dump's author is "author, narrator, publisher" or "X and others".
            private val AUTHOR_SEPARATORS = Regex(",|;| and others| and | и ")

            // cdn.litres.com/pub/c/cover/ID.jpg redirects to a ~450 KB original; cover_h400 is the ~80 KB size.
            private val LITRES_FULL_COVER = Regex("""^https?://cdn\.litres\.(?:com|ru)/pub/c/cover/(\d+)\.jpg$""")

            internal fun splitAuthors(author: String): List<String> =
                author.split(AUTHOR_SEPARATORS).map(String::trim).filter(String::isNotEmpty)

            private val SERIES_BOOK = Regex("""^.+?\s\d{1,3}[.,:]\s*(.{4,})$""")

            /** "Святые грешники 03, Скандальный" -> "Скандальный"; null when the title has no series number. */
            internal fun seriesBookTitle(title: String): String? =
                SERIES_BOOK
                    .matchEntire(title.trim())
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.takeIf { it.any(Char::isLetter) }

            /** Longest name words first: "Михаил Афанасьевич Булгаков" also finds "Михаил Булгаков". */
            internal fun authorTokens(author: String): List<String> =
                CoverMatchPolicy
                    .normalize(author)
                    .split(' ')
                    .filter { it.length >= MIN_TOKEN }
                    .distinct()
                    .sortedByDescending(String::length)
                    .take(MAX_TOKENS)

            internal fun normalizeCoverUrl(url: String): String =
                LITRES_FULL_COVER.matchEntire(url)?.let { "https://cdn.litres.ru/pub/c/cover_h400/${it.groupValues[1]}" } ?: url

            /**
             * Rows of one dump. Columns are found by the header names (`title`, `author`, `cover_url`): the dump
             * gained `description`, `released`, `narrator` after launch, and a fixed six-column layout read nothing.
             * A dump without those columns, rows with a blank title or a non-https cover are skipped.
             */
            internal fun parseTsv(
                lines: Sequence<String>,
                kind: String,
            ): List<CoverCatalogEntity> = parseTsvRows(lines, kind).toList()

            /**
             * Rows of one dump, read lazily: the books dump with descriptions runs to a few hundred MB as objects, more
             * than a 2 GB phone's whole heap (192 MB) - it crashed the app on first start (OutOfMemoryError).
             */
            internal fun parseTsvRows(
                lines: Sequence<String>,
                kind: String,
            ): Sequence<CoverCatalogEntity> =
                sequence {
                    val iterator = lines.iterator()
                    if (!iterator.hasNext()) return@sequence
                    val header =
                        iterator
                            .next()
                            .trimEnd('\r')
                            .split('\t')
                            .map(String::trim)
                    val titleAt = header.indexOf("title")
                    val authorAt = header.indexOf("author")
                    val coverAt = header.indexOf("cover_url")
                    val narratorAt = header.indexOf("narrator") // optional, added later
                    val descriptionAt = header.indexOf("description")
                    val genreAt = header.indexOf("genre")
                    if (titleAt < 0 || authorAt < 0 || coverAt < 0) return@sequence
                    val needed = maxOf(titleAt, authorAt, coverAt)
                    while (iterator.hasNext()) {
                        val cols = iterator.next().trimEnd('\r').split('\t')
                        if (cols.size <= needed) continue
                        val title = cols[titleAt].trim()
                        val author = cols[authorAt].trim()
                        val cover = cols[coverAt].trim()
                        if (title.isEmpty() || !cover.startsWith("https://")) continue
                        yield(
                            CoverCatalogEntity(
                                kind = kind,
                                title = title,
                                author = author,
                                titleKey = CoverMatchPolicy.normalize(title),
                                authorKey = CoverMatchPolicy.normalize(author),
                                coverUrl = normalizeCoverUrl(cover),
                                narratorKey = cols.getOrNull(narratorAt)?.let(CoverMatchPolicy::normalize).orEmpty(),
                                description =
                                    cols
                                        .getOrNull(descriptionAt)
                                        ?.trim()
                                        ?.take(MAX_DESCRIPTION)
                                        .orEmpty(),
                                genre =
                                    cols
                                        .getOrNull(genreAt)
                                        ?.trim()
                                        ?.take(MAX_GENRE)
                                        .orEmpty(),
                            ),
                        )
                    }
                }
        }
    }
