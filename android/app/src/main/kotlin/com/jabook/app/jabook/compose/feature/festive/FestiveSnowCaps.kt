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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Snow lying on the top edge of an element, as a height map over [widthPx] px. It only holds where the edge is
 * flat (a round button keeps a cap on top only), grows where mid-layer flakes land, slides into natural mounds
 * (angle of repose), shakes off on a press and grows back over about half a minute.
 */
public class SnowCap(
    public val widthPx: Int,
    radiusPx: Float,
    private val maxHeight: Float,
    random: Random = Random.Default,
) {
    public val points: Int = (widthPx / 2).coerceAtLeast(3)

    /** Distance of the element's top edge below its bounds at each point (the rounded corners dip). */
    public val edge: FloatArray = FloatArray(points)

    /** 1 on a flat top, falling to 0 where the corner gets too steep for snow. */
    public val flat: FloatArray = FloatArray(points)
    public val height: FloatArray = FloatArray(points)
    private val rest = FloatArray(points)

    /** Bumped on every change so the cap redraws (read in the draw phase only). */
    public var version: Int by mutableIntStateOf(0)
        private set

    init {
        val phases = FloatArray(3) { random.nextFloat() * 6.28f }
        val r = radiusPx.coerceAtMost(widthPx / 2f)
        for (i in 0 until points) {
            val x = i * widthPx / (points - 1f)
            val d =
                when {
                    x < r -> r - x
                    x > widthPx - r -> x - (widthPx - r)
                    else -> 0f
                }
            val q = sqrt((r * r - d * d).coerceAtLeast(0.01f))
            edge[i] = if (d > 0f) r - q else 0f
            flat[i] = (1f - (if (d > 0f) d / q else 0f) * 1.1f).coerceIn(0f, 1f).pow(1.5f)
            rest[i] =
                maxHeight * flat[i] *
                (0.45f + 0.22f * sin(x * 0.05f + phases[0]) + 0.13f * sin(x * 0.13f + phases[1]) + 0.07f * sin(x * 0.31f + phases[2]))
        }
    }

    /** Index of the point under [x] (px from the element's left). */
    public fun indexAt(x: Float): Int = (x / widthPx * (points - 1)).roundToInt().coerceIn(0, points - 1)

    /** A flake landed at [x]: a small mound that then slides to its angle of repose. */
    public fun deposit(x: Float) {
        val i = indexAt(x)
        if (flat[i] < 0.2f) return
        for (j in -4..4) {
            val k = i + j
            if (k in 0 until points) height[k] += 1.3f * exp(-j * j / 6f) * flat[k]
        }
        settle()
    }

    private fun settle() {
        for (k in 0 until points - 1) {
            val d = height[k] - height[k + 1]
            if (abs(d) > REPOSE) {
                val move = (abs(d) - REPOSE) / 2f * sign(d)
                height[k] -= move
                height[k + 1] += move
            }
        }
        for (k in 0 until points) height[k] = height[k].coerceAtMost(maxHeight * 1.5f * flat[k])
        version++
    }

    /** Knocks most of the snow off; returns where crumbs fly from (px, element-local). */
    public fun shakeOff(): List<Offset> {
        val crumbs =
            (0 until points step (points / 30).coerceAtLeast(3)).filter { height[it] > 0.6f }.map {
                Offset(
                    it * widthPx / (points - 1f),
                    edge[it] - height[it],
                )
            }
        for (k in 0 until points) height[k] *= 0.04f
        version++
        return crumbs
    }

    /** Grows toward the resting shape: most of it in about a minute. */
    public fun regrow(dt: Float) {
        var changed = false
        val rate = (dt * 0.025f).coerceAtMost(1f)
        for (k in 0 until points) {
            if (rest[k] - height[k] > 0.02f) {
                height[k] += (rest[k] - height[k]) * rate
                changed = true
            }
        }
        if (changed) version++
    }

    private companion object {
        const val REPOSE = 0.9f
    }
}

/** Where the snow lies on screen (root coordinates) and the crumbs in flight; driven by [SnowOverlay]'s frame loop. */
public class SnowWorld {
    internal val caps = LinkedHashMap<Any, Pair<SnowCap, Rect>>()

