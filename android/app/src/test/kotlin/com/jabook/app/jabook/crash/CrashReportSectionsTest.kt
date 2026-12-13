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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrashReportSectionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @After
    fun reset() = CrashBreadcrumbs.clearForTest()

    @Test
    fun `breadcrumbs keep only the newest entries, oldest first`() {
        repeat(CrashBreadcrumbs.CAPACITY + 5) { CrashBreadcrumbs.add("event $it") }

        val trail = CrashBreadcrumbs.snapshot()
        assertThat(trail).hasSize(CrashBreadcrumbs.CAPACITY)
        assertThat(trail.first()).endsWith("event 5")
        assertThat(trail.last()).endsWith("event ${CrashBreadcrumbs.CAPACITY + 4}")
    }

    @Test
    fun `a burst of network calls cannot push screens out of the event trail`() {
        CrashBreadcrumbs.screen("player")
        repeat(100) { CrashBreadcrumbs.network("NET 200 1ms GET h.org/$it") }

        assertThat(CrashBreadcrumbs.snapshot().single()).endsWith("SCREEN player")
        assertThat(CrashBreadcrumbs.networkSnapshot()).hasSize(CrashBreadcrumbs.NETWORK_CAPACITY)
    }

    @Test
    fun `threads are grouped by pool name with their states, largest pool first`() {
        val threads = (1..3).map { Thread("DefaultDispatcher-worker-$it") } + Thread("main")

        val lines = CrashReportSections.groupThreads(threads)

        assertThat(lines.first()).isEqualTo("DefaultDispatcher-worker ×3 (NEW 3)")
        assertThat(lines).contains("main (NEW 1)")
    }

    @Test
    fun `urls lose query and fragment so search terms and tokens never reach a report`() {
        assertThat(CrashBreadcrumbs.redactUrl("https://h.org/forum/tracker.php?nm=secret#x")).isEqualTo("https://h.org/forum/tracker.php")
    }

    @Test
    fun `a section that runs out of memory degrades to one line instead of losing the report`() {
        val out = StringBuilder()

        CrashReportSections.section(out, "Memory") { throw OutOfMemoryError() }
        CrashReportSections.section(out, "Next") { listOf("still here") }

        assertThat(out.toString()).contains("(unavailable: OutOfMemoryError)")
        assertThat(out.toString()).contains("still here")
    }

    @Test
    fun `report sections carry memory, process state, threads and the trail`() {
        CrashBreadcrumbs.screen("library")
        CrashBreadcrumbs.activityStarted("ComposeMainActivity")
        CrashBreadcrumbs.trimMemory(15)
        val out = StringBuilder()

        CrashReportSections.appendAll(out, context, Thread.currentThread())

        val report = out.toString()
        assertThat(report).contains("Java heap: used")
        assertThat(report).contains("Last onTrimMemory level: 15")
        assertThat(report).contains("Foreground: true")
        assertThat(report).contains("Screen: library")
        assertThat(report).contains("Live threads:")
        assertThat(report).contains("SCREEN library")
    }
}
