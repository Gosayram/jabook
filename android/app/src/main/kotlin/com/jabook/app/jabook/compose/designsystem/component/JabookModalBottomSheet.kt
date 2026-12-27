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

package com.jabook.app.jabook.compose.designsystem.component

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.ui.theme.ExpressiveShapes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun JabookModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState =
        rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    shape: Shape? = null,
    title: String? = null,
    // Pass false only when the content scrolls by itself (LazyColumn).
    scrollable: Boolean = true,
    content: @Composable () -> Unit,
) {
    val resolvedShape = shape ?: ExpressiveShapes.defaultSheetShape()
    // M3 spec: 28dp from top, max 640dp, 56dp margins when wider, 48dp drag handle hit, scrim dismiss
    BoxWithConstraints(modifier = modifier) {
        val maxSheetWidth = 640.dp
        // From 48dp margins on, the centred sheet clears a navigation bar at the side: a 360x800 phone in landscape has
        // 80dp, and padding for the bar left the content off-centre.
        val hasSideMargins = maxWidth >= maxSheetWidth + 96.dp
        val sheetModifier = if (hasSideMargins) Modifier.widthIn(max = maxSheetWidth) else Modifier.fillMaxWidth()
        // With side margins the sheet never reaches a navigation bar at the side: padding for it only shifted the content.
        val navigationBars =
            if (hasSideMargins) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) else WindowInsets.navigationBars
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            shape = resolvedShape,
            // Same colour as ListItem/Surface defaults, so list rows don't paint lighter bands on the sheet.
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = { BottomSheetDefaults.DragHandle() }, // 48dp hit target per M3
            sheetMaxWidth = maxSheetWidth,
            content = {
                Column(
                    modifier =
                        sheetModifier
                            .fillMaxWidth()
                            // In landscape the lower half of a sheet, "Cancel timer" included, was out of reach.
                            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                            .windowInsetsPadding(navigationBars),
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                                    .semantics { heading() },
                        )
                    }
                    content()
                }
            },
        )
    }
}
