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

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jabook.app.jabook.R
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Full-screen image viewer: pinch to zoom up to [MAX_ZOOM], drag to pan while zoomed (kept inside the image),
 * double tap to toggle 1x / [DOUBLE_TAP_ZOOM], swipe down or up at 1x to close; Back and the close button close too.
 */
@Composable
public fun ZoomableImageViewer(
    src: String,
    contentDescription: String?,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        val dismissDrag = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()

        fun clampOffset(
            candidate: Offset,
            atScale: Float,
        ): Offset {
            val maxX = size.width * (atScale - 1f) / 2f
            val maxY = size.height * (atScale - 1f) / 2f
            return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
        }

        val dismissDistance = size.height * DISMISS_FRACTION
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 1f - (abs(dismissDrag.value) / (size.height.coerceAtLeast(1))).coerceIn(0f, 0.6f)))
                    .onSizeChanged { size = it },
        ) {
            RemoteImage(
                src = src,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                placeholderColor = Color.Transparent,
                errorColor = Color.Transparent,
                fallbackColor = Color.Transparent,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = { tap ->
                                    if (scale > 1f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = DOUBLE_TAP_ZOOM
                                        // Zoom toward the tapped point.
                                        val center = Offset(size.width / 2f, size.height / 2f)
                                        offset = clampOffset((center - tap) * (DOUBLE_TAP_ZOOM - 1f), DOUBLE_TAP_ZOOM)
                                    }
                                },
                            )
                        }.pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                do {
                                    val event = awaitPointerEvent()
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    if (zoom != 1f || pan != Offset.Zero) {
                                        val newScale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                                        if (newScale > 1f) {
                                            offset = clampOffset(offset + pan, newScale)
                                        } else {
                                            offset = Offset.Zero
                                            // Single finger at 1x: the vertical drag follows toward closing.
                                            if (event.changes.size == 1) scope.launch { dismissDrag.snapTo(dismissDrag.value + pan.y) }
                                        }
                                        scale = newScale
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                                if (scale == 1f && abs(dismissDrag.value) > dismissDistance) {
                                    onDismiss()
                                } else {
                                    scope.launch { dismissDrag.animateTo(0f) }
                                }
                            }
                        }.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y + dismissDrag.value
                        },
            )
            FilledTonalIconButton(
                onClick = onDismiss,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .safeDrawingPadding()
                        .padding(8.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close))
            }
        }
    }
}

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** A vertical drag past this share of the screen height closes the viewer. */
private const val DISMISS_FRACTION = 0.18f
