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

import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount
import org.junit.Test

class IndexCategoryOrderTest {
    @Test
    fun `genres come first and catch-all buckets last, whatever their size`() {
        val sorted =
            IndexCategoryOrder
                .sort(
                    listOf(
                        IndexCategoryCount("Rutor: аудиокниги", 21_000),
                        IndexCategoryCount("Разное", 9_000),
                        IndexCategoryCount("Новый подфорум", 50),
                        IndexCategoryCount("Зарубежные детективы, приключения, триллеры, боевики", 4_000),
                        IndexCategoryCount("Российская фантастика, фэнтези, мистика, ужасы, фанфики", 8_000),
                    ),
                ).map { it.name }

        assertThat(sorted)
            .containsExactly(
                "Российская фантастика, фэнтези, мистика, ужасы, фанфики",
                "Зарубежные детективы, приключения, триллеры, боевики",
                "Новый подфорум",
                "Rutor: аудиокниги",
                "Разное",
            ).inOrder()
    }
}
