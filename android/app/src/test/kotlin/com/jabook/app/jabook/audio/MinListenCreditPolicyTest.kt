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

package com.jabook.app.jabook.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinListenCreditPolicyTest {
    @Test
    fun `floor is half of duration when below cap`() {
        assertEquals(20_000L, MinListenCreditPolicy.floorMs(40_000L))
    }

    @Test
    fun `floor is capped at 30 seconds`() {
        assertEquals(30_000L, MinListenCreditPolicy.floorMs(600_000L))
        assertEquals(30_000L, MinListenCreditPolicy.floorMs(Long.MAX_VALUE))
    }

    @Test
    fun `floor is the cap when duration is unknown or non positive`() {
        assertEquals(30_000L, MinListenCreditPolicy.floorMs(0L))
        assertEquals(30_000L, MinListenCreditPolicy.floorMs(-1L))
    }

    @Test
    fun `a few minutes of a long chapter count`() {
        // Regression: a 4-minute floor dropped short sittings of long audiobook chapters (stats showed 0 minutes).
        assertTrue(MinListenCreditPolicy.shouldCredit(listenedMs = 120_000L, durationMs = 7_200_000L))
        assertTrue(MinListenCreditPolicy.shouldCredit(listenedMs = 30_000L, durationMs = 600_000L))
    }

    @Test
    fun `accidental plays below floor do not count`() {
        assertFalse(MinListenCreditPolicy.shouldCredit(listenedMs = 29_999L, durationMs = 600_000L))
    }
}
