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

import android.content.res.Resources
import com.jabook.app.jabook.R
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/**
 * Centralized formatters for UI display values.
 *
 * Use these throughout the app to ensure consistent formatting of
 * duration, speed, size, and other numeric values.
 */
public object UiFormatters {
    private val STRIP_NUMERIC_PREFIX_REGEX = Regex("^\\d+[.)\\s]+")

    public fun formatDuration(ms: Long): String =
        ms.coerceAtLeast(0).milliseconds.toComponents { hours, minutes, seconds, _ ->
            when {
                hours > 0 -> String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
                else -> String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
            }
        }

    public fun formatDurationCompact(ms: Long): String =
        ms.coerceAtLeast(0).milliseconds.toComponents { hours, minutes, _, _ ->
            val totalSeconds = ms.coerceAtLeast(0) / 1000
            when {
                hours > 0 -> "${hours}h ${minutes}m"
                minutes > 0 -> "${minutes}m"
                else -> "${totalSeconds}s"
            }
        }

    /** Localized [formatDurationCompact] for UI ("1ч 30м", "25м", "<1м"); the plain one stays for logs. */
    public fun formatDurationCompact(
        ms: Long,
        resources: Resources,
    ): String =
        ms.coerceAtLeast(0).milliseconds.toComponents { hours, minutes, _, _ ->
            when {
                hours > 0 -> resources.getString(R.string.duration_hm, hours, minutes)
                minutes > 0 -> resources.getString(R.string.duration_m, minutes)
                else -> resources.getString(R.string.duration_less_minute)
            }
        }

    public fun formatTimeRemaining(ms: Long): String {
        if (ms <= 0) return ""
        return ms.coerceAtLeast(0).milliseconds.toComponents { hours, minutes, seconds, _ ->
            when {
                hours > 0 -> "-$hours:${String.format(Locale.getDefault(), "%02d", minutes)}"
                else -> "-${String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)}"
            }
        }
    }

    public fun formatSpeed(speed: Float): String {
        val rounded = (Math.round(speed * 20.0) / 20.0).toFloat()
        return if (rounded == rounded.toInt().toFloat()) {
            "${rounded.toInt()}x"
        } else {
            String.format(Locale.getDefault(), "%.1fx", rounded)
        }
    }

    public fun formatSpeedDisplay(speed: Float): String = String.format(Locale.getDefault(), "%.2fx", speed)

    public fun formatFileSize(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        val kb = safeBytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.getDefault(), "%.1f GB", gb)
            mb >= 1.0 -> String.format(Locale.getDefault(), "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.getDefault(), "%.0f KB", kb)
            else -> "$safeBytes B"
        }
    }

    /** Localized variant for user-visible size display. */
    public fun formatFileSize(
        bytes: Long,
        resources: Resources,
    ): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        val kb = safeBytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> resources.getString(R.string.size_gb, gb)
            mb >= 1.0 -> resources.getString(R.string.size_mb, mb)
            kb >= 1.0 -> resources.getString(R.string.size_kb, kb)
            else -> resources.getString(R.string.size_bytes, safeBytes)
        }
    }

    public fun formatSpeedBytes(bytesPerSecond: Long): String = formatFileSize(bytesPerSecond) + "/s"

    private val SIZE_TEXT = Regex("""(\d+(?:[.,]\d+)?)\s*(TB|GB|MB|KB|ТБ|ГБ|МБ|КБ|B|Б)""", RegexOption.IGNORE_CASE)

    /**
     * Bytes in a size text such as "1.5 GB", "610,0 MB" (the index stores the device locale's decimal comma) or
     * "263,6 МБ"; null when there is none. Callers that read only a dot turned "610,0 MB" into 0 or "0 MB".
     */
    public fun parseSizeBytes(text: String): Long? {
        val match = SIZE_TEXT.find(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit =
            when (match.groupValues[2].uppercase()) {
                "TB", "ТБ" -> 1L shl 40
                "GB", "ГБ" -> 1L shl 30
                "MB", "МБ" -> 1L shl 20
                "KB", "КБ" -> 1L shl 10
                else -> 1L
            }
        return (value * unit).toLong()
    }

    /** A stored size text in the UI's units ("610.0 MB" -> "610,0 МБ"); unparsable text is shown as is. */
    public fun localizeSizeText(
        text: String,
        resources: Resources,
    ): String = parseSizeBytes(text)?.let { formatFileSize(it, resources) } ?: text

    /** Localized speed ("2,4 МБ/с"); the plain variant above mixes Latin units into Russian UI. */
    public fun formatSpeedBytes(
        bytesPerSecond: Long,
        resources: Resources,
    ): String = resources.getString(R.string.speed_per_second, formatFileSize(bytesPerSecond, resources))

    /** Localized time left: "1ч 5м", "≈ 12 мин", "<1м"; "--" when unknown (negative). */
    public fun formatEta(
        seconds: Long,
        resources: Resources,
    ): String {
        if (seconds < 0) return "--"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        return when {
            hours > 0 -> resources.getString(R.string.duration_hm, hours, minutes)
            minutes > 0 -> resources.getString(R.string.eta_approx_min, minutes)
            else -> resources.getString(R.string.duration_less_minute)
        }
    }

    public fun formatMegaBytes(mb: Float): String {
        if (mb >= 1024) {
            return String.format(Locale.getDefault(), "%.1f GB", mb / 1024)
        }
        return String.format(Locale.getDefault(), "%.0f MB", mb)
    }

    /** Epoch seconds as a medium localized date ("12 мар. 2026 г." / "Mar 12, 2026"); null for unknown (<= 0). */
    public fun formatDate(
        epochSec: Long?,
        locale: Locale,
    ): String? =
        epochSec?.takeIf { it > 0 }?.let {
            java.time.Instant
                .ofEpochSecond(it)
                .atZone(java.time.ZoneId.systemDefault())
                .format(
                    java.time.format.DateTimeFormatter
                        .ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
                        .withLocale(locale),
                )
        }

    public fun formatPercent(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%"

    public fun formatChapterNumber(
        index: Int,
        total: Int,
    ): String = "${index + 1} / $total"

    /**
     * Strips leading numeric prefixes like "1.", "01.", "12) " from strings.
     * Used to avoid duplication when chapter display number is prepended.
     */
    public fun stripLeadingNumericPrefix(title: String): String = title.replace(STRIP_NUMERIC_PREFIX_REGEX, "").trim()
}