    /** Snow kept for elements that left the screen, so it is still there when they come back. */
    internal val kept =
        object : LinkedHashMap<Any, SnowCap>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, SnowCap>?): Boolean = size > MAX_KEPT
        }
    internal val crumbs = FloatArray(MAX_CRUMBS * 5) // x, y, vx, vy, life (s); life <= 0 = free
    internal var overlayOrigin: Offset = Offset.Zero

    internal fun addCrumbs(
        origin: Offset,
        points: List<Offset>,
        random: Random = Random.Default,
    ) {
        var slot = 0
        for (p in points) {
            while (slot < MAX_CRUMBS && crumbs[slot * 5 + 4] > 0f) slot++
            if (slot >= MAX_CRUMBS) return
            val o = slot * 5
            crumbs[o] = origin.x + p.x
            crumbs[o + 1] = origin.y + p.y
            crumbs[o + 2] = (random.nextFloat() - 0.5f) * 160f
            crumbs[o + 3] = -60f - random.nextFloat() * 120f
            crumbs[o + 4] = 1.2f
        }
    }

    internal fun stepCrumbs(dt: Float) {
        for (s in 0 until MAX_CRUMBS) {
            val o = s * 5
            if (crumbs[o + 4] <= 0f) continue
            crumbs[o + 3] += 900f * dt
            crumbs[o] += crumbs[o + 2] * dt
            crumbs[o + 1] += crumbs[o + 3] * dt
            crumbs[o + 4] -= dt
        }
    }

    internal companion object {
        const val MAX_CRUMBS = 80
        const val MAX_KEPT = 150
    }
}

public val LocalSnowWorld: androidx.compose.runtime.ProvidableCompositionLocal<SnowWorld?> = staticCompositionLocalOf { null }

/**
 * Lets snow settle on this element's top edge ([cornerRadius] = its corner rounding; half the size for a circle).
 * A press shakes it off without consuming the touch, so the element still works. Only while snow falls.
 */
@Composable
public fun Modifier.snowy(
    key: Any,
    cornerRadius: Dp,
    /** Gap between the layout's top and the visible top (e.g. a 32 dp chip in a 48 dp touch target). */
    topInset: Dp = 0.dp,
): Modifier {
    val world = LocalSnowWorld.current ?: return this
    if (!LocalFestive.current.showSnow) return this
    val density = LocalDensity.current
    val holder = remember(key) { arrayOfNulls<SnowCap>(1) }
    var capVersion by remember(key) { mutableIntStateOf(0) }
    DisposableEffect(key) { onDispose { world.caps.remove(key) } }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return this
        .onGloballyPositioned { coords ->
            val width = coords.size.width
            val cap =
                holder[0]?.takeIf { it.widthPx == width }
                    ?: world.kept[key]?.takeIf { it.widthPx == width }?.also {
                        holder[0] = it
                        capVersion++
                    }
                    ?: SnowCap(
                        widthPx = width,
                        radiusPx = with(density) { cornerRadius.toPx() },
                        maxHeight = (width * 0.05f).coerceIn(3f * density.density, 7f * density.density),
                    ).also {
                        holder[0] = it
                        world.kept[key] = it
                        capVersion++
                    }
            val inset = with(density) { topInset.toPx() }
            world.caps[key] = cap to coords.boundsInRoot().let { it.copy(top = it.top + inset) }
        }.pointerInput(key) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                val cap = holder[0] ?: return@awaitEachGesture
                world.caps[key]?.second?.let { bounds -> world.addCrumbs(bounds.topLeft, cap.shakeOff()) }
            }
        }.drawWithContent {
            drawContent()
            capVersion // a new cap after a width change
            val cap = holder[0] ?: return@drawWithContent
            cap.version // redraw whenever the snow changes
            val inset = topInset.toPx()
            val step = size.width / (cap.points - 1)
            val path =
                Path().apply {
                    moveTo(0f, cap.edge[0] - cap.height[0])
                    for (i in 1 until cap.points) lineTo(i * step, cap.edge[i] - cap.height[i])
                    for (i in cap.points - 1 downTo 0) lineTo(i * step, cap.edge[i] + min(1.4f * density.density, cap.height[i] * 0.5f))
                    close()
                }
            translate(top = inset + 1.5f * density.density) { drawPath(path, if (dark) Color(0x8C000F28) else Color(0x2E1A3550)) }
            translate(top = inset) {
                drawPath(
                    path,
                    Brush.verticalGradient(
                        listOf(Color.White, Color(0xFFE8F2FC), Color(0xFFB9D2EC)),
                        startY = -cap.height.max(),
                        endY = cap.edge.max() + 2f,
                    ),
                )
                // White on a light surface vanishes: outline the top of the snow in the light theme.
                if (!dark) {
                    val top =
                        Path().apply {
                            // One line from the first to the last snowy point: bare corners would outline the
                            // element itself, and per-mound pieces read as a dashed glitch while snow is thin.
                            val minH = density.density
                            val first = (0 until cap.points).firstOrNull { cap.height[it] >= minH } ?: return@apply
                            val last = (cap.points - 1 downTo first).first { cap.height[it] >= minH }
                            moveTo(first * step, cap.edge[first] - cap.height[first])
                            for (i in first + 1..last) lineTo(i * step, cap.edge[i] - cap.height[i])
                        }
                    drawPath(top, Color(0x661A3550), style = Stroke(width = 1.2f * density.density))
                }
            }
        }
}

