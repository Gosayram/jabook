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

package com.jabook.app.jabook.compose.feature.festive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.jabook.app.jabook.compose.core.util.rememberReduceMotion
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Festive state for the whole UI; the default is "off", so previews and tests draw the plain look. */
public val LocalFestive: androidx.compose.runtime.ProvidableCompositionLocal<FestiveState> = staticCompositionLocalOf { FestiveState() }

/**
 * Seconds for the twinkle, read only while drawing (no recomposition). Null = lights hold still: weak device,
 * power saver, "remove animations", or the app is in the background.
 */
internal val LocalFestiveClock = compositionLocalOf<(() -> Float)?> { null }

private val BULB_COLORS = listOf(Color(0xFFFF5A5A), Color(0xFFFFD54F), Color(0xFF69F0AE), Color(0xFF64B5F6), Color(0xFFFF8AD8))
private val CAP = Color(0xFF8A96A6)
private const val TWINKLE_PERIOD_S = 1.7f

/** Ice-blue accent instead of lilac, gold for the few warm details; dark surfaces turn a little bluer. */
public fun ColorScheme.festive(dark: Boolean): ColorScheme =
    if (dark) {
        copy(
            primary = Color(0xFF9FD3FF),
            onPrimary = Color(0xFF05243D),
            primaryContainer = Color(0xFF1E3A5F),
            onPrimaryContainer = Color(0xFFD3EAFF),
            secondaryContainer = Color(0xFF1E3A5F),
            onSecondaryContainer = Color(0xFFD3EAFF),
            tertiary = Color(0xFFFFD54F),
            onTertiary = Color(0xFF3A2600),
            // AMOLED keeps its black; other dark themes get the winter-night blue.
            background = if (background == Color.Black) background else Color(0xFF0B1220),
            surface = if (surface == Color.Black) surface else Color(0xFF0B1220),
            surfaceContainerLowest = if (surface == Color.Black) surfaceContainerLowest else Color(0xFF080E1A),
            surfaceContainerLow = if (surface == Color.Black) surfaceContainerLow else Color(0xFF0F1828),
            surfaceContainer = if (surface == Color.Black) surfaceContainer else Color(0xFF111B2D),
            surfaceContainerHigh = if (surface == Color.Black) surfaceContainerHigh else Color(0xFF1A2740),
            surfaceContainerHighest = if (surface == Color.Black) surfaceContainerHighest else Color(0xFF243552),
        )
    } else {
        copy(
            primary = Color(0xFF1F6699),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFCFE5FF),
            onPrimaryContainer = Color(0xFF001D33),
            tertiary = Color(0xFFF2B600),
            onTertiary = Color(0xFF2E2000),
        )
    }

/**
 * Provides [state] to the tree and, when twinkling is allowed, an 8 Hz clock for the bulbs: a slow tick keeps
 * the lights alive on screen without redrawing at 60 fps (the mini player is always visible).
 */
@Composable
public fun ProvideFestive(
    state: FestiveState,
    content: @Composable () -> Unit,
) {
    val animate = state.showLights && state.lively && !rememberReduceMotion()
    val time = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (animate) {
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(TWINKLE_TICK_MS)
                    time.floatValue += TWINKLE_TICK_MS / 1000f
                }
            }
        }
    }
    val clock = remember(animate) { if (animate) ({ time.floatValue }) else null }
    CompositionLocalProvider(LocalFestive provides state, LocalFestiveClock provides clock, content = content)
}

private const val TWINKLE_TICK_MS = 125L

/** Bulb brightness 0.56..1 with its own phase, so the string never pulses in unison. */
private fun twinkle(
    clock: (() -> Float)?,
    index: Int,
): Float {
    val t = clock?.invoke() ?: return 1f
    val phase = (index * 0.37f) % 1f
    return 0.78f + 0.22f * sin(2f * PI.toFloat() * (t / TWINKLE_PERIOD_S + phase))
}

private fun DrawScope.bulb(
    center: Offset,
    color: Color,
    lit: Boolean,
    brightness: Float,
    scale: Float,
) {
    val r = 3.dp.toPx() * scale
    if (lit) drawCircle(color.copy(alpha = 0.3f * brightness), radius = r * 2.3f, center = center)
    drawRect(CAP, topLeft = Offset(center.x - r * 0.55f, center.y - r * 1.9f), size = Size(r * 1.1f, r * 0.8f))
    drawOval(
        color = if (lit) color.copy(alpha = brightness) else color.copy(alpha = OFF_BULB_ALPHA),
        topLeft = Offset(center.x - r * 0.75f, center.y - r * 1.1f),
        size = Size(r * 1.5f, r * 2.2f),
    )
}

/**
 * The wavy progress as a string of lights: the wire is the wave, bulbs up to [progress] are lit. Geometry is
 * built once per size; each frame only reads the twinkle clock.
 */
