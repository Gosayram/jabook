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

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.compose.core.util.HapticManager
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Distances a swipe must travel, in px. */
internal data class PlayerSwipeThresholds(
    val horizontal: Float,
    val up: Float,
    val down: Float,
)

internal enum class PlayerSwipeAction { NONE, NEXT, PREVIOUS, UP, DOWN }

/** Decides what a finished drag does: the dominant axis wins; in LTR a swipe left is "next". */
internal fun playerSwipeAction(
    dx: Float,
    dy: Float,
    thresholds: PlayerSwipeThresholds,
    isRtl: Boolean,
): PlayerSwipeAction =
    if (abs(dx) >= abs(dy)) {
        when {
            abs(dx) < thresholds.horizontal -> PlayerSwipeAction.NONE
            (dx < 0f) != isRtl -> PlayerSwipeAction.NEXT
            else -> PlayerSwipeAction.PREVIOUS
        }
    } else {
        when {
            dy <= -thresholds.up -> PlayerSwipeAction.UP
            dy >= thresholds.down -> PlayerSwipeAction.DOWN
            else -> PlayerSwipeAction.NONE
        }
    }

/**
 * Music-app swipes on a surface: it follows the finger along the dominant axis, fires [onAction]
 * with a haptic once released past a threshold, and springs back. [isAllowed] vetoes an action
 * (e.g. no next chapter) so the surface just springs back. Upward travel resists unless [allowUp].
 */
@Composable
internal fun Modifier.playerSwipeGestures(
    onAction: (PlayerSwipeAction) -> Unit,
    isAllowed: (PlayerSwipeAction) -> Boolean = { true },
    allowUp: Boolean = true,
    fadeOnDown: Boolean = false,
): Modifier {
    val hapticFeedback = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thresholds =
        with(LocalDensity.current) { PlayerSwipeThresholds(horizontal = 72.dp.toPx(), up = 40.dp.toPx(), down = 56.dp.toPx()) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnAction by rememberUpdatedState(onAction)
    val currentIsAllowed by rememberUpdatedState(isAllowed)

    fun settle() {
        scope.launch { offsetX.animateTo(0f) }
        scope.launch { offsetY.animateTo(0f) }
    }

    return graphicsLayer {
        translationX = offsetX.value
        translationY = offsetY.value
        if (fadeOnDown) alpha = 1f - (offsetY.value / (thresholds.down * 3f)).coerceIn(0f, 0.6f)
    }.pointerInput(isRtl, allowUp) {
        detectDragGestures(
            onDragEnd = {
                val action = playerSwipeAction(offsetX.value, offsetY.value, thresholds, isRtl)
                if (action != PlayerSwipeAction.NONE && (allowUp || action != PlayerSwipeAction.UP) && currentIsAllowed(action)) {
                    HapticManager.performGesture(hapticFeedback)
                    currentOnAction(action)
                }
                settle()
            },
            onDragCancel = { settle() },
        ) { change, drag ->
            change.consume()
            // Lock to the dominant axis so a sloppy swipe does one thing.
            if (abs(offsetX.value) >= abs(offsetY.value)) {
                scope.launch { offsetX.snapTo(offsetX.value + drag.x) }
            }
            if (abs(offsetY.value) >= abs(offsetX.value)) {
                val dy = if (offsetY.value + drag.y < 0f) drag.y * (if (allowUp) 0.4f else 0.15f) else drag.y
                scope.launch { offsetY.snapTo(offsetY.value + dy) }
            }
        }
    }
}