/**
 * Snowy hills at the bottom of a screen: three layers, fir trees with snowy tops on the far one, a cottage with a
 * warm window on the middle one (the window glows with the twinkle clock), the near one rising to the right.
 */
@Composable
public fun FestiveHills(modifier: Modifier = Modifier) {
    if (!LocalFestive.current.active) return
    val clock = LocalFestiveClock.current
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val far = if (dark) Color(0xFF5E7698) else Color(0xFFC9D8EA)
    val mid = if (dark) Color(0xFF8FA6C4) else Color(0xFFDCE7F3)
    val near = if (dark) Color(0xFFC3D3E7) else Color(0xFFEEF4FA)
    val fir = if (dark) Color(0xFF1F3B33) else Color(0xFF3E6B5A)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(110.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height

                fun hill(
                    base: Float,
                    amp: Float,
                    waves: Float,
                    phase: Float,
                    rise: Float,
                ) = Path().apply {
                    moveTo(0f, h)
                    var x = 0f
                    while (x <= w) {
                        val y = base - amp * sin(x / w * waves * 6.28f + phase) - rise * (x / w)
                        lineTo(x, y)
                        x += 6f
                    }
                    lineTo(w, h)
                    close()
                }

                fun surface(
                    x: Float,
                    base: Float,
                    amp: Float,
                    waves: Float,
                    phase: Float,
                    rise: Float,
                ) = base - amp * sin(x / w * waves * 6.28f + phase) - rise * (x / w)
                val farPath = hill(h * 0.42f, h * 0.08f, 1.6f, 0.8f, 0f)
                val midPath = hill(h * 0.62f, h * 0.07f, 1.1f, 2.4f, 0f)
                val nearPath = hill(h * 0.92f, h * 0.05f, 0.7f, 4.0f, h * 0.35f)
                val trees =
                    listOf(0.12f, 0.2f, 0.27f, 0.66f, 0.74f, 0.9f).map { f ->
                        val x = f * w
                        Offset(x, surface(x, h * 0.42f, h * 0.08f, 1.6f, 0.8f, 0f))
                    }
                val houseX = w * 0.46f
                val houseBase = surface(houseX, h * 0.62f, h * 0.07f, 1.1f, 2.4f, 0f)
                val unit = h / 110f
                onDrawBehind {
                    drawPath(farPath, far)
                    trees.forEachIndexed { i, top ->
                        val th = (22f + (i % 3) * 6f) * unit
                        val tw = th * 0.62f
                        val tree =
                            Path().apply {
                                moveTo(top.x, top.y - th)
                                lineTo(top.x + tw / 2, top.y + 2 * unit)
                                lineTo(top.x - tw / 2, top.y + 2 * unit)
                                close()
                            }
                        drawPath(tree, fir)
                        val cap =
                            Path().apply {
                                moveTo(top.x, top.y - th)
                                lineTo(top.x + tw * 0.18f, top.y - th * 0.66f)
                                lineTo(top.x - tw * 0.18f, top.y - th * 0.66f)
                                close()
                            }
                        drawPath(cap, Color.White)
                    }
                    drawPath(midPath, mid)
                    // Cottage: walls, snowy roof, a warm window that slowly breathes.
                    val bw = 30f * unit
                    val bh = 20f * unit
                    drawRect(Color(0xFF6B4A3A), topLeft = Offset(houseX - bw / 2, houseBase - bh), size = Size(bw, bh))
                    val roof =
                        Path().apply {
                            moveTo(houseX - bw * 0.65f, houseBase - bh)
                            lineTo(houseX, houseBase - bh - 14f * unit)
                            lineTo(houseX + bw * 0.65f, houseBase - bh)
                            close()
                        }
                    drawPath(roof, Color.White)
                    val glow = clock?.let { 0.75f + 0.25f * sin(it() * 1.3f) } ?: 1f
                    val win = 8f * unit
                    drawCircle(Color(0x55FFC857), radius = win * 1.4f * glow, center = Offset(houseX, houseBase - bh * 0.5f))
                    drawRect(
                        Color(0xFFFFD36B).copy(alpha = glow),
                        topLeft = Offset(houseX - win / 2, houseBase - bh * 0.5f - win / 2),
                        size = Size(win, win),
                    )
                    drawPath(nearPath, near)
                }
            },
    )
}
