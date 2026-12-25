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
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.jabook.app.jabook.BuildConfig

/**
 * Centralized helpers for runtime crash diagnostics.
 *
 * Includes:
 * - lightweight playback context keys
 * - non-fatal reporting for recoverable failures
 */
public object CrashDiagnostics {
    private const val VALUE_LIMIT = 120
    private const val MAX_EXTRA_ATTRIBUTES = 8

    /**
     * Non-actionable network flap exceptions, dropped from [reportNonFatal] to keep
     * Crashlytics signal high (mirrors AnkiDroid's ThrowableFilterService idea).
     * These already surface via retry-with-backoff telemetry and logcat.
     */
    private val NON_ACTIONABLE_EXCEPTIONS: List<Class<out Throwable>> =
        listOf(
            java.net.SocketTimeoutException::class.java,
            java.net.UnknownHostException::class.java,
            java.net.ConnectException::class.java,
            java.io.InterruptedIOException::class.java,
        )

    internal var sinkFactory: () -> CrashDiagnosticsSink = { FirebaseCrashDiagnosticsSink() }
    internal var isEnabledOverride: Boolean? = null

    /** What the user listens to and where it is stored stays on the device (see res/raw/privacy_policy.md). */
    private val PRIVATE_ATTRIBUTES = setOf("book_id", "book_title", "path")

    /** Firebase keeps this choice itself and applies it on every start. */
    public fun isCollectionEnabled(): Boolean =
        runCatching { FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled }.getOrDefault(false)

