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
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.IOException

/**
 * Caps every response body at [MAX_BODY_BYTES] of DECOMPRESSED data, failing the read with an IOException past it.
 *
 * Retrofit buffers a `Response<ResponseBody>` in full before the app sees it (no `@Streaming`), so the parser's own
 * cap ran only after a huge or compression-bomb body was already in memory. This sits outside BrotliInterceptor
 * (added first) so it counts the bytes Retrofit actually buffers.
 */
public object ResponseSizeCapInterceptor : Interceptor {
    // Above the parser's 8 MB HTML cap: .torrent files from dl.php go through the same client.
    internal const val MAX_BODY_BYTES: Long = 16L * 1024 * 1024

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.body
        val declared = body.contentLength()
        if (declared > MAX_BODY_BYTES) {
            response.close()
            throw IOException("Response too large: $declared bytes")
        }
        val capped =
            object : ForwardingSource(body.source()) {
                private var total = 0L

                override fun read(
                    sink: Buffer,
                    byteCount: Long,
                ): Long {
                    val read = super.read(sink, byteCount)
                    if (read > 0) {
                        total += read
                        if (total > MAX_BODY_BYTES) throw IOException("Response too large: over $MAX_BODY_BYTES bytes")
                    }
                    return read
                }
            }
        return response
            .newBuilder()
            .body(capped.buffer().asResponseBody(body.contentType(), declared))
            .build()
    }
}