@Composable
public fun GarlandProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
) {
    val clock = LocalFestiveClock.current
    val wireColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .drawWithCache {
                val w = size.width
                val mid = size.height * 0.35f
                val amp = size.height * 0.14f
                val wavelength = 52.dp.toPx()

                fun y(x: Float) = mid + amp * sin(x / wavelength * 2f * PI.toFloat())
                val wire =
                    Path().apply {
                        moveTo(0f, y(0f))
                        var x = 3f
                        while (x <= w) {
                            lineTo(x, y(x))
                            x += 3f
                        }
                    }
                val step = if (w > 220.dp.toPx()) 22.dp.toPx() else 18.dp.toPx()
                val bulbs = generateSequence(step / 2) { it + step }.takeWhile { it < w }.map { Offset(it, y(it) + 3.dp.toPx()) }.toList()
                onDrawBehind {
                    drawPath(wire, wireColor, style = Stroke(1.4.dp.toPx()))
                    val p = progress.coerceIn(0f, 1f)
                    bulbs.forEachIndexed { i, c ->
                        bulb(c, BULB_COLORS[i % BULB_COLORS.size], lit = c.x / w <= p, brightness = twinkle(clock, i), scale = 1f)
                    }
                }
            },
    )
}

/** A string of lights hanging in four swags, one line tall — the header decoration above the library title. */
@Composable
public fun HangingGarland(modifier: Modifier = Modifier) {
    val clock = LocalFestiveClock.current
    val wireColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val swags = 4
                val span = size.width / swags
                val top = 3.dp.toPx()
                val sag = size.height * 0.8f
                val wire = Path()
                val bulbs = mutableListOf<Offset>()
                for (k in 0 until swags) {
                    val x0 = k * span
                    val cx = x0 + span / 2
                    val x1 = x0 + span
                    wire.moveTo(x0, top)
                    wire.quadraticTo(cx, top + sag, x1, top)
                    for (t in listOf(0.2f, 0.4f, 0.6f, 0.8f)) {
                        val u = 1 - t
                        val x = u * u * x0 + 2 * u * t * cx + t * t * x1
                        val yy = u * u * top + 2 * u * t * (top + sag) + t * t * top
                        bulbs += Offset(x, yy + 5.dp.toPx())
                    }
                }
                onDrawBehind {
                    drawPath(wire, wireColor, style = Stroke(1.4.dp.toPx()))
                    bulbs.forEachIndexed { i, c ->
                        bulb(c, BULB_COLORS[i % BULB_COLORS.size], lit = true, brightness = twinkle(clock, i), scale = 1.25f)
                    }
                }
            },
    )
}

/** Gold container and content for the few warm details (selected tab, selected chip); null outside the look. */
@Composable
public fun festiveGold(): Pair<Color, Color>? {
    if (!LocalFestive.current.showColors) return null
    return if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        Color(0xFF4A3A0E) to Color(0xFFFFD54F)
    } else {
        Color(0xFFFFE9A8) to Color(0xFF3A2A00)
    }
}

/** The hanging string of lights above a screen title, below the status bar; nothing outside the season. */
@Composable
public fun FestiveHeaderGarland() {
    if (LocalFestive.current.showLights) {
        HangingGarland(Modifier.windowInsetsPadding(WindowInsets.statusBars))
    }
}

/**
 * A screen's top bar with the hanging garland above it in the season. [topBar] gets no ColumnScope receiver,
 * so scoped calls inside it (AnimatedVisibility) keep resolving as before. Pair with [festiveTopBarInsets].
 */
@Composable
public fun FestiveTopBar(topBar: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Column {
        FestiveHeaderGarland()
        topBar()
    }
}

/** Top bar insets under [FestiveHeaderGarland]: the garland already sits below the status bar. */
@Composable
public fun festiveTopBarInsets(default: WindowInsets): WindowInsets =
    if (LocalFestive.current.showLights) WindowInsets(0, 0, 0, 0) else default

/**
 * Light snow over the app: [FLAKES] dots at low opacity, one Canvas, about 20 fps, paused in the background.
 * Draws nothing when "remove animations" is on. It never takes touches.
 */
@Composable
public fun SnowOverlay(modifier: Modifier = Modifier) {
    if (rememberReduceMotion()) return
    val flakes = remember { FloatArray(FLAKES * 5) { Random.nextFloat() } } // x, y, radius, speed, phase
    val time = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = withFrameNanos { it }
            while (true) {
                // 20 fps is enough for slow, small flakes. Sleeping between frames (instead of skipping vsyncs)
                // keeps the process asleep too, not just the GPU.
                delay(FRAME_MS)
                val now = withFrameNanos { it }
                time.floatValue += ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
            }
        }
    }
    val snow = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) SNOW_ON_DARK else SNOW_ON_LIGHT
    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val t = time.floatValue
        for (i in 0 until FLAKES) {
            val o = i * 5
            val speed = 0.03f + flakes[o + 3] * 0.05f
            val y = ((flakes[o + 1] + speed * t) % 1f) * size.height
            val x = ((flakes[o] + 0.02f * sin(t * 0.5f + flakes[o + 4] * 6.28f)) % 1f) * size.width
            drawCircle(snow, radius = (0.9f + flakes[o + 2] * 1.6f).dp.toPx(), center = Offset(x, y))
        }
    }
}

private const val FLAKES = 45
private const val FRAME_MS = 50L
private val SNOW_ON_DARK = Color.White.copy(alpha = 0.28f)

// White flakes vanish on a light surface: icy blue there.
private val SNOW_ON_LIGHT = Color(0xFF7FA8D0).copy(alpha = 0.45f)
private const val OFF_BULB_ALPHA = 0.3f
