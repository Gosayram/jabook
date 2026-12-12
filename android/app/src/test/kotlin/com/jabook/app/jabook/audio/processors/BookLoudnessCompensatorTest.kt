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

package com.jabook.app.jabook.audio.processors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Unit tests for [BookLoudnessCompensator]. */
class BookLoudnessCompensatorTest {
    private lateinit var compensator: BookLoudnessCompensator

    @Before
    fun setUp() {
        compensator = BookLoudnessCompensator()
    }

    // --- computeBookGain ---

    @Test
    fun computeBookGain_nullLufs_returnsNoGain() {
        assertEquals(BookLoudnessCompensator.NO_GAIN, compensator.computeBookGain(null))
    }

    @Test
    fun computeBookGain_nanLufs_returnsNoGain() {
        assertEquals(BookLoudnessCompensator.NO_GAIN, compensator.computeBookGain(Double.NaN))
    }

    @Test
    fun computeBookGain_positiveLufs_returnsNoGain() {
        assertEquals(BookLoudnessCompensator.NO_GAIN, compensator.computeBookGain(5.0))
    }

    @Test
    fun computeBookGain_zeroLufs_returnsNoGain() {
        assertEquals(BookLoudnessCompensator.NO_GAIN, compensator.computeBookGain(0.0))
    }

    @Test
    fun computeBookGain_quietBook_getsBoost() {
        val gain = compensator.computeBookGain(-20.0)
        assertTrue("Quiet book should get gain boost, got $gain", gain > 1.0f)
    }

    @Test
    fun computeBookGain_loudBook_getsAttenuation() {
        val gain = compensator.computeBookGain(-12.0)
        assertTrue("Loud book should get attenuation, got $gain", gain < 1.0f)
    }

    @Test
    fun computeBookGain_bookAtTarget_returnsNoGain() {
        // Playback target is -18 LUFS
        val gain = compensator.computeBookGain(BookLoudnessCompensator.PLAYBACK_TARGET_LUFS)
        assertEquals(1.0f, gain, 0.01f)
    }

    @Test
    fun computeBookGain_extremeValues_withinGainRange() {
        val extremeQuiet = compensator.computeBookGain(-40.0)
        val extremeLoud = compensator.computeBookGain(-5.0)
        assertTrue(extremeQuiet in BookLoudnessCompensator.GAIN_RANGE)
        assertTrue(extremeLoud in BookLoudnessCompensator.GAIN_RANGE)
    }

    @Test
    fun computeBookGain_validNegative_matchesPolicyCompensationGain() {
        val policy = LufsLoudnessCompensationPolicy(BookLoudnessCompensator.PLAYBACK_TARGET_LUFS)
        val lufs = -19.0

        val expected = policy.compensationGain(lufs)
        val actual = compensator.computeBookGain(lufs)

        assertEquals(expected, actual, 0.0001f)
    }
}
