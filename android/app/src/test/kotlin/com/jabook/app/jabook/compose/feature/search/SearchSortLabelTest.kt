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

import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** The search sort menu shows a translated label, not the enum name, for every order. */
class SearchSortLabelTest {
    @Test
    fun `every sort order has its own label`() {
        val labels = SearchSortOrder.entries.map { it.labelRes() }
        assertEquals(SearchSortOrder.entries.size, labels.toSet().size)
    }
}
