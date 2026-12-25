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

import com.google.common.truth.Truth.assertThat
import okhttp3.Headers.Companion.headersOf
import org.junit.Test

class SiteCheckTest {
    private val check = SiteCheck()

    @Test
    fun `opens by itself once, then only for the user, until the site answers`() {
        check.ask("a")
        assertThat(check.dialogUrl.value).isEqualTo("a")
        check.close(isPassed = false)

        check.ask("b")
        assertThat(check.dialogUrl.value).isNull()
        check.ask("b", byUser = true)
        assertThat(check.dialogUrl.value).isEqualTo("b")
        check.close(isPassed = true)

        check.onAnswer(blocked = true)
        check.ask("c")
        assertThat(check.dialogUrl.value).isNull()

        check.onAnswer(blocked = false)
        check.ask("d")
        assertThat(check.dialogUrl.value).isEqualTo("d")
    }

    @Test
    fun `only the Cloudflare challenge header counts as a check`() {
        assertThat(headersOf("cf-mitigated", "challenge").isSiteCheck()).isTrue()
        assertThat(headersOf("Server", "cloudflare").isSiteCheck()).isFalse()
    }
}
