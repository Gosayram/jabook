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

import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

/** Parameters must travel in args: the service reads `args`, not the command's extras. */
@RunWith(RobolectricTestRunner::class)
class MediaControllerExtensionsTest {
    private val controller: MediaController =
        mock {
            whenever(it.sendCustomCommand(any(), any())).thenReturn(Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)))
        }

    @Test
    fun `sleep timer minutes are sent as command args`() {
        MediaControllerExtensions.setSleepTimerMinutes(controller, 15)

        val command = argumentCaptor<SessionCommand>()
        val args = argumentCaptor<Bundle>()
        verify(controller).sendCustomCommand(command.capture(), args.capture())
        assertEquals(AudioPlayerLibrarySessionCallback.CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES, command.firstValue.customAction)
        assertEquals(15, args.firstValue.getInt(AudioPlayerLibrarySessionCallback.ARG_MINUTES))
    }

    @Test
    fun `visualizer flag is sent as command args`() {
        MediaControllerExtensions.setVisualizerEnabled(controller, true)

        val args = argumentCaptor<Bundle>()
        verify(controller).sendCustomCommand(any(), args.capture())
        assertTrue(args.firstValue.getBoolean(AudioPlayerLibrarySessionCallback.ARG_VISUALIZER_ENABLED))
    }
}
