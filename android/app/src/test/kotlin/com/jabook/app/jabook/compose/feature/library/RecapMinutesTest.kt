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

package com.jabook.app.jabook.compose.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** Weekly recap minutes: a short session is never shown as "0 minutes" next to an active day. */
class RecapMinutesTest {
    @Test
    fun `no listening is zero minutes`() {
        assertEquals(0, recapMinutes(0L))
        assertEquals(0, recapMinutes(-5L))
    }

    @Test
    fun `a partial minute counts as one`() {
        assertEquals(1, recapMinutes(1L))
        assertEquals(1, recapMinutes(59_999L))
    }

    @Test
    fun `whole minutes stay exact`() {
        assertEquals(1, recapMinutes(60_000L))
        assertEquals(2, recapMinutes(60_001L))
        assertEquals(90, recapMinutes(90L * 60_000L))
    }
}
