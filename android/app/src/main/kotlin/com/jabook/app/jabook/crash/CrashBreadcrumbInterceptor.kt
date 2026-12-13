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

package com.jabook.app.jabook.crash

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Records each HTTP call (status or failure, duration, host and path — never the query) as a crash breadcrumb. */
public object CrashBreadcrumbInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val target = "${request.method} ${request.url.host}${request.url.encodedPath}"
        val start = System.nanoTime()
        try {
            val response = chain.proceed(request)
            CrashBreadcrumbs.network("NET ${response.code} ${elapsedMs(start)}ms $target")
            return response
        } catch (e: IOException) {
            CrashBreadcrumbs.network("NET FAIL ${e.javaClass.simpleName} ${elapsedMs(start)}ms $target")
            throw e
        }
    }

    private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000
}
