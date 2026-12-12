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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.jabook.app.jabook.compose.core.util.rememberReduceMotion
import kotlinx.coroutines.delay
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/*
 * Snow that reads as snow, not as dots: three depth layers like a camera sees it (far: small, dim, soft, slow;
 * middle: in focus, glinting; near: big, blurred bokeh, fast), soft radial sprites instead of hard circles,
 * gusty wind from three incommensurate sines that pushes near flakes harder (parallax), and each flake with its
 * own sway and a size that "breathes" as it tumbles. All state lives in FloatArrays: no allocation per frame.
 */

internal const val FLAKE_COUNT = 90
private const val FAR_EDGE = 0.35f
private const val NEAR_EDGE = 0.75f
private const val FRAME_MS = 33L // ~30 fps; the process sleeps between frames

/** Flake state: x, y in 0..1 of the screen; z 0 = far … 1 = near; per-flake size factor, sway phase/frequency/amplitude. */
internal class SnowField(
    random: Random = Random.Default,
) {
    val x = FloatArray(FLAKE_COUNT)
    val y = FloatArray(FLAKE_COUNT)
    val z = FloatArray(FLAKE_COUNT)
    val size = FloatArray(FLAKE_COUNT)
    val phase = FloatArray(FLAKE_COUNT)
    val freq = FloatArray(FLAKE_COUNT)
    val sway = FloatArray(FLAKE_COUNT)

    /** y before the last step, to see a flake cross a snow surface. */
    val prevY = FloatArray(FLAKE_COUNT)

    init {
        // 60 % far, 30 % middle, 10 % near; sorted so near flakes are drawn last, on top.
        val depths =
            List(FLAKE_COUNT) {
                val u = random.nextFloat()
                when {
                    u < 0.6f -> random.nextFloat() * FAR_EDGE
                    u < 0.9f -> FAR_EDGE + random.nextFloat() * (NEAR_EDGE - FAR_EDGE)
                    else -> NEAR_EDGE + random.nextFloat() * (1f - NEAR_EDGE)
                }
            }.sorted()
        for (i in 0 until FLAKE_COUNT) {
            z[i] = depths[i]
            x[i] = random.nextFloat()
            y[i] = random.nextFloat()
            size[i] = 0.75f + random.nextFloat() * 0.5f
            phase[i] = random.nextFloat() * 6.28f
            freq[i] = 0.7f + random.nextFloat() * 1.6f
            sway[i] = 5f + random.nextFloat() * 16f
        }
    }

    /** Advances every flake by [dt] seconds at time [t] on a [width] x [height] px field ([density] px per dp). */
    fun step(
        t: Float,
        dt: Float,
        width: Float,
        height: Float,
        density: Float,
        random: Random = Random.Default,
    ) {
        if (width <= 0f || height <= 0f) return
        val gust = wind(t)
        for (i in 0 until FLAKE_COUNT) {
            val depth = z[i]
            val speed = (12f + 60f * depth.pow(1.3f)) * density
            prevY[i] = y[i]
            y[i] += speed * dt / height
            x[i] += (gust * (0.2f + 0.8f * depth) + sway[i] * sin(freq[i] * t + phase[i])) * density * dt / width
            if (y[i] > 1.05f) {
                y[i] = -0.05f
                x[i] = random.nextFloat()
            }
            if (x[i] > 1.05f) {
                x[i] -= 1.1f
            } else if (x[i] < -0.05f) {
                x[i] += 1.1f
            }
        }
    }
}

/** Gusts that never repeat exactly: three sines with unrelated periods, in dp per second. */
internal fun wind(t: Float): Float = 9f + 13f * sin(t * 0.11f) + 8f * sin(t * 0.29f + 1.3f) + 5f * sin(t * 0.73f + 0.4f)

/** A soft spot drawn once: [core] at the centre fading to transparent; [softness] 1 = all blur (near-field bokeh). */
private fun flakeSprite(
    softness: Float,
    core: Color,
    px: Int = 64,
): ImageBitmap {
    val bitmap = ImageBitmap(px, px)
    val r = px / 2f
    Canvas(bitmap).drawCircle(
        Offset(r, r),
        r,
        Paint().apply {
            shader =
                RadialGradientShader(
                    Offset(r, r),
                    r,
                    listOf(core, core.copy(alpha = 0.85f), core.copy(alpha = 0f)),
                    listOf(0f, (1f - softness).coerceAtLeast(0.05f), 1f),
                )
        },
    )
    return bitmap
}

