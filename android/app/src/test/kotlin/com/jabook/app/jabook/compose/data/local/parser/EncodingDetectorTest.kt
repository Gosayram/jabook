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

package com.jabook.app.jabook.compose.data.local.parser

import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class EncodingDetectorTest {
    private val detector = EncodingDetector(NoOpLoggerFactory)

    @Test
    fun `readable Russian titles stay as they are`() {
        listOf(
            "01 тихая",
            "02 шумная",
            "03 громкая",
            "01 глава",
            "12 шум дыма",
            "07 - эхо",
            "глава 5",
            "Глава 12",
            "01. Пролог",
            "003 ЭПИЛОГ",
            "ДВОЙНИК РОДА. НАЧАЛО ПУТИ",
        ).forEach { assertEquals(it, detector.fixGarbledText(it).first) }
    }

    @Test
    fun `windows-1251 text read as latin is still repaired`() {
        listOf("Глава первая", "Мастер и Маргарита", "01 Пролог").forEach {
            val garbled = String(it.toByteArray(Charset.forName("windows-1251")), Charsets.ISO_8859_1)
            assertEquals(it, detector.fixGarbledText(garbled).first)
        }
    }
}
