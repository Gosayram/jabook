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

package com.jabook.app.jabook.compose.feature.festive

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GarlandProgressTest {
    @Test
    fun `quarter progress lights the start edge in both directions`() {
        // LTR: the left quarter is lit.
        assertThat(isGarlandBulbLit(x = 20f, width = 100f, progress = 0.25f, rtl = false)).isTrue()
        assertThat(isGarlandBulbLit(x = 80f, width = 100f, progress = 0.25f, rtl = false)).isFalse()
        // RTL: the right quarter is lit, where the seek handle is.
        assertThat(isGarlandBulbLit(x = 80f, width = 100f, progress = 0.25f, rtl = true)).isTrue()
        assertThat(isGarlandBulbLit(x = 20f, width = 100f, progress = 0.25f, rtl = true)).isFalse()
    }

    @Test
    fun `zero width lights nothing`() {
        assertThat(isGarlandBulbLit(x = 0f, width = 0f, progress = 1f, rtl = false)).isFalse()
    }
}
