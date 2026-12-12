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

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExitReasonReporterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val am = context.getSystemService(ActivityManager::class.java)

    @Before
    @After
    fun reset() {
        CrashBreadcrumbs.clearForTest()
        context
            .getSharedPreferences("jabook_crash_handler", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.filesDir, ExitReasonReporter.ANR_REPORT_FILE).delete()
    }

    private fun addExit(
        reason: Int,
        timestamp: Long,
        trace: String? = null,
    ) {
        shadowOf(am).addApplicationExitInfo(
            ApplicationExitInfoBuilder
                .newBuilder()
                .setProcessName(context.packageName)
                .setReason(reason)
                .setTimestamp(timestamp)
                .setDescription("Input dispatching timed out")
                .apply { if (trace != null) setTraceInputStream(trace.byteInputStream()) }
                .build(),
        )
    }

    @Test
    fun `an ANR exit becomes its own report with the main thread of the system trace`() {
        val trace =
            "\"Signal Catcher\" daemon\n  at x\n\n" +
                "\"main\" prio=5 tid=1 Blocked\n  at com.jabook.Slow.run(Slow.kt:42)\n\n" +
                "\"other\"\n"
        addExit(ApplicationExitInfo.REASON_ANR, timestamp = 1_000L, trace = trace)

        val report = ExitReasonReporter.checkPreviousExit(context)

        assertThat(report).contains("=== JaBook ANR Report ===")
        assertThat(report).contains("com.jabook.Slow.run(Slow.kt:42)")
        assertThat(report).doesNotContain("Signal Catcher")
        assertThat(File(context.filesDir, ExitReasonReporter.ANR_REPORT_FILE).exists()).isTrue()
        // Seen once: the same exit is not reported again on the next start.
        assertThat(ExitReasonReporter.checkPreviousExit(context)).isNull()
    }

    @Test
    fun `a memory kill only lands in the event trail`() {
        addExit(ApplicationExitInfo.REASON_LOW_MEMORY, timestamp = 2_000L)

        assertThat(ExitReasonReporter.checkPreviousExit(context)).isNull()
        assertThat(CrashBreadcrumbs.snapshot().single()).contains("PREVIOUS_EXIT LOW_MEMORY")
    }
}
