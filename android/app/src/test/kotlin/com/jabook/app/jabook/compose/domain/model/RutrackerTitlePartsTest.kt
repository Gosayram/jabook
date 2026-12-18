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

package com.jabook.app.jabook.compose.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RutrackerTitlePartsTest {
    @Test
    fun `splits author, title and narrator block`() {
        val parts =
            RutrackerTitleParts.parse(
                "Стругацкий Аркадий, Стругацкий Борис - Пикник на обочине [Арестович Алексей, 2023, 128 kbps, MP3]",
            )
        assertEquals("Стругацкий Аркадий, Стругацкий Борис", parts.author)
        assertEquals("Пикник на обочине", parts.title)
        assertEquals(listOf("Арестович Алексей", "2023", "128 kbps"), parts.details)
    }

    @Test
    fun `en dash separator and block without narrator`() {
        val parts = RutrackerTitleParts.parse("Панежин Евгений – Проклятая заимка [2025, 128 kbps, MP3]")
        assertEquals("Панежин Евгений", parts.author)
        assertEquals("Проклятая заимка", parts.title)
        assertEquals(listOf("2025", "128 kbps"), parts.details)
    }

    @Test
    fun `legacy title without brackets moves the year tail into details`() {
        val parts = RutrackerTitleParts.parse("Михаил Булгаков – Мастер и Маргарита Иван Литвинов, 2008, 160 kbps, MP3")
        assertEquals("Михаил Булгаков", parts.author)
        assertEquals("Мастер и Маргарита Иван Литвинов", parts.title)
        assertEquals(listOf("2008", "160 kbps"), parts.details)
    }

    @Test
    fun `title without any metadata stays whole`() {
        val parts = RutrackerTitleParts.parse("Просто название")
        assertNull(parts.author)
        assertEquals("Просто название", parts.title)
        assertEquals(emptyList<String>(), parts.details)
    }

    @Test
    fun `hyphenated word is not an author separator`() {
        val parts = RutrackerTitleParts.parse("Санкт-Петербург [2001]")
        assertNull(parts.author)
        assertEquals("Санкт-Петербург", parts.title)
    }

    @Test
    fun `a series name repeated as the book name collapses to one`() {
        val parts =
            RutrackerTitleParts.parse(
                "Винтеркей Серж - Ревизор: возвращение в СССР 66, Ревизор: возвращение в СССР 66 [Сергей Уделов, 2026]",
            )
        assertEquals("Ревизор: возвращение в СССР 66", parts.title)
        // Different series and book names stay as they are.
        assertEquals("Метро, Книга 2", RutrackerTitleParts.parse("Метро, Книга 2").title)
    }

    @Test
    fun `title with the author already stripped keeps its inner dash`() {
        // Search results arrive without the "Author - " prefix; the dash inside the title is not a separator.
        val parts =
            RutrackerTitleParts.parse(
                "Снайпер 1, Снайпер. Призрак Сталинграда – 1 [Григорий Метелица, 2026, 96 kbps, MP3]",
                knownAuthor = "Дамиров Рафаэль",
            )
        assertNull(parts.author)
        assertEquals("Снайпер 1, Снайпер. Призрак Сталинграда – 1", parts.title)
        // Still split when the prefix is that author.
        assertEquals(
            "Снайпер 1",
            RutrackerTitleParts.parse("Дамиров Рафаэль - Снайпер 1 [2026]", knownAuthor = "Дамиров Рафаэль").title,
        )
    }
}
