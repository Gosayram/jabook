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

package com.jabook.app.jabook.compose.data.network

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.io.InterruptedIOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide politeness gate for every RuTracker request (all mirrors are one backend).
 *
 * - Request starts are spaced at least [MIN_SPACING_MS] apart, whoever sends them
 *   (search, topic pages, indexing, covers), so one device never bursts.
 * - A rate-limit answer (429, or 503 with Retry-After) pauses ALL traffic for a cooldown
 *   that grows with repeated strikes; meanwhile calls get a local 429 without touching
 *   the network, so the app backs off instead of hammering into a Cloudflare block.
 */
@Singleton
public class RutrackerRequestGate
    @Inject
    constructor() : Interceptor {
        private val lock = Any()
        private var nextSlotMs = 0L
        private var cooldownUntilMs = 0L
        private var strikes = 0

        /** True while traffic is paused after a rate-limit answer. */
        public fun isCoolingDown(nowMs: Long = monotonicNowMs()): Boolean = synchronized(lock) { nowMs < cooldownUntilMs }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val waitMs = reserveSlot(monotonicNowMs())
            if (waitMs < 0) {
                val retryAfterSec = (-waitMs + 999) / 1000
                return Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Paused locally after a RuTracker rate limit")
                    .header("Retry-After", retryAfterSec.toString())
                    .body("".toResponseBody(null))
                    .build()
            }
            // Waits in slices: Call.cancel() (a cancelled coroutine) neither interrupts the thread nor ends a sleep.
            val sendAtMs = monotonicNowMs() + waitMs
            while (monotonicNowMs() < sendAtMs) {
                if (chain.call().isCanceled()) throw IOException("Canceled while waiting for a RuTracker request slot")
                try {
                    Thread.sleep(minOf(WAIT_SLICE_MS, sendAtMs - monotonicNowMs()).coerceAtLeast(1))
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("Interrupted while waiting for a RuTracker request slot")
                }
            }
            val response = chain.proceed(request)
            onResponse(response.code, response.header("Retry-After"), monotonicNowMs())
            return response
        }

        /**
         * Reserves the next send slot. Returns how long to wait before sending (>= 0), or the
         * remaining cooldown as a negative number when traffic is paused (no slot reserved).
         */
        internal fun reserveSlot(nowMs: Long): Long =
            synchronized(lock) {
                if (nowMs < cooldownUntilMs) return -(cooldownUntilMs - nowMs)
                val slot = maxOf(nowMs, nextSlotMs)
                nextSlotMs = slot + MIN_SPACING_MS
                slot - nowMs
            }

        internal fun onResponse(
            code: Int,
            retryAfter: String?,
            nowMs: Long,
        ) {
            // A plain 503 is a mirror outage (mirror switching handles it); only a 503 that
            // asks us to come back later is treated as throttling.
            val throttled = code == 429 || (code == 503 && retryAfter != null)
            synchronized(lock) {
                if (!throttled) {
                    if (code in 200..399) strikes = 0
                    return
                }
                strikes++
                val escalatedMs = BASE_COOLDOWN_MS shl (strikes - 1).coerceAtMost(MAX_ESCALATION_STEPS)
                val serverMs = retryAfter?.trim()?.toLongOrNull()?.times(1000) ?: 0L
                cooldownUntilMs = nowMs + maxOf(escalatedMs, serverMs).coerceAtMost(MAX_COOLDOWN_MS)
            }
        }

        // Monotonic, pure JVM: a wall-clock change can't shorten a cooldown.
        private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000

        internal companion object {
            const val MIN_SPACING_MS: Long = 1_000L
            private const val WAIT_SLICE_MS = 100L
            const val BASE_COOLDOWN_MS: Long = 60_000L
            const val MAX_COOLDOWN_MS: Long = 15 * 60_000L

            // 60 s, 2, 4, 8, 16 min (then capped at 15 min)
            private const val MAX_ESCALATION_STEPS = 4
        }
    }
