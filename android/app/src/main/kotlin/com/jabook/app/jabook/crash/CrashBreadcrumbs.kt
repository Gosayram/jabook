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

import android.os.SystemClock
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Last [CAPACITY] app events (screens, player actions, network results, lifecycle, memory pressure),
 * kept in memory for the local crash report so a crash comes with what led up to it.
 * Entries are short and must never contain credentials or personal data; query strings are stripped by callers.
 */
public object CrashBreadcrumbs {
    internal const val CAPACITY: Int = 40
    internal const val NETWORK_CAPACITY: Int = 20
    private const val MAX_ENTRY_LENGTH = 160
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    private val entries = ArrayDeque<String>(CAPACITY)

    // Background cover lookups fire dozens of requests a second; a ring of their own keeps them
    // from pushing screens, player and lifecycle events out of the trail.
    private val network = ArrayDeque<String>(NETWORK_CAPACITY)

    /** Process start in elapsed-realtime millis, for the report's uptime line. */
    public val processStartElapsedMs: Long = SystemClock.elapsedRealtime()

    @Volatile
    public var currentScreen: String? = null
        private set

    @Volatile
    public var startedActivities: Int = 0
        private set

    @Volatile
    public var lastTrimMemoryLevel: Int? = null
        private set

    public fun add(event: String): Unit = push(entries, CAPACITY, event)

    public fun network(event: String): Unit = push(network, NETWORK_CAPACITY, event)

    private fun push(
        ring: ArrayDeque<String>,
        capacity: Int,
        event: String,
    ) {
        val line = "${LocalTime.now().format(TIME)} ${event.replace('\n', ' ').take(MAX_ENTRY_LENGTH)}"
        synchronized(ring) {
            if (ring.size == capacity) ring.removeFirst()
            ring.addLast(line)
        }
    }

    public fun screen(route: String?) {
        currentScreen = route
        add("SCREEN ${route ?: "?"}")
    }

    public fun activityStarted(name: String) {
        startedActivities++
        add("START $name (foreground=${startedActivities > 0})")
    }

    public fun activityStopped(name: String) {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        add("STOP $name (foreground=${startedActivities > 0})")
    }

    public fun trimMemory(level: Int) {
        lastTrimMemoryLevel = level
        add("TRIM_MEMORY level=$level")
    }

    public fun snapshot(): List<String> = synchronized(entries) { entries.toList() }

    public fun networkSnapshot(): List<String> = synchronized(network) { network.toList() }

    internal fun clearForTest() {
        synchronized(entries) { entries.clear() }
        synchronized(network) { network.clear() }
        currentScreen = null
        startedActivities = 0
        lastTrimMemoryLevel = null
    }

    /** Scheme, host and path only: query strings can carry search terms or tokens. */
    public fun redactUrl(url: String): String = url.substringBefore('?').substringBefore('#')
}
