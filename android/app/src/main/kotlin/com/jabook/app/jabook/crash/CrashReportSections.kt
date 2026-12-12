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
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Looper
import android.os.SystemClock
import java.util.Locale

/**
 * Extra sections of the local crash report: memory (the key to OOMs), process state, threads and
 * the breadcrumb trail. Each section is built on its own so one failing (the heap may be nearly
 * empty after an OutOfMemoryError) never costs the rest of the report.
 */
internal object CrashReportSections {
    private const val MAX_THREADS = 40
    private const val MAIN_STACK_FRAMES = 25

    fun appendAll(
        out: StringBuilder,
        context: Context,
        crashedThread: Thread,
    ) {
        section(out, "Memory") { memory(context) }
        section(out, "Process") { process(context) }
        section(out, "Threads") { threads(crashedThread) }
        section(out, "Events (oldest first)") { CrashBreadcrumbs.snapshot().ifEmpty { listOf("(none)") } }
        section(out, "Network (oldest first)") { CrashBreadcrumbs.networkSnapshot().ifEmpty { listOf("(none)") } }
    }

    internal fun section(
        out: StringBuilder,
        title: String,
        lines: () -> List<String>,
    ) {
        val body =
            try {
                lines()
            } catch (t: Throwable) {
                // Includes OutOfMemoryError: diagnostics must degrade, never replace the crash.
                listOf("(unavailable: ${t.javaClass.simpleName})")
            }
        out.appendLine()
        out.appendLine("$title:")
        body.forEach { out.append("  ").appendLine(it) }
    }

    /** The key facts of [memory] and [process] as short custom keys for Crashlytics (64-key budget: keep it small). */
    fun firebaseKeys(context: Context): Map<String, String> {
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val uptimeSec = (SystemClock.elapsedRealtime() - CrashBreadcrumbs.processStartElapsedMs) / 1000
        return linkedMapOf(
            "mem_heap_used_mb" to (used / MB).toString(),
            "mem_heap_max_mb" to (runtime.maxMemory() / MB).toString(),
            "mem_heap_used_pct" to percent(used, runtime.maxMemory()),
            "mem_native_mb" to (Debug.getNativeHeapAllocatedSize() / MB).toString(),
            "mem_device_avail_mb" to (info.availMem / MB).toString(),
            "mem_device_low" to info.lowMemory.toString(),
            "mem_trim_level" to (CrashBreadcrumbs.lastTrimMemoryLevel?.toString() ?: "none"),
            "proc_uptime_s" to uptimeSec.toString(),
            "proc_foreground" to (CrashBreadcrumbs.startedActivities > 0).toString(),
            "proc_screen" to (CrashBreadcrumbs.currentScreen?.substringAfterLast('.') ?: "unknown"),
        )
    }

    private const val MB = 1024L * 1024L

    internal fun memory(context: Context): List<String> {
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        return listOf(
            "Java heap: used ${mb(used)} of max ${mb(runtime.maxMemory())} (${percent(used, runtime.maxMemory())}), " +
                "committed ${mb(runtime.totalMemory())}",
            "Native heap: allocated ${mb(Debug.getNativeHeapAllocatedSize())}",
            "Heap class: ${am.memoryClass} MB (large ${am.largeMemoryClass} MB), low-RAM device=${am.isLowRamDevice}",
            "Device RAM: available ${mb(info.availMem)} of ${mb(info.totalMem)}, low=${info.lowMemory}, " +
                "threshold ${mb(info.threshold)}",
            "Last onTrimMemory level: ${CrashBreadcrumbs.lastTrimMemoryLevel ?: "none"}",
            "Free storage (app files): ${mb(context.filesDir.usableSpace)}",
        )
    }

    internal fun process(context: Context): List<String> {
        val uptimeSec = (SystemClock.elapsedRealtime() - CrashBreadcrumbs.processStartElapsedMs) / 1000
        return listOf(
            "Uptime: ${uptimeSec / 60} min ${uptimeSec % 60} s",
            "Foreground: ${CrashBreadcrumbs.startedActivities > 0} (started activities ${CrashBreadcrumbs.startedActivities})",
            "Screen: ${CrashBreadcrumbs.currentScreen ?: "unknown"}",
            "ABI: ${Build.SUPPORTED_ABIS.joinToString()}",
            "Locale: ${Locale.getDefault().toLanguageTag()}",
            "Package: ${context.packageName}",
        )
    }

    internal fun threads(crashedThread: Thread): List<String> {
        val all = Thread.getAllStackTraces()
        val lines = mutableListOf("Live threads: ${all.size}")
        lines += groupThreads(all.keys).take(MAX_THREADS)
        val main = Looper.getMainLooper().thread
        if (crashedThread != main) {
            // A background crash often pairs with a stuck main thread; its stack shows where.
            lines += "Main thread stack:"
            all[main]?.take(MAIN_STACK_FRAMES)?.forEach { lines += "  at $it" }
        }
        return lines
    }

    /** "DefaultDispatcher-worker ×14 (TIMED_WAITING 10, WAITING 4)": pools grouped, largest first. */
    internal fun groupThreads(threads: Collection<Thread>): List<String> =
        threads
            .groupBy { it.name.replace(THREAD_SUFFIX, "").ifEmpty { it.name } }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Thread>>> { it.value.size }.thenBy { it.key })
            .map { (name, group) ->
                val states =
                    group
                        .groupingBy { it.state }
                        .eachCount()
                        .entries
                        .sortedByDescending { it.value }
                val count = if (group.size > 1) " ×${group.size}" else ""
                "$name$count (${states.joinToString { "${it.key} ${it.value}" }})"
            }

    private val THREAD_SUFFIX = Regex("[-#\\s]*\\d+$")

    private fun mb(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))

    private fun percent(
        part: Long,
        whole: Long,
    ): String = if (whole > 0) "${part * 100 / whole}%" else "?"
}
