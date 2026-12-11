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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** currentPosition is inside the current chapter; the time left must come from the book-wide progress. */
class BookRemainingDurationTest {
    @Test
    fun `time left uses book progress, not the in-chapter position`() {
        // Chapter 3 of 3, 1:40 into it, 74% through a 28-minute book: the card used to say 26 min left.
        val book = Book.preview().copy(totalDuration = 28.minutes, currentPosition = 100.seconds, progress = 0.75f, currentChapterIndex = 2)

        assertEquals(7L, book.remainingDuration.inWholeMinutes)
    }

    @Test
    fun `time left is never negative`() {
        val book = Book.preview().copy(totalDuration = 10.minutes, progress = 1.2f)

        assertEquals(0L, book.remainingDuration.inWholeMilliseconds)
    }

    @Test
    fun `a book resumed at the start of a later chapter is started`() {
        val book = Book.preview().copy(currentPosition = 0.seconds, currentChapterIndex = 1)

        assertTrue(book.isStarted)
    }
}
