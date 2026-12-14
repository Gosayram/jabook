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
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class SearchTokenPatternsTest {
    /** SQL LIKE (case-sensitive, as SQLite is for Cyrillic): `%` = any run of characters. */
    private fun like(
        pattern: String,
        text: String,
    ): Boolean = Regex(Regex.escape(pattern).replace("%", "\\E.*\\Q")).matches(text)

    private fun finds(
        query: String,
        title: String,
    ) = SearchTokenPatterns.of(query).any { like(it, title) }

    @Test
    fun `latin author names find their russian titles`() {
        val cases =
            mapOf(
                "Lukyanenko" to "Лукьяненко Сергей - Ночной дозор",
                "dostoevsky" to "Достоевский Фёдор - Идиот",
                "Tolstoy" to "Толстой Лев - Война и мир",
                "Chekhov" to "Чехов Антон - Рассказы",
                "Strugatskie" to "Стругацкие - Пикник на обочине",
                "Pelevin" to "Пелевин Виктор - Возвращение Синей Бороды",
                "Zamyatin" to "Замятин Евгений - Мы",
                "Fyodor" to "Федор Михайлович",
            )
        cases.forEach { (query, title) -> assertWithMessage(query).that(finds(query, title)).isTrue() }
    }

    @Test
    fun `russian words match regardless of case`() {
        assertThat(finds("лукьяненко", "Лукьяненко Сергей")).isTrue()
        assertThat(finds("ДОЗОР", "Ночной дозор")).isTrue()
    }

    @Test
    fun `wildcards typed by the user stay literal`() {
        assertThat(SearchTokenPatterns.of("100%")).contains("%100\\%%")
        assertThat(finds("100%", "1000 лет")).isFalse()
    }
}
