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

package com.jabook.app.jabook.compose.data.network

/** When finished books are given back to other peers (seeded). Stored by name in `seeding_mode`. */
public enum class SeedingMode {
    /** Default: seed on Wi-Fi / Ethernet only, never on mobile data. */
    WIFI_ONLY,

    /** Seed on any connection, mobile data included. */
    ALWAYS,

    /** Never seed: a finished book stops sharing at once. */
    OFF,
    ;

    public companion object {
        /** An empty or unknown stored value is the default, Wi-Fi only. */
        public fun fromPreference(value: String?): SeedingMode = entries.firstOrNull { it.name == value } ?: WIFI_ONLY
    }
}

/**
 * Seeding is separate from downloading ([TorrentDownloadNetworkPolicy]): a book downloads on any network unless
 * "Wi-Fi only" downloads is on, while giving it back follows [SeedingMode].
 */
public object TorrentSeedingPolicy {
    /** libtorrent's "no limit". */
    public const val UNLIMITED: Int = 0

    /**
     * Upload cap while seeding is not allowed. Not zero: peers stop sending to a client that never sends back
     * (tit-for-tat), so a download in progress keeps a trickle of upload; finished books are paused instead.
     */
    public const val RECIPROCITY_LIMIT_BYTES_PER_SECOND: Int = 16 * 1024

    public fun allowsSeeding(
        mode: SeedingMode,
        networkType: NetworkType,
    ): Boolean =
        when (mode) {
            SeedingMode.OFF -> false
            SeedingMode.ALWAYS -> networkType != NetworkType.NONE
            SeedingMode.WIFI_ONLY -> networkType == NetworkType.WIFI || networkType == NetworkType.ETHERNET
        }

    public fun uploadLimitBytesPerSecond(
        mode: SeedingMode,
        networkType: NetworkType,
    ): Int = if (allowsSeeding(mode, networkType)) UNLIMITED else RECIPROCITY_LIMIT_BYTES_PER_SECOND
}
