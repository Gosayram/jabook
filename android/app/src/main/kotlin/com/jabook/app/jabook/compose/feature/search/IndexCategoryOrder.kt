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

package com.jabook.app.jabook.compose.feature.search

import com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount

/**
 * Order of the Search tab's categories: what most listeners come for first (fiction, detectives, classics), niche
 * shelves after, and catch-all buckets last. By size alone the mixed "Rutor: аудиокниги" (every Rutor release) and
 * "Разное" came first and pushed the genres off the visible chips.
 */
internal object IndexCategoryOrder {
    /** Name prefixes, most wanted first; a category matches the first prefix it starts with. */
    private val PREFERRED =
        listOf(
            "Российская фантастика",
            "Зарубежная фантастика",
            "Российские детективы",
            "Зарубежные детективы",
            "Русская литература",
            "Зарубежная литература",
            "Радиоспектакли",
            "Биографии",
            "История",
            "Любовно-фантастический",
            "Современные любовные",
            "Детская литература",
            "Сборники/разное Фантастика",
            "Учебная и научно-популярная",
            "Поэзия",
            "Бизнес",
            "Азиатская",
            "lossless",
            "Книги по медицине",
            "Православие",
            "Ислам",
            "Другие традиционные религии",
            "Нетрадиционные",
        )

    /** Catch-all buckets: shown after everything else, unknown new subforums included. */
    private val LAST = listOf("Rutor:", "Разное", "Некондиционные")

    fun sort(categories: List<IndexCategoryCount>): List<IndexCategoryCount> =
        categories.sortedWith(compareBy<IndexCategoryCount> { rank(it.name) }.thenByDescending { it.count })

    /** Position of a forum name in the order (lower comes first); also orders the forum picker in Settings. */
    fun rank(name: String): Int {
        val preferred = PREFERRED.indexOfFirst { name.startsWith(it, ignoreCase = true) }
        if (preferred >= 0) return preferred
        val last = LAST.indexOfFirst { name.startsWith(it, ignoreCase = true) }
        // A subforum added later (not listed): after the known genres, before the catch-alls.
        return if (last >= 0) PREFERRED.size + 1 + last else PREFERRED.size
    }
}
