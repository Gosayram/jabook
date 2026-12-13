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

package com.jabook.app.jabook.compose

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComposeMainActivityDeepLinkPolicyTest {
    @Test
    fun `allows registered Jabook deep links only for jabook scheme`() {
        // "migration" route was removed — no longer allowed.
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://migration")))
        assertTrue(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://rutracker/search")))
        assertTrue(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://debug"), isDebugBuild = true))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://debug"), isDebugBuild = false))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("https://migration")))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://unknown")))
        // Release cards: a numeric topic id only.
        assertTrue(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://topic/244765")))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://topic/1%3Bdrop")))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://topic/")))
        assertFalse(ComposeMainActivity.isAllowedJabookDeepLink(Uri.parse("jabook://topic/12/34")))
    }

    @Test
    fun `magnet confirmation deep link round-trips the full magnet URI`() {
        val magnet = "magnet:?xt=urn:btih:${"a".repeat(40)}&dn=Book%20One&tr=udp://t.example:80"

        val link = ComposeMainActivity.magnetConfirmationDeepLink(magnet)

        assertTrue(ComposeMainActivity.isAllowedJabookDeepLink(link))
        assertEquals("downloads", link.host)
        assertEquals(magnet, link.getQueryParameter("magnetLink"))
    }
}
