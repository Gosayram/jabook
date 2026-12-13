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
import com.jabook.app.jabook.BuildConfig
import java.io.File
import java.time.Instant

/**
 * Reads why the previous process ended (ApplicationExitInfo, Android 11+ = every supported device). An ANR the
 * system killed us for becomes a report of its own with the system's main-thread trace, shown on the next start;
 * memory kills and native crashes go to the event trail and Crashlytics keys, so the next report shows them.
 */
public object ExitReasonReporter {
    public const val ANR_REPORT_FILE: String = "last_anr_report.txt"
    private const val PREFS = "jabook_crash_handler"
    private const val KEY_LAST_SEEN = "last_exit_info_ts"
    private const val MAX_TRACE_CHARS = 48_000
    private const val MAX_EXITS = 5

    /**
     * Processes exits newer than the last run; returns the ANR report text when the last one was an ANR.
     * Call off the main thread (reads system trace files).
     */
    public fun checkPreviousExit(context: Context): String? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastSeen = prefs.getLong(KEY_LAST_SEEN, 0L)
        val exits =
            runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS) }
                .getOrDefault(emptyList())
                // Only our main process: the :crash process and isolated WebView renderers have their own exits.
                .filter { it.timestamp > lastSeen && it.processName == context.packageName }
        if (exits.isEmpty()) return null
        prefs.edit().putLong(KEY_LAST_SEEN, exits.maxOf { it.timestamp }).apply()

        exits.sortedBy { it.timestamp }.forEach { exit ->
            CrashBreadcrumbs.add("PREVIOUS_EXIT ${reasonName(exit.reason)} at ${Instant.ofEpochMilli(exit.timestamp)}")
        }
        val latest = exits.maxBy { it.timestamp }
        CrashDiagnostics.setCustomKey("prev_exit_reason", reasonName(latest.reason))
        CrashDiagnostics.setCustomKey("prev_exit_pss_mb", latest.pss / 1024)
        // Crashlytics records system ANRs itself (from the same exit info): only the local report is ours to make.
        // The newest ANR among them: a later exit (the user closing the app, an update) must not hide it.
        return exits
            .filter { it.reason == ApplicationExitInfo.REASON_ANR }
            .maxByOrNull { it.timestamp }
            ?.let { buildAnrReport(context, it) }
    }

    private fun buildAnrReport(
        context: Context,
        exit: ApplicationExitInfo,
    ): String =
        buildString {
            appendLine("=== JaBook ANR Report ===")
            appendLine("Time: ${Instant.ofEpochMilli(exit.timestamp)}")
            appendLine("Build: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) flavor=${BuildConfig.FLAVOR}")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}")
            appendLine("Reason: ${exit.description ?: "ANR"}")
            appendLine("Importance at exit: ${exit.importance} (100 = foreground)")
            if (exit.pss > 0) appendLine("Memory at exit: PSS ${exit.pss / 1024} MB, RSS ${exit.rss / 1024} MB")
            appendLine()
            appendLine("Main thread (system trace):")
            appendLine(mainThreadTrace(exit) ?: "(the system kept no trace)")
            // The events of this run carry the earlier exits; the previous run's trail died with its process.
        }.also { report ->
            runCatching { File(context.filesDir, ANR_REPORT_FILE).writeText(report) }
        }

    /** The "main" thread block of the system ANR trace, or the head of the trace when it cannot be found. */
    private fun mainThreadTrace(exit: ApplicationExitInfo): String? {
        val trace =
            runCatching {
                exit.traceInputStream?.bufferedReader()?.use { reader ->
                    val buffer = CharArray(MAX_TRACE_CHARS * 4)
                    val read = reader.read(buffer)
                    if (read > 0) String(buffer, 0, read) else null
                }
            }.getOrNull() ?: return null
        val start = trace.indexOf("\"main\"")
        if (start < 0) return trace.take(MAX_TRACE_CHARS)
        val end = trace.indexOf("\n\n", start).takeIf { it > 0 } ?: trace.length
        return trace.substring(start, end).take(MAX_TRACE_CHARS)
    }

    internal fun reasonName(reason: Int): String =
        when (reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_CRASH -> "CRASH"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
            ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
            ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
            ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
            ApplicationExitInfo.REASON_OTHER -> "OTHER"
            else -> "UNKNOWN($reason)"
        }
}
