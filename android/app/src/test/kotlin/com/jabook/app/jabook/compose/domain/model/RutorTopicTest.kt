package com.jabook.app.jabook.compose.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RutorTopicTest {
    @Test
    fun `rutor ids are told apart from rutracker ids and link to rutor`() {
        assertThat(RutorTopic.isRutor("r1118842")).isTrue()
        assertThat(RutorTopic.isRutor("6939958")).isFalse()
        assertThat(RutorTopic.pageUrl("r1118842")).isEqualTo("https://rutor.info/torrent/1118842")
    }
}
