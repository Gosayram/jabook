package com.jabook.app.jabook.compose.data.torrent

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.URLDecoder

class FallbackTrackersTest {
    private fun trackers(magnet: String): List<String> =
        Regex("[?&]tr=([^&]*)").findAll(magnet).map { URLDecoder.decode(it.groupValues[1], "UTF-8") }.toList()

    @Test
    fun `bare magnet gets every fallback tracker`() {
        val magnet = TorrentSessionManager.withFallbackTrackers("magnet:?xt=urn:btih:ABC")

        assertThat(magnet).startsWith("magnet:?xt=urn:btih:ABC&tr=")
        assertThat(trackers(magnet)).containsExactlyElementsIn(TorrentSessionManager.FALLBACK_TRACKERS).inOrder()
    }

    @Test
    fun `magnet with its own tracker keeps it and gets the rest without duplicates`() {
        val page = "magnet:?xt=urn:btih:ABC&tr=http%3A%2F%2Fbt.t-ru.org%2Fann%3Fmagnet"

        val result = trackers(TorrentSessionManager.withFallbackTrackers(page))

        assertThat(result.first()).isEqualTo("http://bt.t-ru.org/ann?magnet")
        assertThat(result).containsNoDuplicates()
        assertThat(result).containsAtLeastElementsIn(TorrentSessionManager.FALLBACK_TRACKERS)
    }

    @Test
    fun `fallback list has http trackers for networks that filter udp`() {
        assertThat(TorrentSessionManager.FALLBACK_TRACKERS.count { it.startsWith("http") }).isAtLeast(5)
    }
}
