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

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ResponseSizeCapInterceptorTest {
    /** A client whose "server" is a terminal interceptor answering [size] bytes, with or without Content-Length. */
    private fun clientAnswering(
        size: Long,
        declareLength: Boolean,
    ): OkHttpClient {
        val server =
            Interceptor { chain ->
                val body = Buffer().write(ByteArray(size.toInt()))
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.asResponseBody(null, if (declareLength) size else -1))
                    .build()
            }
        return OkHttpClient
            .Builder()
            .addInterceptor(ResponseSizeCapInterceptor)
            .addInterceptor(server)
            .build()
    }

    private fun get(client: OkHttpClient): ByteArray =
        client
            .newCall(Request.Builder().url("https://example.invalid/").build())
            .execute()
            .use { it.body.bytes() }

    @Test
    fun `a body under the cap passes through unchanged`() {
        assertEquals(1024, get(clientAnswering(1024, declareLength = false)).size)
    }

    @Test
    fun `a body past the cap fails while reading even without Content-Length`() {
        val client = clientAnswering(ResponseSizeCapInterceptor.MAX_BODY_BYTES + 1, declareLength = false)
        assertThrows(IOException::class.java) { get(client) }
    }

    @Test
    fun `a declared oversized body fails before reading`() {
        val client = clientAnswering(ResponseSizeCapInterceptor.MAX_BODY_BYTES + 1, declareLength = true)
        assertThrows(IOException::class.java) { get(client) }
    }
}
