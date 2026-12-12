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
import android.os.Looper
import com.jabook.app.jabook.BuildConfig
import java.io.File
import java.time.Instant

/** Thrown into Crashlytics as a non-fatal carrying the stuck main thread's stack. */
public class MainThreadStallException(
    message: String,
) : RuntimeException(message)

/**
 * A main-thread stall the watchdog caught (the app recovered, so no system ANR follows): a local report of its
 * own with memory, process, threads and the event trail, plus a Crashlytics non-fatal with the main stack.
 */
public class MainThreadStallReporter(
    private val context: Context,
) {
    public fun onStall(blockedMs: Long) {
        val main = Looper.getMainLooper().thread
        val stack = main.stackTrace
        runCatching {
            val report =
                StringBuilder().apply {
                    appendLine("=== JaBook Main-Thread Stall Report ===")
                    appendLine("Time: ${Instant.now()}")
                    appendLine("Build: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) flavor=${BuildConfig.FLAVOR}")
                    appendLine("Blocked: at least $blockedMs ms")
                    appendLine()
                    appendLine("Main thread stack:")
                    stack.forEach { appendLine("\tat $it") }
                    CrashReportSections.appendAll(this, context, main)
                }
            File(context.filesDir, STALL_REPORT_FILE).writeText(report.toString())
        }
        CrashDiagnostics.attachContext(CrashReportSections.firebaseKeys(context))
        CrashDiagnostics.reportNonFatal(
            "main_thread_stall",
            MainThreadStallException("Main thread blocked >= ${blockedMs}ms").apply { stackTrace = stack },
        )
    }

    public companion object {
        public const val STALL_REPORT_FILE: String = "last_stall_report.txt"
    }
}
