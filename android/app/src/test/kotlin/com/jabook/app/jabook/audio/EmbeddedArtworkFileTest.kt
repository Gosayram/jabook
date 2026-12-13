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

package com.jabook.app.jabook.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddedArtworkFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `the same artwork is stored once however often it is written`() {
        val dir = tmp.newFolder()
        val bytes = ByteArray(2048) { it.toByte() }

        val first = writeEmbeddedArtwork(dir, bytes)
        val second = writeEmbeddedArtwork(dir, bytes)

        assertThat(second).isEqualTo(first)
        assertThat(dir.listFiles()!!.toList()).containsExactly(first)
        assertThat(first.readBytes()).isEqualTo(bytes)
    }

    @Test
    fun `different artwork gets a different file`() {
        val dir = tmp.newFolder()

        val a = writeEmbeddedArtwork(dir, ByteArray(2048) { 1 })
        val b = writeEmbeddedArtwork(dir, ByteArray(2048) { 2 })

        assertThat(a).isNotEqualTo(b)
    }

    @Test
    fun `legacy cleanup deletes only random-named copies`() {
        val dir = tmp.newFolder()
        val legacy = dir.resolve("embedded_artwork_3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9b.jpg").apply { writeText("x") }
        val current = writeEmbeddedArtwork(dir, ByteArray(2048) { 3 })
        val unrelated = dir.resolve("image_cache.bin").apply { writeText("y") }

        assertThat(deleteLegacyArtworkCopies(dir)).isEqualTo(1)

        assertThat(legacy.exists()).isFalse()
        assertThat(current.exists()).isTrue()
        assertThat(unrelated.exists()).isTrue()
    }
}
