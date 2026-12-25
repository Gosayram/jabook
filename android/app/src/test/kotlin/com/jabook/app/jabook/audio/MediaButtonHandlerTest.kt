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

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Unit tests for MediaButtonHandler.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@org.junit.experimental.categories.Category(com.jabook.app.jabook.test.SlowTest::class)
class MediaButtonHandlerTest {
    private lateinit var handler: MediaButtonHandler

    @Before
    fun setup() {
        handler = MediaButtonHandler()
    }

    @Test
    fun `onMediaButtonEvent returns true for HEADSETHOOK`() {
        val result =
            handler.onMediaButtonEvent(KeyEvent.KEYCODE_HEADSETHOOK, onSingleClick = {
            }, onDoubleClick = {}, onTripleClick = {}, onLongPress = {})
        assertTrue(result)
    }

    @Test
    fun `onMediaButtonEvent returns true for PLAY_PAUSE`() {
        val result =
            handler.onMediaButtonEvent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, onSingleClick = {
            }, onDoubleClick = {}, onTripleClick = {}, onLongPress = {})
        assertTrue(result)
    }

    @Test
    fun `a click pending when the service is released never fires`() {
        var fired = false
        handler.onMediaButtonEvent(KeyEvent.KEYCODE_HEADSETHOOK, onSingleClick = {
            fired = true
        }, onDoubleClick = {}, onTripleClick = {}, onLongPress = {})
        handler.onMediaButtonEvent(
            KeyEvent.KEYCODE_HEADSETHOOK,
            action = KeyEvent.ACTION_UP,
            onSingleClick = { fired = true },
            onDoubleClick = {},
            onTripleClick = {},
            onLongPress = {},
        )

        handler.release()
        org.robolectric.Shadows
            .shadowOf(android.os.Looper.getMainLooper())
            .idleFor(java.time.Duration.ofSeconds(1))

        assertFalse(fired)
    }

    @Test
    fun `onMediaButtonEvent returns false for VOLUME_UP`() {
        val result =
            handler.onMediaButtonEvent(KeyEvent.KEYCODE_VOLUME_UP, onSingleClick = {
            }, onDoubleClick = {}, onTripleClick = {}, onLongPress = {})
        assertFalse(result)
    }

    @Test
    fun `onMediaButtonEvent ACTION_UP returns true for HEADSETHOOK`() {
        val result =
            handler.onMediaButtonEvent(
                KeyEvent.KEYCODE_HEADSETHOOK,
                action = KeyEvent.ACTION_UP,
                onSingleClick = {},
                onDoubleClick = {},
                onTripleClick = {},
                onLongPress = {},
            )
        assertTrue(result)
    }
}
