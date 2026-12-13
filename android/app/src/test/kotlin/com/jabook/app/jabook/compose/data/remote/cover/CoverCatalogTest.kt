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

import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.data.worker.CoverCatalogWorker
import org.junit.Test

class CoverCatalogTest {
    private val dump =
        sequenceOf(
            "source\tkind\ttitle\tauthor\tpage_url\tcover_url",
            "litres.com\taudiobook\tСтратег из ниоткуда\tМихаил Атаманов\thttps://litres.com/a/1\thttps://cdn.litres.ru/pub/c/cover_h400/73433268",
            "litres.com\taudiobook\tМастер и Маргарита\tМихаил Булгаков, Михаил Горевой, Литрес Классика\thttps://litres.com/a/2\t" +
                "https://cdn.litres.com/pub/c/cover/74812206.jpg",
            "broken line without tabs",
            "patephone.com\taudiobook\t\tНет названия\thttps://p/3\thttps://c/3.jpg",
            "x\taudiobook\tНе https\tАвтор\thttps://p/4\thttp://c/4.jpg",
        )

    @Test
    fun `parses valid rows, skips broken, untitled and non-https ones`() {
        val rows = CoverCatalog.parseTsv(dump, CoverCatalog.KIND_AUDIOBOOK)

        assertThat(rows.map { it.title }).containsExactly("Стратег из ниоткуда", "Мастер и Маргарита").inOrder()
        assertThat(rows[0].titleKey).isEqualTo("стратег из ниоткуда")
        assertThat(rows[0].authorKey).isEqualTo("михаил атаманов")
        // The ~450 KB litres original is swapped for its 400 px cover.
        assertThat(rows[1].coverUrl).isEqualTo("https://cdn.litres.ru/pub/c/cover_h400/74812206")
    }

    @Test
    fun `columns are found by the header, so added columns do not break the dump`() {
        val wider =
            sequenceOf(
                "source\tkind\ttitle\tauthor\tpage_url\tcover_url\tdescription\treleased\tnarrator\tgenre",
                "akniga.org\taudiobook\tСтратег из ниоткуда\tМихаил Атаманов\thttps://p/1\thttps://c/1.jpg\tКороткая аннотация\t2024\t" +
                    "Иван Чабан\tФантастика, фэнтези",
            )
        val parsed = CoverCatalog.parseTsv(wider, CoverCatalog.KIND_AUDIOBOOK)
        assertThat(parsed.map { it.coverUrl }).containsExactly("https://c/1.jpg")
        assertThat(parsed.single().narratorKey).isEqualTo("иван чабан")
        assertThat(parsed.single().description).isEqualTo("Короткая аннотация")
        assertThat(parsed.single().genre).isEqualTo("Фантастика, фэнтези")
        assertThat(CoverCatalog.parseTsv(sequenceOf("a\tb\tc", "1\t2\t3"), CoverCatalog.KIND_BOOK)).isEmpty()
    }

    @Test
    fun `author lists split into people and the longest name words search the catalog`() {
        assertThat(CoverCatalog.splitAuthors("Михаил Булгаков, Михаил Горевой, Литрес Классика"))
            .containsExactly("Михаил Булгаков", "Михаил Горевой", "Литрес Классика")
        assertThat(CoverCatalog.splitAuthors("Виктор Молотов and others")).containsExactly("Виктор Молотов")
        // RuTracker's "Surname Name Patronymic" still reaches the catalog's "Name Surname".
        assertThat(CoverCatalog.authorTokens("Булгаков Михаил Афанасьевич")).contains("булгаков")
        assertThat(CoverCatalog.authorTokens("")).isEmpty()
    }

    @Test
    fun `a matching title and author is accepted, another author's book is not`() {
        val rows = CoverCatalog.parseTsv(dump, CoverCatalog.KIND_AUDIOBOOK)
        val strateg = rows[0]
        assertThat(
            CoverMatchPolicy.isAcceptable(
                strateg.title,
                CoverCatalog.splitAuthors(strateg.author),
                "Стратег из ниоткуда",
                "Атаманов Михаил",
            ),
        ).isTrue()
        assertThat(
            CoverMatchPolicy.isAcceptable(strateg.title, CoverCatalog.splitAuthors(strateg.author), "Стратег из ниоткуда", "Иванов Пётр"),
        ).isFalse()
    }

    @Test
    fun `checksum file maps dumps to lowercase hashes and ignores junk`() {
        val hashA = "1b9094495b734199e38a890fbbb974f44337ee3c79cf256df95bdd243c3cda43"
        val sums =
            CoverCatalogWorker.parseSha256Sums(
                "$hashA  books.tsv.gz\n${hashA.uppercase()} *audiobooks.tsv.gz\nnot a hash  x.gz\n",
            )
        assertThat(sums).containsExactly("books.tsv.gz", hashA, "audiobooks.tsv.gz", hashA)
        assertThat(CoverCatalogWorker.sha256Hex("abc".toByteArray()))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun `the edition read by the narrator wins, otherwise audiobook art beats print`() =
        kotlinx.coroutines.test.runTest {
            fun row(
                id: Long,
                kind: String,
                narrator: String,
                cover: String,
            ) = com.jabook.app.jabook.compose.data.local.entity.CoverCatalogEntity(
                id = id,
                kind = kind,
                title = "Мастер и Маргарита",
                author = "Михаил Булгаков",
                titleKey = "мастер и маргарита",
                authorKey = "михаил булгаков",
                coverUrl = cover,
                narratorKey = narrator,
            )
            val rows =
                listOf(
                    row(1, CoverCatalog.KIND_BOOK, "", "https://c/print.jpg"),
                    row(2, CoverCatalog.KIND_AUDIOBOOK, "михаил горевой", "https://c/gorevoy.jpg"),
                    row(3, CoverCatalog.KIND_AUDIOBOOK, "иван литвинов", "https://c/litvinov.jpg"),
                )
            val dao =
                object : com.jabook.app.jabook.compose.data.local.dao.CoverCatalogDao {
                    override suspend fun insertAll(rows: List<com.jabook.app.jabook.compose.data.local.entity.CoverCatalogEntity>) = Unit

                    override suspend fun deleteKind(kind: String) = Unit

                    override suspend fun findByAuthorToken(token: String) = rows.filter { token in it.authorKey }

                    override suspend fun findByTitleKey(titleKey: String) = rows.filter { it.titleKey == titleKey }

                    override suspend fun count() = rows.size

                    override suspend fun hasKind(kind: String) = rows.any { it.kind == kind }
                }
            val catalog = CoverCatalog(dao)

            assertThat(
                catalog.lookup("Мастер и Маргарита", "Булгаков Михаил", narrator = "Литвинов Иван"),
            ).isEqualTo("https://c/litvinov.jpg")
            // No narrator known: an audiobook edition over the print cover.
            assertThat(catalog.lookup("Мастер и Маргарита", "Булгаков Михаил")).isNotEqualTo("https://c/print.jpg")
        }

    @Test
    fun `a RuTracker series title yields the book title for a second lookup`() {
        assertThat(CoverCatalog.seriesBookTitle("Святые грешники 03, Скандальный")).isEqualTo("Скандальный")
        assertThat(CoverCatalog.seriesBookTitle("Работа над ошибками. Книга 1. Шанс")).isEqualTo("Шанс")
        // A trailing volume number or no number: nothing to strip.
        assertThat(CoverCatalog.seriesBookTitle("Ревизор: возвращение в СССР 66")).isNull()
        assertThat(CoverCatalog.seriesBookTitle("Мастер и Маргарита")).isNull()
    }
}
