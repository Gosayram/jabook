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

import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

/** Winter holiday look: on by date (AUTO, the default), always, or never. The user's choice is never reset by the date. */
public enum class FestiveMode { AUTO, ALWAYS, OFF }

/** Inclusive date window; [start] after [end] means it spans New Year (1 Dec → 14 Jan). */
public data class FestiveWindow(
    val start: MonthDay,
    val end: MonthDay,
) {
    public operator fun contains(date: LocalDate): Boolean {
        val day = MonthDay.from(date)
        return if (start <= end) day >= start && day <= end else day >= start || day <= end
    }
}

/** Which holidays the AUTO season follows. */
public enum class FestiveSeasonProfile(
    public val window: FestiveWindow,
) {
    /** CIS and Orthodox countries: New Year first, through Old New Year (14 Jan). */
    CIS(FestiveWindow(MonthDay.of(12, 1), MonthDay.of(1, 14))),

    /** Everyone else: through Epiphany (6 Jan). */
    WORLD(FestiveWindow(MonthDay.of(12, 1), MonthDay.of(1, 6))),

    /** Just the run-up to Christmas. */
    CHRISTMAS(FestiveWindow(MonthDay.of(12, 1), MonthDay.of(12, 26))),
}

public object FestiveSeason {
    private val CIS_COUNTRIES = setOf("RU", "KZ", "BY", "UZ", "KG", "TJ", "TM", "AM", "AZ", "MD", "GE", "RS")
    private val CIS_LANGUAGES = setOf("ru", "kk", "be", "uz", "ky", "tg")

    public fun isActive(
        mode: FestiveMode,
        profile: FestiveSeasonProfile,
        date: LocalDate,
    ): Boolean =
        when (mode) {
            FestiveMode.ALWAYS -> true
            FestiveMode.OFF -> false
            FestiveMode.AUTO -> date in profile.window
        }

    /** Days left until 1 January, only in December (the countdown under the library title). */
    public fun daysToNewYear(date: LocalDate): Long? =
        if (date.monthValue == 12) ChronoUnit.DAYS.between(date, LocalDate.of(date.year + 1, 1, 1)) else null

    /**
     * Season for AUTO from the first known country (SIM, then network, then locale); with no country at all the
     * locale language decides. No permission is needed for any of these.
     */
    public fun detectProfile(
        simCountry: String?,
        networkCountry: String?,
        localeCountry: String?,
        localeLanguage: String?,
    ): FestiveSeasonProfile {
        val country = listOf(simCountry, networkCountry, localeCountry).firstOrNull { !it.isNullOrBlank() }?.uppercase()
        return when {
            country != null -> if (country in CIS_COUNTRIES) FestiveSeasonProfile.CIS else FestiveSeasonProfile.WORLD
            localeLanguage?.lowercase() in CIS_LANGUAGES -> FestiveSeasonProfile.CIS
            else -> FestiveSeasonProfile.WORLD
        }
    }

    /** Stored mode string ("" = never chosen) → mode; unknown values fall back to AUTO. */
    public fun parseMode(raw: String): FestiveMode = FestiveMode.entries.firstOrNull { it.name == raw } ?: FestiveMode.AUTO

    /** Stored season string → explicit profile, or null for "detect automatically". */
    public fun parseProfile(raw: String): FestiveSeasonProfile? = FestiveSeasonProfile.entries.firstOrNull { it.name == raw }
}
