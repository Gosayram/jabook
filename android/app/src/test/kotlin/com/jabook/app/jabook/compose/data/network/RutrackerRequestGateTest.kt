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

package com.jabook.app.jabook.compose.data.network

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RutrackerRequestGateTest {
    private val gate = RutrackerRequestGate()
    private val spacing = RutrackerRequestGate.MIN_SPACING_MS

    @Test
    fun `back-to-back requests are spaced`() {
        assertThat(gate.reserveSlot(nowMs = 10_000)).isEqualTo(0)
        assertThat(gate.reserveSlot(nowMs = 10_000)).isEqualTo(spacing)
        assertThat(gate.reserveSlot(nowMs = 10_000)).isEqualTo(2 * spacing)
        assertThat(gate.reserveSlot(nowMs = 20_000)).isEqualTo(0)
    }

    @Test
    fun `a 429 pauses all traffic, escalating on repeated strikes`() {
        gate.onResponse(code = 429, retryAfter = null, nowMs = 0)
        assertThat(gate.isCoolingDown(nowMs = 59_000)).isTrue()
        assertThat(gate.reserveSlot(nowMs = 59_000)).isEqualTo(-1_000)
        assertThat(gate.isCoolingDown(nowMs = 60_000)).isFalse()

        gate.onResponse(code = 429, retryAfter = null, nowMs = 60_000)
        assertThat(gate.isCoolingDown(nowMs = 60_000 + 119_000)).isTrue()
        assertThat(gate.isCoolingDown(nowMs = 60_000 + 120_000)).isFalse()
    }

    @Test
    fun `a longer server Retry-After wins, capped`() {
        gate.onResponse(code = 429, retryAfter = "300", nowMs = 0)
        assertThat(gate.isCoolingDown(nowMs = 299_000)).isTrue()

        val other = RutrackerRequestGate()
        other.onResponse(code = 429, retryAfter = "999999", nowMs = 0)
        assertThat(other.isCoolingDown(nowMs = RutrackerRequestGate.MAX_COOLDOWN_MS)).isFalse()
    }

    @Test
    fun `a plain 503 is a mirror outage, not throttling`() {
        gate.onResponse(code = 503, retryAfter = null, nowMs = 0)
        assertThat(gate.isCoolingDown(nowMs = 1)).isFalse()

        gate.onResponse(code = 503, retryAfter = "30", nowMs = 0)
        assertThat(gate.isCoolingDown(nowMs = 1)).isTrue()
    }

    @Test
    fun `a success resets the escalation`() {
        gate.onResponse(code = 429, retryAfter = null, nowMs = 0)
        gate.onResponse(code = 200, retryAfter = null, nowMs = 60_000)
        gate.onResponse(code = 429, retryAfter = null, nowMs = 60_000)
        assertThat(gate.isCoolingDown(nowMs = 60_000 + 60_000)).isFalse()
    }
}
