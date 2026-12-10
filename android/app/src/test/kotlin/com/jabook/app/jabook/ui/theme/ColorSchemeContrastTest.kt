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

package com.jabook.app.jabook.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG AA: every text role must reach 4.5:1 on the surface it is drawn on, in every brand scheme. */
class ColorSchemeContrastTest {
    @Test
    fun `text roles meet WCAG AA contrast in all brand schemes`() {
        val schemes =
            mapOf(
                "beta light" to BetaLightColorScheme,
                "beta dark" to BetaDarkColorScheme,
                "prod light" to ProdLightColorScheme,
                "prod dark" to ProdDarkColorScheme,
            )
        val failures =
            schemes.flatMap { (name, scheme) ->
                textPairs(scheme).mapNotNull { (role, pair) ->
                    val ratio = contrast(pair.first, pair.second)
                    if (ratio < MIN_TEXT_CONTRAST) "$name $role = ${"%.2f".format(ratio)}" else null
                }
            }
        assertTrue("Low contrast:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `status icon tints reach 3 to 1 on their theme surface`() {
        val light = listOf(MirrorHealthGreenLight, MirrorHealthYellowLight, MirrorHealthRedLight, SeederGreenLight, LeecherOrangeLight)
        val dark = listOf(MirrorHealthGreen, MirrorHealthYellow, MirrorHealthRed, SeederGreen, LeecherOrange)
        val pairs =
            listOf(BetaLightColorScheme, ProdLightColorScheme).flatMap { s -> light.map { it to s.surface } } +
                listOf(BetaDarkColorScheme, ProdDarkColorScheme).flatMap { s -> dark.map { it to s.surface } }
        val low = pairs.filter { (tint, surface) -> contrast(tint, surface) < MIN_ICON_CONTRAST }
        assertTrue("Low icon contrast: $low", low.isEmpty())
    }

    private fun textPairs(s: ColorScheme): Map<String, Pair<Color, Color>> =
        mapOf(
            "onBackground/background" to (s.onBackground to s.background),
            "onSurface/surface" to (s.onSurface to s.surface),
            "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
            "onSurfaceVariant/surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
            "onPrimary/primary" to (s.onPrimary to s.primary),
            "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
            "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
            "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
            "onError/error" to (s.onError to s.error),
            "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
            "primary/surface (text buttons)" to (s.primary to s.surface),
            "error/surface (error text)" to (s.error to s.surface),
        )

    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return (maxOf(la, lb) / minOf(la, lb)).toDouble()
    }

    private companion object {
        const val MIN_TEXT_CONTRAST = 4.5
        const val MIN_ICON_CONTRAST = 3.0
    }
}
