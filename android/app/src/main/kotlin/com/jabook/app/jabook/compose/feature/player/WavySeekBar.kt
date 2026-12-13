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

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Chapter seekbar: Material 3 Expressive wavy progress (the wave moves while playing and
 * flattens on pause) with a vertical handle, tap/drag to seek and long-press to bookmark.
 * Accessibility (progress info, setProgress, custom actions) is supplied by the caller's [modifier].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WavySeekBar(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    isPlaying: Boolean,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    onLongPress: ((Float) -> Unit)? = null,
    // Drag-only: a single tap must not toggle ExoPlayer scrubbing mode (it left playback paused).
    onScrubbingChange: (Boolean) -> Unit = {},
    bookmarkMarkersFractions: List<Float> = emptyList(),
    abRepeatRange: Pair<Float, Float>? = null,
    reduceMotion: Boolean = false,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var dragging by remember { mutableStateOf(false) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnScrubbing by rememberUpdatedState(onScrubbingChange)
    val progress = value.coerceIn(0f, 1f).takeIf { it.isFinite() } ?: 0f
    // Playing: wave moves. Paused: wave stays but freezes. Scrubbing or reduced motion: flat line for precise seeking.
    val waveAmplitude by animateFloatAsState(if (dragging || reduceMotion) 0f else 1f, label = "waveAmp")
    val waveSpeed by animateDpAsState(if (isPlaying && !dragging && !reduceMotion) 34.dp else 0.dp, label = "waveSpeed")
    val handleHeight by animateDpAsState(if (dragging) 36.dp else 28.dp, label = "handleHeight")
    val density = LocalDensity.current
    val strokePx = with(density) { 6.dp.toPx() }

    fun fractionAt(
        x: Float,
        width: Int,
    ): Float {
        val raw = (x / width.toFloat()).coerceIn(0f, 1f)
        return if (isRtl) 1f - raw else raw
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(isRtl) {
                    detectTapGestures(
                        onLongPress = { offset -> currentOnLongPress?.invoke(fractionAt(offset.x, size.width)) },
                        onTap = { offset ->
                            currentOnChange(fractionAt(offset.x, size.width))
                            currentOnFinished()
                        },
                    )
                }.pointerInput(isRtl) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            currentOnScrubbing(true)
                            currentOnChange(fractionAt(offset.x, size.width))
                        },
                        onDragEnd = {
                            dragging = false
                            currentOnScrubbing(false)
                            currentOnFinished()
                        },
                        onDragCancel = {
                            dragging = false
                            currentOnScrubbing(false)
                            currentOnFinished()
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            currentOnChange(fractionAt(change.position.x, size.width))
                        },
                    )
                },
    ) {
        if (com.jabook.app.jabook.compose.feature.festive.LocalFestive.current.showLights) {
            com.jabook.app.jabook.compose.feature.festive.GarlandProgress(
                progress = progress,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                height = 22.dp,
            )
        } else {
            LinearWavyProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                color = activeColor,
                trackColor = trackColor,
                stroke = Stroke(width = strokePx, cap = StrokeCap.Round),
                trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round),
                // M3 default flattens the wave near 0% and 100% (too short to draw it); state scales it on top.
                amplitude = { p -> WavyProgressIndicatorDefaults.indicatorAmplitude(p) * waveAmplitude },
                wavelength = 34.dp,
                waveSpeed = waveSpeed,
            )
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(44.dp)) {
            val width = size.width
            val centerY = size.height / 2f

            fun xOf(fraction: Float) = if (isRtl) width * (1f - fraction) else width * fraction

            abRepeatRange?.let { (a, b) ->
                val left = minOf(xOf(a.coerceIn(0f, 1f)), xOf(b.coerceIn(0f, 1f)))
                val right = maxOf(xOf(a.coerceIn(0f, 1f)), xOf(b.coerceIn(0f, 1f)))
                if (right > left) {
                    drawRoundRect(
                        color = activeColor.copy(alpha = 0.18f),
                        topLeft = Offset(left, 4.dp.toPx()),
                        size = Size(right - left, size.height - 8.dp.toPx()),
                        cornerRadius = CornerRadius(8.dp.toPx()),
                    )
                } else {
                    // Only A set: a marker where the loop will start.
                    val markerWidth = 3.dp.toPx()
                    drawRoundRect(
                        color = activeColor.copy(alpha = 0.5f),
                        topLeft = Offset(left - markerWidth / 2f, 6.dp.toPx()),
                        size = Size(markerWidth, size.height - 12.dp.toPx()),
                        cornerRadius = CornerRadius(markerWidth / 2f),
                    )
                }
            }
            bookmarkMarkersFractions.forEach { fraction ->
                drawCircle(
                    color = activeColor,
                    radius = 3.dp.toPx(),
                    center = Offset(xOf(fraction.coerceIn(0f, 1f)), centerY + 14.dp.toPx()),
                )
            }
            val handleWidth = 6.dp.toPx()
            val handleX = xOf(progress).coerceIn(handleWidth / 2f, width - handleWidth / 2f)
            val handleH = handleHeight.toPx()
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(handleX - handleWidth / 2f, centerY - handleH / 2f),
                size = Size(handleWidth, handleH),
                cornerRadius = CornerRadius(handleWidth / 2f),
            )
        }
    }
}

/**
 * Whole-book progress split into one segment per chapter (width ∝ chapter length), like the
 * chapter strip in Audible. Gaps shrink and disappear on books with many chapters.
 */
@Composable
internal fun BookSegmentsBar(
    chapterDurationsMs: List<Long>,
    currentChapterIndex: Int,
    chapterFraction: Float,
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier = modifier.height(4.dp)) {
        val total = chapterDurationsMs.sumOf { it.coerceAtLeast(0L) }.toFloat()
        if (total <= 0f) return@Canvas
        val count = chapterDurationsMs.size
        val gap =
            (
                if (count <= 40) {
                    3.dp
                } else if (count <= 100) {
                    1.dp
                } else {
                    0.dp
                }
            ).toPx()
        val usable = size.width - gap * (count - 1)
        val radius = CornerRadius(size.height / 2f)
        var x = 0f
        chapterDurationsMs.forEachIndexed { index, duration ->
            val w = usable * (duration.coerceAtLeast(0L) / total)
            val fill =
                when {
                    index < currentChapterIndex -> 1f
                    index == currentChapterIndex -> chapterFraction.coerceIn(0f, 1f)
                    else -> 0f
                }
            val left = if (isRtl) size.width - x - w else x
            drawRoundRect(trackColor, Offset(left, 0f), Size(w, size.height), radius)
            if (fill > 0f) {
                val fw = w * fill
                drawRoundRect(color, Offset(if (isRtl) left + w - fw else left, 0f), Size(fw, size.height), radius)
            }
            x += w + gap
        }
    }
}
