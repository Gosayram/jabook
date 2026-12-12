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
import kotlin.random.Random

class SnowFieldTest {
    private val field = SnowField(Random(42))

    @Test
    fun `depths are sorted so near flakes draw last, and most of the field is far`() {
        val depths = field.z.toList()
        assertThat(depths).isInOrder()
        assertThat(depths.count { it < 0.35f }).isGreaterThan(FLAKE_COUNT / 3)
        assertThat(depths.count { it >= 0.75f }).isLessThan(FLAKE_COUNT / 4)
    }

    @Test
    fun `near flakes fall faster than far ones`() {
        val before = field.y.copyOf()
        field.step(t = 1f, dt = 0.05f, width = 1080f, height = 2400f, density = 2.75f)
        val farthest = 0
        val nearest = FLAKE_COUNT - 1
        val farDrop = (field.y[farthest] - before[farthest] + 1.1f) % 1.1f
        val nearDrop = (field.y[nearest] - before[nearest] + 1.1f) % 1.1f
        assertThat(nearDrop).isGreaterThan(farDrop)
    }

    @Test
    fun `flakes leaving the bottom come back from the top and stay on screen`() {
        repeat(2_000) { field.step(t = it * 0.05f, dt = 0.05f, width = 1080f, height = 2400f, density = 2.75f) }
        field.y.forEach {
            assertThat(it).isIn(
                com.google.common.collect.Range
                    .closed(-0.05f, 1.06f),
            )
        }
        field.x.forEach {
            assertThat(it).isIn(
                com.google.common.collect.Range
                    .closed(-0.06f, 1.06f),
            )
        }
    }

    @Test
    fun `wind gusts change over time instead of blowing steadily`() {
        val samples = (0 until 200).map { wind(it * 1f) }
        assertThat(samples.max() - samples.min()).isGreaterThan(20f)
    }
}
