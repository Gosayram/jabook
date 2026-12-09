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
import org.junit.Test

class CrossfadeDurationTest {
    @Test
    fun `uses the configured duration when enough audio remains`() {
        assertEquals(2_000L, CrossfadeHandler.chapterFadeDurationMs(settingMs = 2_000L, remainingMs = 5_000L, speed = 1f))
    }

    @Test
    fun `never outlasts the audio left in the chapter`() {
        // Triggered 1.5 s before the end: a 2 s fade would let the outgoing player auto-advance first.
        assertEquals(1_500L, CrossfadeHandler.chapterFadeDurationMs(settingMs = 2_000L, remainingMs = 1_500L, speed = 1f))
    }

    @Test
    fun `accounts for playback speed`() {
        // 2 s of media at 2x lasts 1 s of wall-clock time.
        assertEquals(1_000L, CrossfadeHandler.chapterFadeDurationMs(settingMs = 2_000L, remainingMs = 2_000L, speed = 2f))
    }

    @Test
    fun `is never negative`() {
        assertEquals(0L, CrossfadeHandler.chapterFadeDurationMs(settingMs = 2_000L, remainingMs = -10L, speed = 1f))
    }
}
