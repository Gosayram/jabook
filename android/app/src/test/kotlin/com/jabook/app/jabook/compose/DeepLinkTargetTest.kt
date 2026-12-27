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
import android.os.Bundle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeepLinkTargetTest {
    @Test
    fun `only the same book or topic keeps the open screen`() {
        val book = Bundle().apply { putString("bookId", "a") }
        val topic = Bundle().apply { putString("topicId", "1") }

        assertTrue(showsDeepLinkTarget(Uri.parse("jabook://player/a"), book))
        assertFalse(showsDeepLinkTarget(Uri.parse("jabook://player/b"), book))
        assertTrue(showsDeepLinkTarget(Uri.parse("jabook://topic/1"), topic))
        assertFalse(showsDeepLinkTarget(Uri.parse("jabook://topic/2"), topic))
        assertTrue(showsDeepLinkTarget(Uri.parse("jabook://library"), null))
        assertFalse(showsDeepLinkTarget(Uri.parse("jabook://downloads?magnetLink=magnet%3A"), null))
    }
}
