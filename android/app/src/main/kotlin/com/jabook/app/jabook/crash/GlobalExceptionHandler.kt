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

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import com.jabook.app.jabook.BuildConfig
import com.jabook.app.jabook.util.LogUtils
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * Handles uncaught exceptions by writing crash report to disk.
 *
 * On next app startup, [CrashActivity] is launched if a report exists.
 * This is more reliable than trying to launch UI from a dying process.
 */
public class GlobalExceptionHandler(
    private val application: Application,
    private val defaultHandler: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {
    private val prefs by lazy {
        application.getSharedPreferences("jabook_crash_handler", Context.MODE_PRIVATE)
    }

    public companion object {
        private const val CRASH_LOOP_THRESHOLD_MS: Long = 60_000L
        private const val MAX_CONSECUTIVE_CRASHES: Int = 3
        private const val CRASH_REPORT_FILE = "last_crash_report.txt"
        private const val CRASH_REPORT_MARKER = "has_crash_report"
        private const val CLEAN_SHUTDOWN_KEY = "clean_shutdown"
        private const val SAFE_MODE_KEY = "safe_mode"
        private const val MAX_CAUSE_DEPTH = 10

        @Volatile
        private var lastPlaybackContext: String? = null

        /**
         * Set current playback context for crash reports.
         * Call from AudioPlayerService when book/chapter changes.
         * Thread-safe via volatile.
         */
        @JvmStatic
        public fun setPlaybackContext(context: String?) {
            lastPlaybackContext = context
        }

        /**
         * Check if app is in safe mode (crash-loop detected).
         * When true, audio offload is disabled after a crash loop.
         */
        @JvmStatic
        public fun isSafeMode(context: Context): Boolean =
            context
                .getSharedPreferences("jabook_crash_handler", Context.MODE_PRIVATE)
                .getBoolean(SAFE_MODE_KEY, false)

        /**
         * Mark clean shutdown (call from onStop/onDestroy of main activity).
         */
        @JvmStatic
        public fun markCleanShutdown(context: Context) {
            context
                .getSharedPreferences("jabook_crash_handler", Context.MODE_PRIVATE)
                .edit()
                .putBoolean(CLEAN_SHUTDOWN_KEY, true)
                .apply()
        }

        /**
         * Check if previous session shut down cleanly.
         */
        @JvmStatic
        public fun wasCleanShutdown(context: Context): Boolean =
            context
                .getSharedPreferences("jabook_crash_handler", Context.MODE_PRIVATE)
                .getBoolean(CLEAN_SHUTDOWN_KEY, true) // default true = assume clean if unknown
    }

    override fun uncaughtException(
        thread: Thread,
        throwable: Throwable,
    ) {
        try {
            LogUtils.e("GlobalExceptionHandler", "Uncaught exception", throwable)
            // Memory/process facts and the trails go to Crashlytics too, not only to the local report.
            runCatching { CrashDiagnostics.attachContext(CrashReportSections.firebaseKeys(application)) }
            CrashDiagnostics.reportUncaughtException(
                threadName = thread.name,
                throwable = throwable,
                attributes = mapOf("source" to "global_exception_handler"),
            )

            // Clear clean-shutdown flag — we're crashing.
            // commit(), not apply(): the process dies right after, and apply()'s
            // async flush would be killed with it — losing the crash counter means
            // the safe-mode threshold is never reached (crash loop forever).
            prefs.edit().putBoolean(CLEAN_SHUTDOWN_KEY, false).commit()

            val now = System.currentTimeMillis()
            val lastCrashTime = prefs.getLong("last_crash_time", 0L)
            val crashCount = prefs.getInt("crash_count", 0)

            if (now - lastCrashTime < CRASH_LOOP_THRESHOLD_MS && crashCount >= MAX_CONSECUTIVE_CRASHES) {
                LogUtils.e(
                    "GlobalExceptionHandler",
                    "Crash loop detected ($crashCount crashes in ${CRASH_LOOP_THRESHOLD_MS}ms), entering safe mode",
                )
                // Enter safe mode — app will disable risky subsystems on next start
                prefs
                    .edit()
                    .remove("last_crash_time")
                    .remove("crash_count")
                    .putBoolean(SAFE_MODE_KEY, true)
                    .commit()
                deleteCrashReport()
                defaultHandler?.uncaughtException(thread, throwable) ?: run {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
                return
            }

            val newCount = if (now - lastCrashTime < CRASH_LOOP_THRESHOLD_MS) crashCount + 1 else 1
            prefs
                .edit()
                .putLong("last_crash_time", now)
                .putInt("crash_count", newCount)
                .commit()

            writeCrashReport(thread, throwable)

            defaultHandler?.uncaughtException(thread, throwable) ?: run {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        } catch (e: Exception) {
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrashReport(
        thread: Thread,
        throwable: Throwable,
    ) {
        try {
            val report =
                try {
                    buildCrashReport(thread, throwable)
                } catch (oom: OutOfMemoryError) {
                    // The heap is exhausted (the usual reason we are here): keep the one line that matters.
                    "=== JaBook Crash Report ===\nBuild: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                        "Exception: ${throwable.javaClass.name}: ${throwable.message}\n(full report ran out of memory)\n"
                }
            val file = File(application.filesDir, CRASH_REPORT_FILE)
            file.writeText(report)
            // commit(): process is about to die; apply() would lose the marker
            prefs.edit().putBoolean(CRASH_REPORT_MARKER, true).commit()
        } catch (e: Exception) {
            LogUtils.e("GlobalExceptionHandler", "Failed to write crash report", e)
        }
    }

    private fun deleteCrashReport() {
        try {
            File(application.filesDir, CRASH_REPORT_FILE).delete()
        } catch (_: Exception) {
        }
    }

    private fun buildCrashReport(
        thread: Thread,
        throwable: Throwable,
    ): String =
        buildString {
            appendLine("=== JaBook Crash Report ===")
            appendLine("Time: ${java.time.Instant.now()}")
            appendLine("Thread: ${thread.name}")
            appendLine("Build: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) flavor=${BuildConfig.FLAVOR}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            val playbackCtx = lastPlaybackContext
            if (playbackCtx != null) {
                appendLine("Playback: $playbackCtx")
            }
            appendLine("Exception: ${summarize(throwable)}")
            rootCause(throwable).takeIf { it !== throwable }?.let { appendLine("Root cause: ${summarize(it)}") }
            appendLine()
            appendLine("Stack trace:")
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            appendLine(sw.toString())
            // After the stack trace, so the essentials are written even if a section runs out of memory.
            CrashReportSections.appendAll(this, application, thread)
        }

    private fun summarize(throwable: Throwable): String = "${throwable.javaClass.name}: ${throwable.message?.take(300)}"

    private fun rootCause(throwable: Throwable): Throwable {
        var current = throwable
        repeat(MAX_CAUSE_DEPTH) { current = current.cause ?: return current }
        return current
    }
}
