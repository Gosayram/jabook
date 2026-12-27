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

package com.jabook.app.jabook.compose.feature.search.rutracker

import androidx.compose.runtime.Immutable
import com.jabook.app.jabook.compose.domain.model.SearchFilters

/**
 * Filter criteria for RuTracker search.
 *
 * @param minSeeders Minimum number of seeders (null = no filter)
 * @param minSizeMb Minimum file size in MB (null = no filter)
 * @param maxSizeMb Maximum file size in MB (null = no filter)
 */
@Immutable
public data class RutrackerSearchFilters(
    val minSeeders: Int? = null,
    val minSizeMb: Int? = null,
    val maxSizeMb: Int? = null,
) {
    /** Check if any filters are active */
    public fun isActive(): Boolean = minSeeders != null || minSizeMb != null || maxSizeMb != null

    /** Clear all filters */
    public fun clear(): RutrackerSearchFilters = RutrackerSearchFilters()

    /** The same limits in bytes, for reading the offline index. */
    internal fun toIndexFilters(): SearchFilters =
        SearchFilters(
            minSeeders = minSeeders,
            minSize = minSizeMb?.let { it * BYTES_PER_MB },
            maxSize = maxSizeMb?.let { it * BYTES_PER_MB },
        )

    private companion object {
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
