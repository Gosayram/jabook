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

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class FestiveSeasonTest {
    private fun auto(
        profile: FestiveSeasonProfile,
        y: Int,
        m: Int,
        d: Int,
    ) = FestiveSeason.isActive(FestiveMode.AUTO, profile, LocalDate.of(y, m, d))

    @Test
    fun `cis season runs from 1 December through Old New Year across the year boundary`() {
        val cis = FestiveSeasonProfile.CIS
        assertThat(auto(cis, 2026, 11, 30)).isFalse()
        assertThat(auto(cis, 2026, 12, 1)).isTrue()
        assertThat(auto(cis, 2026, 12, 31)).isTrue()
        assertThat(auto(cis, 2027, 1, 1)).isTrue()
        assertThat(auto(cis, 2027, 1, 14)).isTrue()
        assertThat(auto(cis, 2027, 1, 15)).isFalse()
        assertThat(auto(cis, 2027, 7, 1)).isFalse()
    }

    @Test
    fun `world season ends after Epiphany and the christmas one after Boxing Day`() {
        assertThat(auto(FestiveSeasonProfile.WORLD, 2027, 1, 6)).isTrue()
        assertThat(auto(FestiveSeasonProfile.WORLD, 2027, 1, 7)).isFalse()
        assertThat(auto(FestiveSeasonProfile.CHRISTMAS, 2026, 12, 26)).isTrue()
        assertThat(auto(FestiveSeasonProfile.CHRISTMAS, 2026, 12, 27)).isFalse()
        assertThat(auto(FestiveSeasonProfile.CHRISTMAS, 2027, 1, 2)).isFalse()
    }

    @Test
    fun `always and off ignore the date`() {
        val july = LocalDate.of(2027, 7, 1)
        val december = LocalDate.of(2026, 12, 12)
        assertThat(FestiveSeason.isActive(FestiveMode.ALWAYS, FestiveSeasonProfile.CIS, july)).isTrue()
        assertThat(FestiveSeason.isActive(FestiveMode.OFF, FestiveSeasonProfile.CIS, december)).isFalse()
    }

    @Test
    fun `new year countdown only in December`() {
        assertThat(FestiveSeason.daysToNewYear(LocalDate.of(2026, 12, 12))).isEqualTo(20)
        assertThat(FestiveSeason.daysToNewYear(LocalDate.of(2026, 12, 31))).isEqualTo(1)
        assertThat(FestiveSeason.daysToNewYear(LocalDate.of(2027, 1, 3))).isNull()
    }

    @Test
    fun `region comes from sim, then network, then locale, then language`() {
        assertThat(FestiveSeason.detectProfile("kz", "de", "US", "en")).isEqualTo(FestiveSeasonProfile.CIS)
        assertThat(FestiveSeason.detectProfile("", "de", "RU", "ru")).isEqualTo(FestiveSeasonProfile.WORLD)
        assertThat(FestiveSeason.detectProfile(null, null, "", "ru")).isEqualTo(FestiveSeasonProfile.CIS)
        assertThat(FestiveSeason.detectProfile(null, null, null, "en")).isEqualTo(FestiveSeasonProfile.WORLD)
    }

    @Test
    fun `stored values parse with safe defaults`() {
        assertThat(FestiveSeason.parseMode("")).isEqualTo(FestiveMode.AUTO)
        assertThat(FestiveSeason.parseMode("OFF")).isEqualTo(FestiveMode.OFF)
        assertThat(FestiveSeason.parseMode("garbage")).isEqualTo(FestiveMode.AUTO)
        assertThat(FestiveSeason.parseProfile("AUTO")).isNull()
        assertThat(FestiveSeason.parseProfile("WORLD")).isEqualTo(FestiveSeasonProfile.WORLD)
    }
}
