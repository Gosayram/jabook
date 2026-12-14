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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.jabook.app.jabook.compose.core.di.ProductionDispatchers
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl
import com.jabook.app.jabook.compose.data.local.dao.OfflineSearchDao
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicDetails
import com.jabook.app.jabook.compose.data.local.dao.RemoteTopicMeta
import com.jabook.app.jabook.compose.data.local.entity.CachedTopicEntity
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** End-to-end sync over a fake host: shards are verified on disk, streamed into the DAO and cleaned up. */
@RunWith(RobolectricTestRunner::class)
class RemoteIndexSyncStreamingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dao: OfflineSearchDao = mock()
    private val hash = "A".repeat(40)
    private val files =
        mapOf(
            "s/1.tsv.gz" to gz("101\t1\t5\t1\t1700000000\t1024\t$hash\tАвтор - Книга\n"),
            "m/1.tsv.gz" to gz("101\tАвтор - Книга\t\tОписание книги\n"),
            "c/1.tsv.gz" to gz("101\thttps://img.example/c.jpg\trutracker\t1\n"),
            "d/1.tsv.gz" to gz("101\t\tЧтец\t10:00:00\t2020\tФантастика\t\t\t1\n"),
        )

    @Before
    fun resetSyncState() {
        context
            .getSharedPreferences("remote_index_sync", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        dao.stub { onBlocking { getTopicIdsInCategories(any()) } doReturn emptyList() }
    }

    @Test
    fun `shards are applied topic by topic and temp files are removed`() =
        runTest {
            val changed = sync(manifest(sha = { sha256(files.getValue(it)) }))

            assertThat(changed).isEqualTo(1)
            val topics = argumentCaptor<List<CachedTopicEntity>>()
            verify(dao).upsertTopics(topics.capture())
            assertThat(topics.firstValue.single().topicId).isEqualTo("101")
            val meta = argumentCaptor<List<RemoteTopicMeta>>()
            verify(dao, times(2)).updateTopicMeta(meta.capture())
            assertThat(meta.allValues.flatten().mapNotNull { it.description }).containsExactly("Описание книги")
            assertThat(meta.allValues.flatten().mapNotNull { it.coverUrl }).containsExactly("https://img.example/c.jpg")
            val details = argumentCaptor<List<RemoteTopicDetails>>()
            verify(dao).updateTopicDetails(details.capture())
            assertThat(details.firstValue.single().narrator).isEqualTo("Чтец")
            assertThat(tempShards()).isEmpty()
        }

    @Test
    fun `a corrupt shard rejects its whole kind and still cleans up`() =
        runTest {
            val changed = sync(manifest(sha = { if (it.startsWith("m/")) "0".repeat(64) else sha256(files.getValue(it)) }))

            assertThat(changed).isNull()
            verify(dao, never()).updateTopicMeta(any<List<RemoteTopicMeta>>())
            assertThat(tempShards()).isEmpty()
        }

    private suspend fun sync(manifest: String): Int? {
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val path = request.url.encodedPath.substringAfter("/quiet-moss-ledger/")
                    val body =
                        when (path) {
                            "manifest2.json" -> manifest.toByteArray().toResponseBody("application/json".toMediaType())
                            else -> files[path]?.toResponseBody("application/gzip".toMediaType())
                        }
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(if (body == null) 404 else 200)
                        .message("")
                        .body(body ?: ByteArray(0).toResponseBody())
                        .build()
                }.build()
        return RemoteIndexSync(client, dao, context, ProductionDispatchers(), LoggerFactoryImpl()).sync()?.changed
    }

    private fun manifest(sha: (String) -> String): String {
        fun file(name: String) = """{"file":"$name","sha256":"${sha(name)}","count":1}"""
        return """{"v":2,"generated":1,"forums":{"1":"Аудиокниги"},"shards":[{"forum":"1",""" +
            """"stats":${file("s/1.tsv.gz")},"meta":${file("m/1.tsv.gz")},""" +
            """"covers":${file("c/1.tsv.gz")},"details":${file("d/1.tsv.gz")}}]}"""
    }

    private fun tempShards() =
        context.cacheDir
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith("index-shard") }

    private fun gz(text: String): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
