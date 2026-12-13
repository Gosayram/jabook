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

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Thin progress bar for cards, mini-player, detail progress, and downloads.
 *
 * Material 3 Expressive wavy indicator by default (like Play Store downloads); [wavy] = false
 * gives the flat bar for tight overlays. Both carry progress semantics and RTL support.
 * The stop dot is gated on track contrast (<3:1 needs it).
 *
 * @param progress Progress fraction 0..1
 * @param modifier Modifier for width/height
 * @param trackColor Background track color (defaults suit overlays on artwork;
 * pass `colorScheme`-derived colors when placed on themed surfaces)
 * @param progressColor Filled progress color
 * @param height Stroke thickness; the wavy container adds room for the wave around it
 * @param drawStopIndicator override the contrast gate; null = auto
 * @param wavy wavy (default) or flat
 * @param moving whether the wave travels (pass false for paused playback)
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
public fun ThinProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    trackColor: Color = Color.White.copy(alpha = 0.2f),
    progressColor: Color = Color.White.copy(alpha = 0.8f),
    height: Dp = 3.dp,
    drawStopIndicator: Boolean? = null,
    wavy: Boolean = true,
    moving: Boolean = true,
) {
    val shouldDrawStop = drawStopIndicator ?: (trackColor.alpha < 0.25f)
    val value = progress.coerceIn(0f, 1f).takeIf { it.isFinite() } ?: 0f
    if (wavy && com.jabook.app.jabook.compose.feature.festive.LocalFestive.current.showLights) {
        // Winter look: the wave becomes a string of lights, lit up to the progress.
        com.jabook.app.jabook.compose.feature.festive.GarlandProgress(
            progress = value,
            modifier =
                modifier.semantics {
                    progressBarRangeInfo =
                        androidx.compose.ui.semantics
                            .ProgressBarRangeInfo(value, 0f..1f)
                },
            height = 16.dp,
        )
    } else if (wavy) {
        val stroke = wavyStroke(height)
        LinearWavyProgressIndicator(
            progress = { value },
            // The wave fills the container height: ~2.5x the stroke keeps a thin strip calm.
            modifier = modifier.fillMaxWidth().height(height * 2 + 2.dp),
            color = progressColor,
            trackColor = trackColor,
            stroke = stroke,
            trackStroke = stroke,
            stopSize = if (shouldDrawStop) height else 0.dp,
            wavelength = height * 10,
            // A still wave for paused media: motion signals "playing".
            waveSpeed = if (moving) height * 10 else 0.dp,
        )
    } else if (shouldDrawStop) {
        LinearProgressIndicator(
            progress = { value },
            modifier = modifier.fillMaxWidth().height(height),
            color = progressColor,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
        )
    } else {
        LinearProgressIndicator(
            progress = { value },
            modifier = modifier.fillMaxWidth().height(height),
            color = progressColor,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}
