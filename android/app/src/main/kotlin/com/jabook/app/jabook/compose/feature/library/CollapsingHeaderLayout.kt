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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * [header] above [content]; when [collapsible], scrolling the content slides the header away and any scroll back
 * brings it in again (enter-always). On a phone in landscape the search bar and filter chips took almost the whole
 * height left between the top bar and the mini player, leaving no room for the books.
 */
@Composable
internal fun CollapsingHeaderLayout(
    collapsible: Boolean,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Header height and the shift last laid out, written during measure: plain holders, not state (no relayout loop).
    val headerHeight = remember { IntArray(1) }
    val laidOutShift = remember { FloatArray(1) }
    var offset by remember { mutableFloatStateOf(0f) }
    // Until the first scroll the header may start hidden (see the auto shift in measure).
    var touched by remember { mutableStateOf(false) }
    val canCollapse by rememberUpdatedState(collapsible)
    LaunchedEffect(collapsible) {
        if (!collapsible) {
            offset = 0f
            touched = false
        }
    }
    val connection =
        remember {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (!canCollapse) return Offset.Zero
                    if (!touched) {
                        offset = laidOutShift[0]
                        touched = true
                    }
                    val next = (offset + available.y).coerceIn(-headerHeight[0].toFloat(), 0f)
                    val consumed = next - offset
                    offset = next
                    return Offset(0f, consumed)
                }
            }
        }
    Layout(
        contents = listOf(header, content),
        modifier = modifier.nestedScroll(connection).clipToBounds(),
    ) { (headerMeasurables, contentMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val headerPlaceables = headerMeasurables.map { it.measure(loose) }
        val fullHeader = headerPlaceables.maxOfOrNull { it.height } ?: 0
        headerHeight[0] = fullHeader
        // Too little room left for the books under the full header: start with it slid away (a pull down brings it).
        val autoShift = if (collapsible && constraints.maxHeight - fullHeader < MIN_CONTENT_DP.dp.roundToPx()) -fullHeader else 0
        val shift = (if (touched) offset.roundToInt() else autoShift).coerceIn(-fullHeader, 0)
        laidOutShift[0] = shift.toFloat()
        val visibleHeader = fullHeader + shift
        val contentHeight = (constraints.maxHeight - visibleHeader).coerceAtLeast(0)
        val contentPlaceables =
            contentMeasurables.map { it.measure(Constraints.fixed(constraints.maxWidth, contentHeight)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            headerPlaceables.forEach { it.place(0, shift) }
            contentPlaceables.forEach { it.place(0, visibleHeader) }
        }
    }
}

/** Below this the content cannot show one book card, so the header starts hidden. */
private const val MIN_CONTENT_DP = 140
