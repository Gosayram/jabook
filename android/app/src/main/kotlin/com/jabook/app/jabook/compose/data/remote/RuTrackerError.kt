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

package com.jabook.app.jabook.compose.data.remote

/**
 * Typed errors for RuTracker operations.
 *
 * Based on Flow project analysis - provides clear error classification
 * instead of generic Exception with string messages.
 *
 * Usage:
 * ```kotlin
 * when (val result = runCatching { someOperation() }) {
 *     is Result.Success -> result.getOrNull()
 *     is Result.Failure -> {
 *         when (val error = result.exceptionOrNull()) {
 *             is RuTrackerError.Unauthorized -> handleUnauthorized()
 *             is RuTrackerError.NoData -> handleNoData()
 *             else -> handleUnknownError(error)
 *         }
 *     }
 * }
 * ```
 */
// Plain classes, not objects: a Throwable singleton would share its stack trace and suppressed list across
// every throw (detekt ObjectExtendsThrowable). Equality is by type so comparisons behave as before.
public sealed class RuTrackerError : Throwable() {
    /**
     * User is not authenticated or token is invalid.
     */
    public class Unauthorized : RuTrackerError() {
        override val message: String = "Authentication required"

        override fun equals(other: Any?): Boolean = other is Unauthorized

        override fun hashCode(): Int = Unauthorized::class.hashCode()
    }

    /**
     * No data found (empty response, topic not found, etc.).
     */
    public class NoData : RuTrackerError() {
        override val message: String = "No data available"

        override fun equals(other: Any?): Boolean = other is NoData

        override fun hashCode(): Int = NoData::class.hashCode()
    }

    /**
     * Network connection error (no internet, DNS failure, etc.).
     */
    public class NoConnection : RuTrackerError() {
        override val message: String = "No network connection"

        override fun equals(other: Any?): Boolean = other is NoConnection

        override fun hashCode(): Int = NoConnection::class.hashCode()
    }

    /**
     * Resource not found (404, topic deleted, etc.).
     */
    public class NotFound : RuTrackerError() {
        override val message: String = "Resource not found"

        override fun equals(other: Any?): Boolean = other is NotFound

        override fun hashCode(): Int = NotFound::class.hashCode()
    }

    /**
     * Bad request (400, invalid parameters, etc.).
     */
    public class BadRequest : RuTrackerError() {
        override val message: String = "Bad request"

        override fun equals(other: Any?): Boolean = other is BadRequest

        override fun hashCode(): Int = BadRequest::class.hashCode()
    }

    /**
     * Access forbidden (403, insufficient permissions, etc.).
     */
    public class Forbidden : RuTrackerError() {
        override val message: String = "Access forbidden"

        override fun equals(other: Any?): Boolean = other is Forbidden

        override fun hashCode(): Int = Forbidden::class.hashCode()
    }

    /**
     * Cloudflare challenge or protection detected.
     */
    public class CloudflareChallenge : RuTrackerError() {
        override val message: String =
            "Cloudflare protection detected. Please try again or switch mirrors."

        override fun equals(other: Any?): Boolean = other is CloudflareChallenge

        override fun hashCode(): Int = CloudflareChallenge::class.hashCode()
    }

    /**
     * Parsing error (HTML structure changed, invalid format, etc.).
     */
    public data class ParsingError(
        override val message: String,
    ) : RuTrackerError()

    /**
     * Unknown error with optional message.
     */
    public data class Unknown(
        private val errorMessage: String? = null,
    ) : RuTrackerError() {
        override val message: String
            get() = errorMessage ?: "Unknown error"
    }
}
