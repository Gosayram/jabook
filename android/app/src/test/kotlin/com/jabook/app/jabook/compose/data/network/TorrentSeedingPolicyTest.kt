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

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TorrentSeedingPolicyTest {
    @Test
    fun `wifi only is the default and never seeds on mobile data`() {
        assertThat(SeedingMode.fromPreference("")).isEqualTo(SeedingMode.WIFI_ONLY)
        assertThat(SeedingMode.fromPreference("garbage")).isEqualTo(SeedingMode.WIFI_ONLY)
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.WIFI_ONLY, NetworkType.WIFI)).isTrue()
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.WIFI_ONLY, NetworkType.ETHERNET)).isTrue()
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.WIFI_ONLY, NetworkType.CELLULAR)).isFalse()
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.WIFI_ONLY, NetworkType.UNKNOWN)).isFalse()
    }

    @Test
    fun `always seeds on mobile data, off never seeds`() {
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.ALWAYS, NetworkType.CELLULAR)).isTrue()
        assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.ALWAYS, NetworkType.NONE)).isFalse()
        NetworkType.entries.forEach { net ->
            assertThat(TorrentSeedingPolicy.allowsSeeding(SeedingMode.OFF, net)).isFalse()
        }
    }

    @Test
    fun `upload is unlimited only where seeding is allowed, otherwise a trickle`() {
        assertThat(TorrentSeedingPolicy.uploadLimitBytesPerSecond(SeedingMode.WIFI_ONLY, NetworkType.WIFI))
            .isEqualTo(TorrentSeedingPolicy.UNLIMITED)
        assertThat(TorrentSeedingPolicy.uploadLimitBytesPerSecond(SeedingMode.WIFI_ONLY, NetworkType.CELLULAR))
            .isEqualTo(TorrentSeedingPolicy.RECIPROCITY_LIMIT_BYTES_PER_SECOND)
        assertThat(TorrentSeedingPolicy.uploadLimitBytesPerSecond(SeedingMode.OFF, NetworkType.WIFI))
            .isEqualTo(TorrentSeedingPolicy.RECIPROCITY_LIMIT_BYTES_PER_SECOND)
    }
}
