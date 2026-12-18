package com.jabook.app.jabook.compose.feature.search

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchBitrateTest {
    private fun bitrate(title: String) = SearchViewModel.extractBitrate(title)

    @Test
    fun `kbps kbit and kb per s are all read`() {
        assertThat(bitrate("Пелевин - Книга [Чтец, 2024, 320 kbps, MP3]")).isEqualTo(320)
        assertThat(bitrate("Книга [MP3, 96kbit/s]")).isEqualTo(96)
        assertThat(bitrate("Книга [AAC, 64 kb/s]")).isEqualTo(64)
    }

    @Test
    fun `lossless without a number is high quality`() {
        assertThat(bitrate("Книга [FLAC]")).isEqualTo(320)
    }

    @Test
    fun `unknown bitrate falls back to 128`() {
        assertThat(bitrate("Книга [MP3]")).isEqualTo(128)
    }
}
