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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.junit.experimental.categories.Category(com.jabook.app.jabook.test.SlowTest::class)
class SleepTimerResumeHintPersistenceTest {
    private val prefs =
        ApplicationProvider
            .getApplicationContext<Context>()
            .getSharedPreferences("resume_hint_test", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() }

    @Test
    fun `hint is pending once per sleep timer stop`() {
        assertThat(SleepTimerPersistence.isResumeHintPending(prefs)).isFalse()

        SleepTimerPersistence.markStoppedBySleepTimer(prefs)
        assertThat(SleepTimerPersistence.isResumeHintPending(prefs)).isTrue()

        // Shown on the first return: later openings stay quiet although playback has not resumed yet.
        SleepTimerPersistence.markResumeHintShown(prefs)
        assertThat(SleepTimerPersistence.isResumeHintPending(prefs)).isFalse()

        // The next stop by the timer brings it back.
        SleepTimerPersistence.markStoppedBySleepTimer(prefs)
        assertThat(SleepTimerPersistence.isResumeHintPending(prefs)).isTrue()
    }
}