/**
 * Snow over the app at about 30 fps, paused in the background, nothing under "remove animations". Callers already
 * skip it on weak devices and in battery saver ([FestiveState.showSnow]). It never takes touches.
 */
@Composable
public fun SnowOverlay(modifier: Modifier = Modifier) {
    if (rememberReduceMotion()) return
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    // White with a cold tint on dark surfaces; on light ones white vanishes, so an icy blue.
    val core = if (dark) Color(0xFFF4F9FF) else Color(0xFF8DB4DA)
    val far = remember(core) { flakeSprite(0.75f, core) }
    val mid = remember(core) { flakeSprite(0.4f, core) }
    val near = remember(core) { flakeSprite(0.97f, core) }
    val field = remember { SnowField() }
    val time = remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density
    val area = remember { FloatArray(2) } // canvas size in px, written by the draw pass
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val world = LocalSnowWorld.current
    LaunchedEffect(lifecycle, density) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = withFrameNanos { it }
            while (true) {
                delay(FRAME_MS)
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                val t = time.floatValue + dt
                field.step(t, dt, area[0], area[1], density)
                world?.let { settleOnCaps(field, it, area[0], area[1], dt) }
                time.floatValue = t // one state write per frame: the draw pass below re-runs
            }
        }
    }
    Canvas(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { world?.overlayOrigin = it.boundsInRoot().topLeft }
            .clearAndSetSemantics {},
    ) {
        area[0] = size.width
        area[1] = size.height
        val t = time.floatValue
        for (i in 0 until FLAKE_COUNT) {
            val depth = field.z[i]
            val isNear = depth >= NEAR_EDGE
            val radius = (0.8f + 4.2f * depth.pow(1.6f)) * field.size[i] * (if (isNear) 1.9f else 1f) * density
            val tumble = radius * (1f + 0.18f * sin(2f * field.freq[i] * t + field.phase[i]))
            val alpha =
                when {
                    depth < FAR_EDGE -> 0.22f + 0.9f * depth
                    isNear -> 0.42f
                    else -> 0.8f + 0.15f * sin(3f * field.freq[i] * t + field.phase[i]) // glint in focus
                } * (if (dark) 0.85f else 0.75f)
            val sprite =
                when {
                    depth < FAR_EDGE -> far
                    isNear -> near
                    else -> mid
                }
            val side = (tumble * 2f).toInt().coerceAtLeast(1)
            drawImage(
                sprite,
                dstOffset = IntOffset((field.x[i] * size.width - tumble).toInt(), (field.y[i] * size.height - tumble).toInt()),
                dstSize = IntSize(side, side),
                alpha = alpha.coerceIn(0f, 1f),
            )
        }
        world?.let { w ->
            val origin = w.overlayOrigin
            for (s in 0 until SnowWorld.MAX_CRUMBS) {
                val o = s * 5
                if (w.crumbs[o + 4] <= 0f) continue
                drawCircle(
                    Color.White.copy(alpha = (w.crumbs[o + 4] / 1.2f).coerceIn(0f, 1f)),
                    radius = 1.6f * density,
                    center = Offset(w.crumbs[o] - origin.x, w.crumbs[o + 1] - origin.y),
                )
            }
        }
    }
}

/**
 * Mid-layer flakes (in focus) that cross a cap's surface this frame stick to it and restart from the top;
 * every cap regrows and the crumbs fly. Caps are in root coordinates, the field in overlay-local 0..1.
 */
private fun settleOnCaps(
    field: SnowField,
    world: SnowWorld,
    width: Float,
    height: Float,
    dt: Float,
) {
    if (width <= 0f || height <= 0f) return
    val origin = world.overlayOrigin
    val caps = world.caps.values
    for (i in 0 until FLAKE_COUNT) {
        val depth = field.z[i]
        if (depth < FAR_EDGE || depth >= NEAR_EDGE) continue
        val fx = field.x[i] * width + origin.x
        val fy = field.y[i] * height + origin.y
        val py = field.prevY[i] * height + origin.y
        for ((cap, bounds) in caps) {
            if (fx <= bounds.left || fx >= bounds.right) continue
            val j = cap.indexAt(fx - bounds.left)
            val surface = bounds.top + cap.edge[j] - cap.height[j]
            if (py < surface && fy >= surface) {
                cap.deposit(fx - bounds.left)
                field.y[i] = -0.03f
                field.x[i] = Random.nextFloat()
                break
            }
        }
    }
    for ((cap, _) in caps) cap.regrow(dt)
    world.stepCrumbs(dt)
}