    public fun setCollectionEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        safeRun {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.setCrashlyticsCollectionEnabled(enabled)
            val analytics = FirebaseAnalytics.getInstance(context)
            analytics.setAnalyticsCollectionEnabled(enabled)
            if (!enabled) {
                crashlytics.deleteUnsentReports()
                analytics.resetAnalyticsData()
            }
        }
    }

    public fun setPlaybackContext(
        playerState: String?,
        playbackSpeed: Float?,
        sleepMode: String?,
    ) {
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            sink.setCustomKey("player_state", sanitize(playerState))
            sink.setCustomKey("playback_speed", playbackSpeed?.toString() ?: "unknown")
            sink.setCustomKey("sleep_mode", sanitize(sleepMode))
        }
    }

    public fun configureRuntimeContext(
        buildType: String,
        flavor: String,
        versionName: String,
        versionCode: Long,
    ) {
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            sink.setCustomKey("build_type", sanitize(buildType))
            sink.setCustomKey("flavor", sanitize(flavor))
            sink.setCustomKey("version_name", sanitize(versionName))
            sink.setCustomKey("version_code", versionCode.toString())
            sink.log("crash_diagnostics_initialized")
        }
    }

    public fun log(message: String) {
        CrashBreadcrumbs.add(message)
        if (!isEnabled()) return
        safeRun {
            sinkFactory().log(sanitize(message))
        }
    }

    /**
     * Sets a custom key-value pair in the crash diagnostics context.
     * Values are sanitized to strings and truncated to [VALUE_LIMIT] characters.
     */
    public fun setCustomKey(
        key: String,
        value: Any?,
    ) {
        if (!isEnabled()) return
        safeRun {
            sinkFactory().setCustomKey(key, sanitize(value))
        }
    }

    /**
     * Records a structured player action breadcrumb. Helps reconstruct sequence of events before crashes.
     */
    public fun playerAction(
        action: String,
        positionMs: Long,
    ) {
        CrashBreadcrumbs.add("PLAYER $action pos=${positionMs}ms")
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            sink.setCustomKey("last_player_action", sanitize(action))
            sink.log("PLAYER[$action] pos=${positionMs}ms")
        }
    }

    /**
     * Records a network request result. Warns in Crashlytics on server errors (5xx).
     */
    public fun networkRequest(
        url: String,
        statusCode: Int,
        durationMs: Long,
    ) {
        CrashBreadcrumbs.network("NET $statusCode ${durationMs}ms ${CrashBreadcrumbs.redactUrl(url)}")
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            sink.log("NET: $statusCode ${durationMs}ms ${sanitize(CrashBreadcrumbs.redactUrl(url))}")
            if (statusCode >= 500) {
                sink.setCustomKey("last_server_error_code", statusCode.toString())
                sink.setCustomKey("last_server_error_url", sanitize(CrashBreadcrumbs.redactUrl(url)))
            }
        }
    }

    /**
     * Context for the next recorded event: [keys] as custom keys and the event and network trails as
     * Crashlytics logs (they ride along with the next crash or non-fatal).
     */
    public fun attachContext(keys: Map<String, String>) {
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            keys.forEach { (key, value) -> sink.setCustomKey(key, sanitize(value)) }
            CrashBreadcrumbs.snapshot().forEach { sink.log("EVT $it") }
            CrashBreadcrumbs.networkSnapshot().forEach { sink.log(it) }
        }
    }

    public fun reportUncaughtException(
        threadName: String,
        throwable: Throwable,
        attributes: Map<String, Any?> = emptyMap(),
    ) {
        if (!isEnabled()) return
        safeRun {
            val sink = sinkFactory()
            sink.setCustomKey("uncaught_thread_name", sanitize(threadName))
            attributes
                .filterKeys { it !in PRIVATE_ATTRIBUTES }
                .entries
                .sortedBy { it.key }
                .take(MAX_EXTRA_ATTRIBUTES)
                .forEach { (key, value) ->
                    sink.setCustomKey("ue_${key.take(32)}", sanitize(value))
                }
            sink.log("uncaught_exception")
            sink.recordException(throwable)
        }
    }

    public fun reportNonFatal(
        tag: String,
        throwable: Throwable,
        attributes: Map<String, Any?> = emptyMap(),
    ) {
        CrashBreadcrumbs.add("NON_FATAL $tag ${throwable.javaClass.simpleName}")
        if (!isEnabled()) return
        if (!shouldReport(throwable)) return
        safeRun {
            val sink = sinkFactory()
            sink.setCustomKey("non_fatal_tag", sanitize(tag))
            attributes
                .filterKeys { it !in PRIVATE_ATTRIBUTES }
                .entries
                .sortedBy { it.key }
                .take(MAX_EXTRA_ATTRIBUTES)
                .forEach { (key, value) ->
                    sink.setCustomKey("nf_${key.take(32)}", sanitize(value))
                }
            sink.log("non_fatal:$tag")
            sink.recordException(throwable)
        }
    }

    internal fun isEnabled(): Boolean = isEnabledOverride ?: (BuildConfig.HAS_GOOGLE_SERVICES && !BuildConfig.DEBUG)

    /**
     * Returns false for transient network failures (and wrapped causes) that are
     * retried automatically and carry no actionable signal.
     */
    internal fun shouldReport(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 5) {
            if (NON_ACTIONABLE_EXCEPTIONS.any { it.isInstance(current) }) return false
            current = current.cause
            depth++
        }
        return true
    }

    private fun sanitize(value: Any?): String {
        val text = value?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return "unknown"
        return if (text.length <= VALUE_LIMIT) text else text.take(VALUE_LIMIT)
    }

    private inline fun safeRun(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Never crash app from diagnostics path.
        }
    }
}

internal interface CrashDiagnosticsSink {
    fun setCustomKey(
        key: String,
        value: String,
    )

    fun recordException(throwable: Throwable)

    fun log(message: String)
}

private class FirebaseCrashDiagnosticsSink : CrashDiagnosticsSink {
    private val crashlytics: FirebaseCrashlytics by lazy { FirebaseCrashlytics.getInstance() }

    override fun setCustomKey(
        key: String,
        value: String,
    ) {
        crashlytics.setCustomKey(key, value)
    }

    override fun recordException(throwable: Throwable) {
        crashlytics.recordException(throwable)
    }

    override fun log(message: String) {
        crashlytics.log(message)
    }
}
