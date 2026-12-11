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

package com.jabook.app.jabook.compose.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ABRepeatFractionsTest {
    @Test
    fun `point A alone is a zero-width range so the seekbar can mark it`() {
        val state = ABRepeatState(pointA = 25_000L, phase = ABRepeatPhase.A_SET)

        assertEquals(Pair(0.25f, 0.25f), abRepeatFractions(state, totalDurationMs = 100_000L))
    }

    @Test
    fun `active loop spans A to B`() {
        val state = ABRepeatState(pointA = 25_000L, pointB = 50_000L, phase = ABRepeatPhase.ACTIVE)

        assertEquals(Pair(0.25f, 0.5f), abRepeatFractions(state, totalDurationMs = 100_000L))
    }

    @Test
    fun `nothing to draw when inactive or the duration is unknown`() {
        assertNull(abRepeatFractions(ABRepeatState(), totalDurationMs = 100_000L))
        assertNull(abRepeatFractions(ABRepeatState(pointA = 1L, phase = ABRepeatPhase.A_SET), totalDurationMs = 0L))
    }
}
