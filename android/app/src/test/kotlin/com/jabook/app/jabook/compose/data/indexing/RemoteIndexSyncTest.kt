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

package com.jabook.app.jabook.compose.data.indexing

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RemoteIndexSyncTest {
    private val hash = "F92A88033362D9044A110A087DFCAB74EE612155"

    @Test
    fun `parses a full snapshot line and builds a magnet from the info hash`() {
        val topic = parseSnapshotLine("252384\t2387\t10\t1\t1180132820\t174063741\t${hash.lowercase()}\tАвтор - Книга [Чтец, 2007]")!!

        assertThat(topic.topicId).isEqualTo("252384")
        assertThat(topic.forumId).isEqualTo("2387")
        assertThat(topic.seeders).isEqualTo(10)
        assertThat(topic.sizeBytes).isEqualTo(174063741L)
        assertThat(topic.title).isEqualTo("Автор - Книга [Чтец, 2007]")
        assertThat(topic.magnetUrl).isEqualTo("magnet:?xt=urn:btih:$hash")
    }

    @Test
    fun `rutor rows keep their prefixed ids`() {
        val topic = parseSnapshotLine("r1118842\tr11\t65\t18\t1797120000\t220871884\t$hash\tАвтор - Книга (2026) MP3")!!

        assertThat(topic.topicId).isEqualTo("r1118842")
        assertThat(topic.forumId).isEqualTo("r11")
        assertThat(topic.magnetUrl).isEqualTo("magnet:?xt=urn:btih:$hash")
    }

    @Test
    fun `empty title column means unknown title`() {
        assertThat(parseSnapshotLine("1\t2\t0\t0\t0\t0\t$hash\t")!!.title).isNull()
    }

    @Test
    fun `malformed lines are rejected`() {
        assertThat(parseSnapshotLine("")).isNull()
        assertThat(parseSnapshotLine("x1\t2\t0\t0\t0\t0\t$hash\t")).isNull()
        assertThat(parseSnapshotLine("r\t2\t0\t0\t0\t0\t$hash\t")).isNull()
        assertThat(parseSnapshotLine("r1x\tr11\t0\t0\t0\t0\t$hash\t")).isNull()
        assertThat(parseSnapshotLine("1\t2\t0\t0\t0\t0\tnot-a-hash\t")).isNull()
        assertThat(parseSnapshotLine("1\t2\t0\t0\t0\t0\t$hash")).isNull()
    }

    @Test
    fun `plan deletes vanished topics, refreshes known ones and lists new ones`() {
        val snapshot = listOf("1", "2", "3").associateWith { topic(it) }

        val plan = planRemoteSync(localIds = listOf("2", "3", "9"), snapshot = snapshot)

        assertThat(plan.toDelete).containsExactly("9")
        assertThat(plan.toUpdate.map { it.topicId }).containsExactly("2", "3")
        assertThat(plan.newTopics.map { it.topicId }).containsExactly("1")
    }

    @Test
    fun `a snapshot under half the local index is treated as partial and deletes nothing`() {
        val plan = planRemoteSync(localIds = (1..10).map(Int::toString), snapshot = mapOf("1" to topic("1")))

        assertThat(plan.toDelete).isEmpty()
        assertThat(plan.toUpdate.map { it.topicId }).containsExactly("1")
    }

    @Test
    fun `meta line gives the poster and description`() {
        val meta = parseMetaLine("16095\tМастер и Маргарита\thttps://i.fastpic.org/big/p.jpg\tРоман о дьяволе.")!!

        assertThat(meta.topicId).isEqualTo("16095")
        assertThat(meta.posterUrl).isEqualTo("https://i.fastpic.org/big/p.jpg")
        assertThat(meta.description).isEqualTo("Роман о дьяволе.")
    }

    @Test
    fun `meta line drops a non-http poster but keeps the description`() {
        val meta = parseMetaLine("1\tT\tjavascript:alert(1)\tТекст")!!

        assertThat(meta.posterUrl).isNull()
        assertThat(meta.description).isEqualTo("Текст")
    }

    @Test
    fun `an oversized meta description is dropped so a shard cannot flood the heap`() {
        val long = "x".repeat(2001)

        assertThat(parseMetaLine("1\tT\thttps://h.org/c.jpg\t$long")!!.description).isNull()
        assertThat(parseMetaLine("1\tT\t\t$long")).isNull()
        assertThat(parseMetaLine("1\tT\t\t${"x".repeat(2000)}")!!.description).hasLength(2000)
    }

    @Test
    fun `malformed or empty meta lines are skipped`() {
        assertThat(parseMetaLine("abc\tT\thttps://h.org/c.jpg\tx")).isNull()
        assertThat(parseMetaLine("1\tT\thttps://h.org/c.jpg")).isNull()
        assertThat(parseMetaLine("1\tT\t\t ")).isNull()
    }

    @Test
    fun `details line gives validated fields and drops malformed values`() {
        val details =
            parseDetailsLine(
                "7\tАннотация книги.\tКлюквин Александр\t16:53:32\t2005\tРоман, проза\thttps://c/1\thttps://c/1.jpg\t1",
            )!!

        assertThat(details.description).isEqualTo("Аннотация книги.")
        assertThat(details.narrator).isEqualTo("Клюквин Александр")
        assertThat(details.duration).isEqualTo("16:53:32")
        assertThat(details.year).isEqualTo("2005")
        assertThat(details.genre).isEqualTo("Роман, проза")
        assertThat(parseDetailsLine("7\t\t\t16 часов\t20x5\t\t\t\t0")).isNull()
        assertThat(parseDetailsLine("7\tтекст")).isNull()
    }

    @Test
    fun `cover line gives the verified link, empty or unsafe ones are skipped`() {
        assertThat(parseCoverLine("4351\thttps://fantlab.ru/images/editions/big/14161\tfantlab\t1796995442"))
            .isEqualTo("4351" to "https://fantlab.ru/images/editions/big/14161")
        assertThat(parseCoverLine("4351\t\t\t1796995442")).isNull()
        assertThat(parseCoverLine("4351\tfile:///etc/passwd\tx\t1")).isNull()
        assertThat(parseCoverLine("x\thttps://h.org/c.jpg\tx\t1")).isNull()
    }

    @Test
    fun `gzip lines are read and the whole payload is hashed without closing the stream early`() {
        val payload =
            java.io
                .ByteArrayOutputStream()
                .also { out ->
                    java.util.zip
                        .GZIPOutputStream(out)
                        .use { it.write("1\ta\n2\tb\n".toByteArray()) }
                }.toByteArray()
        val expected =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
        val lines = mutableListOf<String>()

        val sha = readGzipLinesHashed(java.io.ByteArrayInputStream(payload)) { lines += it }

        assertThat(lines).containsExactly("1\ta", "2\tb").inOrder()
        assertThat(sha).isEqualTo(expected)
    }

    private val forums = mapOf("2387" to "Российская фантастика", "574" to "Радиоспектакли", "r11" to "Rutor: аудиокниги")

    @Test
    fun `a forum choice keeps the chosen forums and drops the rest by name`() {
        val choice = forumChoice(forums, setOf("2387", "r11"))

        assertThat(choice.kept).containsExactly("2387", "r11")
        assertThat(choice.droppedNames).containsExactly("Радиоспектакли")
    }

    @Test
    fun `no choice, or one naming no forum of the snapshot, keeps everything and never empties the index`() {
        assertThat(forumChoice(forums, emptySet()).droppedNames).isEmpty()
        // The only chosen subforum was removed from the tracker: keep all rather than delete every topic.
        val stale = forumChoice(forums, setOf("9999"))
        assertThat(stale.kept).containsExactlyElementsIn(forums.keys)
        assertThat(stale.droppedNames).isEmpty()
    }

    private fun topic(id: String) = parseSnapshotLine("$id\t2387\t1\t0\t0\t0\t$hash\t")!!
}
