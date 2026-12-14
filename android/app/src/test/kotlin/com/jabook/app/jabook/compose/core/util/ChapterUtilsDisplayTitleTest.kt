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

package com.jabook.app.jabook.compose.core.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChapterUtilsDisplayTitleTest {
    private fun title(
        raw: String?,
        index: Int = 4,
    ) = ChapterUtils.displayTitle(raw, index, "Глава")

    @Test
    fun `file-name codes without words become the chapter number in the book`() {
        assertThat(title("gl01-01")).isEqualTo("Глава 5")
        assertThat(title("CD1_03.mp3")).isEqualTo("Глава 5")
        assertThat(title("01")).isEqualTo("Глава 5")
        assertThat(title("")).isEqualTo("Глава 5")
        assertThat(title(null)).isEqualTo("Глава 5")
    }

    @Test
    fun `generic prefixes keep their own number and any real suffix`() {
        assertThat(title("Track 05")).isEqualTo("Глава 5")
        assertThat(title("Chapter 12")).isEqualTo("Глава 12")
        assertThat(title("Гл.3 Начало")).isEqualTo("Глава 3. Начало")
    }

    @Test
    fun `real titles are kept, numbering noise around them dropped`() {
        assertThat(title("Пролог")).isEqualTo("Пролог")
        assertThat(title("01 - Пролог")).isEqualTo("Пролог")
        assertThat(title("03_Epilogue.mp3")).isEqualTo("Epilogue")
        assertThat(title("Часть 1")).isEqualTo("Часть 1")
        assertThat(title("Глава 1. Начало")).isEqualTo("Глава 1. Начало")
    }

    @Test
    fun `normalization off keeps worded titles raw but still replaces bare file codes`() {
        assertThat(ChapterUtils.displayTitle("01 - Пролог", 0, "Глава", normalizeEnabled = false)).isEqualTo("01 - Пролог")
        assertThat(ChapterUtils.displayTitle("gl01-01", 0, "Глава", normalizeEnabled = false)).isEqualTo("Глава 1")
        // The scanner's English stand-in for an untitled file follows the UI language even with normalization off.
        assertThat(ChapterUtils.displayTitle("Chapter 1", 0, "Глава", normalizeEnabled = false)).isEqualTo("Глава 1")
    }
}
