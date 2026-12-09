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

package com.jabook.app.jabook.compose.data.torrent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.compose.core.logger.NoOpLoggerFactory
import com.jabook.app.jabook.compose.data.network.NetworkMonitor
import com.jabook.app.jabook.compose.data.network.NetworkType
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.preferences.UserPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TorrentManagerNetworkConstraintTest {
    private val downloads = MutableStateFlow<Map<String, TorrentDownload>>(emptyMap())
    private val network = MutableStateFlow(NetworkType.CELLULAR)
    private val session = mock<TorrentSession>().also { whenever(it.downloadsFlow).thenReturn(downloads) }

    @Test
    fun `torrent added while on cellular with wifi-only is paused`() {
        val manager = newManager()
        manager.initialize()

        // The network flow already emitted (cellular) before this torrent existed.
        downloads.value = mapOf(HASH to TorrentDownload(hash = HASH, name = "Book", state = TorrentState.DOWNLOADING))

        verify(session, timeout(5_000)).pauseTorrent(HASH)
        assertTrue(manager.isWaitingForNetwork(downloads.value))
    }

    @Test
    fun `network-paused torrent resumes when wifi returns`() {
        val manager = newManager()
        manager.initialize()
        downloads.value = mapOf(HASH to TorrentDownload(hash = HASH, name = "Book", state = TorrentState.DOWNLOADING))
        verify(session, timeout(5_000)).pauseTorrent(HASH)
        downloads.value = mapOf(HASH to TorrentDownload(hash = HASH, name = "Book", state = TorrentState.PAUSED))

        network.value = NetworkType.WIFI

        verify(session, timeout(5_000)).resumeTorrent(HASH)
        assertFalse(manager.isWaitingForNetwork(downloads.value))
    }

    private fun newManager(): TorrentManager {
        val settings = mock<SettingsRepository>()
        whenever(settings.userPreferences).thenReturn(
            MutableStateFlow(UserPreferences.newBuilder().setWifiOnlyDownload(true).build()),
        )
        val networkMonitor = mock<NetworkMonitor>()
        whenever(networkMonitor.networkType).thenReturn(network)
        return TorrentManager(
            context = ApplicationProvider.getApplicationContext<Context>(),
            session = session,
            repository = mock(),
            settingsRepository = settings,
            networkMonitor = networkMonitor,
            loggerFactory = NoOpLoggerFactory,
        )
    }

    private companion object {
        val HASH = "a".repeat(40)
    }
}
