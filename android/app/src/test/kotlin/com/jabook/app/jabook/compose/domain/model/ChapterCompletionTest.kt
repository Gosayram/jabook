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

package com.jabook.app.jabook.compose.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class ChapterCompletionTest {
    private fun chapter(
        positionMs: Long,
        durationMs: Long,
        completed: Boolean = false,
    ) = Chapter.preview().copy(position = positionMs.milliseconds, duration = durationMs.milliseconds, isCompleted = completed)

    @Test
    fun `last periodic save a few seconds before the end counts as finished`() {
        // Real row from the emulator: 557_792 of 560_015 ms, never flagged completed.
        assertTrue(chapter(557_792, 560_015).isFinished)
        assertTrue(Chapter.reachedEnd(557_792, 560_015))
    }

    @Test
    fun `partially played chapter is not finished`() {
        assertFalse(chapter(352_084, 513_061).isFinished)
        assertFalse(Chapter.reachedEnd(0, 0))
    }

    @Test
    fun `explicit completed flag wins`() {
        assertTrue(chapter(0, 500_000, completed = true).isFinished)
    }
}
