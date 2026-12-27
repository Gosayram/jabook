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

import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import org.junit.Test

class TopicDetailsMergeTest {
    private val indexed =
        CachedTopicEntity(
            topicId = "1",
            title = "Глуховский Дмитрий - Метро 2033 [Алексей Данков, 2020, 80 kbps, MP3]",
            author = "Глуховский Дмитрий",
            category = "Российская фантастика",
            size = "673.0 MB",
            seeders = 63,
            leechers = 3,
            magnetUrl = "magnet:?xt=urn:btih:abc",
            coverUrl = "https://k/1.jpg",
            description = "Они живут в московской подземке.",
            genre = "Фантастика, Постапокалипсис",
            duration = "21:51:42",
        )

    @Test
    fun `offline card carries every index field and what the title encodes`() {
        val card = indexed.toOfflineTopicDetails()

        assertThat(card.performer).isEqualTo("Алексей Данков")
        assertThat(card.year).isEqualTo("2020")
        assertThat(card.bitrate).isEqualTo("80 kbps")
        assertThat(card.audioCodec).isEqualTo("MP3")
        assertThat(card.duration).isEqualTo("21:51:42")
        assertThat(card.genres).containsExactly("Фантастика", "Постапокалипсис").inOrder()
        assertThat(card.coverUrl).isEqualTo("https://k/1.jpg")
    }

    @Test
    fun `RuTracker registration date is kept apart from the book's year`() {
        val card = indexed.copy(topicDate = 1_530_230_400_000L).toOfflineTopicDetails()

        assertThat(card.registeredAtEpochSec).isEqualTo(1_530_230_400L)
        assertThat(card.year).isEqualTo("2020")
        assertThat(card.copy(registeredAtEpochSec = null).withIndexFallback(indexed.copy(topicDate = 1_000L)).registeredAtEpochSec)
            .isEqualTo(1L)
        assertThat(
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .formatDate(1_530_230_400L, java.util.Locale.US),
        ).contains("2018")
        assertThat(
            com.jabook.app.jabook.compose.core.util.UiFormatters
                .formatDate(0L, java.util.Locale.US),
        ).isNull()
    }

    @Test
    fun `old field-list descriptions are not shown as an annotation`() {
        assertThat(annotationOrNull("Аврора Год выпуска: 2018 Фамилия автора: Робинсон Имя автора: Ким Исполнитель: Суслов")).isNull()
        assertThat(annotationOrNull("Они живут в московской подземке. Наверху — заражённая радиацией пустыня.")).isNotNull()
    }

    @Test
    fun `index narrator wins over the title guess`() {
        assertThat(indexed.copy(narrator = "Данков Алексей").toOfflineTopicDetails().performer).isEqualTo("Данков Алексей")
    }

    @Test
    fun `live page keeps its values and gets the gaps from the index`() {
        val page =
            indexed.toOfflineTopicDetails().copy(
                performer = "Данков А.",
                coverUrl = null,
                description = "",
                duration = null,
                genres = emptyList(),
                year = null,
                allMetadata = mapOf("Год выпуска" to "2021 г."),
            )

        val merged = page.withIndexFallback(indexed)

        assertThat(merged.performer).isEqualTo("Данков А.")
        assertThat(merged.year).isEqualTo("2021")
        assertThat(merged.coverUrl).isEqualTo("https://k/1.jpg")
        assertThat(merged.description).isEqualTo("Они живут в московской подземке.")
        assertThat(merged.duration).isEqualTo("21:51:42")
        assertThat(merged.genres).hasSize(2)
        assertThat(page.withIndexFallback(null).year).isEqualTo("2021")
    }

    @Test
    fun `guest page without torrent info keeps size and peers of the index`() {
        val card = indexed.copy(size = "610 MB", seeders = 247, leechers = 13)
        val page = card.toOfflineTopicDetails()

        val guest = page.copy(size = "Unknown", seeders = 0, leechers = 0).withIndexFallback(card)
        assertThat(listOf(guest.size, guest.seeders, guest.leechers)).containsExactly("610 MB", 247, 13).inOrder()

        // A real page with no seeders is not overridden
        assertThat(page.copy(size = "611 MB", seeders = 0).withIndexFallback(card).seeders).isEqualTo(0)
    }
}
