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

package com.jabook.app.jabook.compose.data.remote.mapper

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RutrackerMapperTest {
    @Test
    fun `leading author and separator are dropped from the title`() {
        assertThat(stripAuthorPrefix("Пелевин Виктор - Возвращение", "Пелевин Виктор")).isEqualTo("Возвращение")
        assertThat(stripAuthorPrefix("Вейер Энди – Марсианин", "Вейер Энди")).isEqualTo("Марсианин")
        assertThat(stripAuthorPrefix("пелевин виктор: Омон Ра", "Пелевин Виктор")).isEqualTo("Омон Ра")
    }

    @Test
    fun `title is kept when it does not start with the author plus a separator`() {
        assertThat(stripAuthorPrefix("Возвращение", "Пелевин Виктор")).isEqualTo("Возвращение")
        assertThat(stripAuthorPrefix("Пелевин Викторович - X", "Пелевин Виктор")).isEqualTo("Пелевин Викторович - X")
        assertThat(stripAuthorPrefix("Пелевин Виктор - ", "Пелевин Виктор")).isEqualTo("Пелевин Виктор - ")
        assertThat(stripAuthorPrefix("Any", "")).isEqualTo("Any")
    }
}
