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

package com.jabook.app.jabook.compose.core.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.sp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl
import com.jabook.app.jabook.compose.data.model.AppFont
import com.jabook.app.jabook.ui.theme.InterFontFamily
import com.jabook.app.jabook.ui.theme.brandSettings

/**
 * Logger for FontUtils.
 */
private val fontUtilsLogger by lazy { LoggerFactoryImpl().get("FontUtils") }

/**
 * Utility for creating FontFamily based on AppFont selection.
 *
 * Supports both bundled fonts (Inter) and downloadable Google Fonts.
 * Uses Google Fonts Provider for downloading fonts on demand.
 */
public object FontUtils {
    private val provider =
        androidx.compose.ui.text.googlefonts.GoogleFont.Provider(
            providerAuthority = "com.google.android.gms.fonts",
            providerPackage = "com.google.android.gms",
            certificates = R.array.com_google_android_gms_fonts_certs,
        )

    // ponytail: axes mirror bundled InterVariableFontFamily (Type.kt) — wdth 100, opsz per weight;
    // downloaded fonts without those axes ignore the settings gracefully.
    private fun loadGoogleFontFamily(fontName: String): FontFamily =
        FontFamily(
            Font(
                googleFont = GoogleFont(fontName),
                fontProvider = provider,
                weight = FontWeight.Normal,
                variationSettings = brandSettings(FontWeight.Normal, opsz = 16.sp),
            ),
            Font(
                googleFont = GoogleFont(fontName),
                fontProvider = provider,
                weight = FontWeight.Medium,
                variationSettings = brandSettings(FontWeight.Medium, opsz = 16.sp),
            ),
            Font(
                googleFont = GoogleFont(fontName),
                fontProvider = provider,
                weight = FontWeight.SemiBold,
                variationSettings = brandSettings(FontWeight.SemiBold, opsz = 32.sp),
            ),
            Font(
                googleFont = GoogleFont(fontName),
                fontProvider = provider,
                weight = FontWeight.Bold,
                variationSettings = brandSettings(FontWeight.Bold, opsz = 57.sp),
            ),
        )

    @Composable
    public fun getFontFamily(font: AppFont): FontFamily {
        val context = LocalContext.current
        return remember(font) {
            when (font) {
                AppFont.DEFAULT -> InterFontFamily
                AppFont.SYSTEM -> FontFamily.SansSerif
                else -> {
                    font.googleFontName?.let { fontName ->
                        try {
                            loadGoogleFontFamily(fontName)
                        } catch (e: Exception) {
                            fontUtilsLogger.w(e) { "Failed to load font: $fontName" }
                            InterFontFamily
                        }
                    } ?: InterFontFamily
                }
            }
        }
    }

    /**
     * Creates FontFamily synchronously (for non-Composable contexts).
     * Note: This may block if font needs to be downloaded.
     */
    public fun getFontFamilySync(
        font: AppFont,
        context: Context,
    ): FontFamily =
        when (font) {
            AppFont.DEFAULT -> InterFontFamily
            AppFont.SYSTEM -> FontFamily.SansSerif
            else -> {
                font.googleFontName?.let { fontName ->
                    try {
                        loadGoogleFontFamily(fontName)
                    } catch (e: Exception) {
                        fontUtilsLogger.w(e) { "Failed to load font: $fontName" }
                        InterFontFamily
                    }
                } ?: InterFontFamily
            }
        }
}
