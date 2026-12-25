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

import kotlin.math.pow

/**
 * Gain of a compressor for a given envelope level: 1 below the threshold, `(threshold / level)^slope` above it,
 * where slope is `1 - 1 / ratio`. A table with interpolation, so the audio thread does no pow per sample.
 */
internal class CompressorCurve(
    thresholdDb: Float,
    slope: Float,
) {
    private val threshold = 10f.pow(thresholdDb / 20f)
    private val table = FloatArray(SIZE) { (threshold / (threshold + it * (1f - threshold) / (SIZE - 1))).pow(slope) }
    private val stepsPerUnit = (SIZE - 1) / (1f - threshold)

    fun gain(level: Float): Float {
        if (level <= threshold) return 1f
        val position = (level - threshold) * stepsPerUnit
        val index = position.toInt()
        if (index >= SIZE - 1) return table[SIZE - 1]
        return table[index] + (table[index + 1] - table[index]) * (position - index)
    }

    private companion object {
        const val SIZE = 512
    }
}
