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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TorrentManagerNetworkConstraintTest {
    private val downloads = MutableStateFlow<Map<String, TorrentDownload>>(emptyMap())
    private val network = MutableStateFlow(NetworkType.CELLULAR)
    private val session = mock<TorrentSession>().also { whenever(it.downloadsFlow).thenReturn(downloads) }
    private val repository = mock<TorrentDownloadRepository>()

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
        // The mark is dropped right after the resume, on the manager's own thread.
        runBlocking { withTimeout(5_000) { while (manager.isWaitingForNetwork(downloads.value)) delay(10) } }
        // A network pause is not a user pause: nothing must keep it paused after a restart.
        verifyBlocking(repository, never()) { setPauseReason(HASH, PauseReason.USER_PAUSED) }
    }

    @Test
    fun `seed paused on cellular keeps the host waiting for wifi`() {
        // Downloads allowed on any network: only the seeding rule (Wi-Fi only by default) pauses this seed.
        val manager = newManager(wifiOnlyDownload = false)
        manager.initialize()

        downloads.value = mapOf(HASH to TorrentDownload(hash = HASH, name = "Book", state = TorrentState.SEEDING))
        verify(session, timeout(5_000)).pauseTorrent(HASH)
        downloads.value = mapOf(HASH to TorrentDownload(hash = HASH, name = "Book", state = TorrentState.PAUSED))

        // Otherwise the host stops with its network observer and seeding never resumes on Wi-Fi.
        assertTrue(manager.isWaitingForNetwork(downloads.value))
    }

    @Test
    fun `user pause is persisted so a restart keeps the torrent paused`() {
        val manager = newManager()

        manager.pauseTorrent(HASH)

        verify(session).pauseTorrent(HASH)
        verifyBlocking(repository, timeout(5_000)) { setPauseReason(HASH, PauseReason.USER_PAUSED) }
    }

    private fun newManager(wifiOnlyDownload: Boolean = true): TorrentManager {
        val settings = mock<SettingsRepository>()
        whenever(settings.userPreferences).thenReturn(
            MutableStateFlow(UserPreferences.newBuilder().setWifiOnlyDownload(wifiOnlyDownload).build()),
        )
        val networkMonitor = mock<NetworkMonitor>()
        whenever(networkMonitor.networkType).thenReturn(network)
        return TorrentManager(
            context = ApplicationProvider.getApplicationContext<Context>(),
            session = session,
            repository = repository,
            settingsRepository = settings,
            networkMonitor = networkMonitor,
            loggerFactory = NoOpLoggerFactory,
        )
    }

    private companion object {
        val HASH = "a".repeat(40)
    }
}
