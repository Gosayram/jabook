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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Drop-in for M3 `Slider(value, onValueChange, …)` with a wavy track matching the player's
 * seekbar. Thumb, steps, keyboard and accessibility stay stock M3 (state-based Slider).
 *
 * @param waveOrigin value the wave grows from (e.g. 0 dB on a bipolar EQ); default = range start
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun WavySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    waveOrigin: Float = valueRange.start,
) {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    // The caller's value is the truth (it may snap or reject a step).
    SideEffect { if (state.value != value) state.value = value }
    Slider(
        state = state,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier,
        enabled = enabled,
        track = { WavySliderTrack(fraction(waveOrigin, valueRange), it.coercedValueAsFraction, enabled) },
    )
}

/** Drop-in for M3 `RangeSlider(value, onValueChange, …)`; the wave runs between the thumbs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun WavyRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
) {
    val state = remember(steps, valueRange) { RangeSliderState(value.start, value.endInclusive, steps, valueRange) }
    SideEffect {
        if (state.startValue != value.start) state.startValue = value.start
        if (state.endValue != value.endInclusive) state.endValue = value.endInclusive
    }
    RangeSlider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        track = { WavySliderTrack(fraction(it.startValue, valueRange), fraction(it.endValue, valueRange), enabled) },
    )
}

@Composable
internal fun WavySliderTrack(
    startFraction: Float,
    endFraction: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val active = if (enabled) scheme.primary else scheme.onSurface.copy(alpha = 0.38f)
    val inactive = if (enabled) scheme.secondaryContainer else scheme.onSurface.copy(alpha = 0.12f)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.fillMaxWidth().height(16.dp)) {
        val stroke = 4.dp.toPx()
        val amplitude = 3.dp.toPx()
        val wavelength = 20.dp.toPx()
        val cy = size.height / 2f

        fun x(fraction: Float): Float {
            val f = fraction.coerceIn(0f, 1f).takeIf { it.isFinite() } ?: 0f
            return if (isRtl) size.width * (1f - f) else size.width * f
        }
        val a = minOf(x(startFraction), x(endFraction))
        val b = maxOf(x(startFraction), x(endFraction))
        // Flat inactive track only outside the wave, with a small gap like M3 wavy indicators.
        val gap = 6.dp.toPx()
        if (a - gap > 0f) drawLine(inactive, Offset(0f, cy), Offset(a - gap, cy), stroke, StrokeCap.Round)
        if (b + gap < size.width) drawLine(inactive, Offset(b + gap, cy), Offset(size.width, cy), stroke, StrokeCap.Round)
        if (b - a < 1f) return@Canvas
        val wave = Path()
        var px = a
        wave.moveTo(px, cy + amplitude * sin(2 * PI * px / wavelength).toFloat())
        while (px < b) {
            px = minOf(px + 2f, b)
            wave.lineTo(px, cy + amplitude * sin(2 * PI * px / wavelength).toFloat())
        }
        drawPath(wave, active, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

internal fun fraction(
    v: Float,
    range: ClosedFloatingPointRange<Float>,
): Float {
    val span = range.endInclusive - range.start
    return if (span <= 0f) 0f else ((v - range.start) / span).coerceIn(0f, 1f)
}

/** Round-capped [Stroke] of [width] for wavy progress indicators (they take a Stroke, not strokeWidth). */
@Composable
public fun wavyStroke(width: androidx.compose.ui.unit.Dp): Stroke =
    Stroke(width = with(androidx.compose.ui.platform.LocalDensity.current) { width.toPx() }, cap = StrokeCap.Round)
