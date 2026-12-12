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
import org.junit.Test

/** Mini player and cover swipes: which action a released drag triggers. */
class PlayerSwipeActionTest {
    private val thresholds = PlayerSwipeThresholds(horizontal = 100f, up = 50f, down = 80f)

    private fun action(
        dx: Float,
        dy: Float,
        isRtl: Boolean = false,
    ) = playerSwipeAction(dx, dy, thresholds, isRtl)

    @Test
    fun `swipe left is next and swipe right is previous`() {
        assertEquals(PlayerSwipeAction.NEXT, action(dx = -120f, dy = 10f))
        assertEquals(PlayerSwipeAction.PREVIOUS, action(dx = 120f, dy = -10f))
    }

    @Test
    fun `right-to-left layouts mirror the horizontal swipes`() {
        assertEquals(PlayerSwipeAction.PREVIOUS, action(dx = -120f, dy = 0f, isRtl = true))
        assertEquals(PlayerSwipeAction.NEXT, action(dx = 120f, dy = 0f, isRtl = true))
    }

    @Test
    fun `vertical swipes open and dismiss`() {
        assertEquals(PlayerSwipeAction.UP, action(dx = 5f, dy = -60f))
        assertEquals(PlayerSwipeAction.DOWN, action(dx = -5f, dy = 90f))
    }

    @Test
    fun `short drags do nothing`() {
        assertEquals(PlayerSwipeAction.NONE, action(dx = -99f, dy = 0f))
        assertEquals(PlayerSwipeAction.NONE, action(dx = 0f, dy = -49f))
        assertEquals(PlayerSwipeAction.NONE, action(dx = 0f, dy = 79f))
    }

    @Test
    fun `the dominant axis wins a diagonal swipe`() {
        // Mostly sideways: a chapter change, even though it also travelled past the down threshold.
        assertEquals(PlayerSwipeAction.NEXT, action(dx = -200f, dy = 90f))
        // Mostly downward: dismiss, even though it also travelled past the horizontal threshold.
        assertEquals(PlayerSwipeAction.DOWN, action(dx = 110f, dy = 150f))
    }
}
