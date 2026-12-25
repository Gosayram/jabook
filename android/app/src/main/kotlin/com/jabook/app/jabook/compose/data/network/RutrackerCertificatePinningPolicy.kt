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

import com.jabook.app.jabook.BuildConfig
import okhttp3.CertificatePinner

/**
 * Certificate pinning policy for RuTracker mirrors.
 *
 * We pin:
 * - leaf certificate SPKI for each known mirror
 * - Google Trust Services intermediates (WE1, WE6) and their root (GTS Root R4) as backups
 *
 * The root pin keeps the app working through Cloudflare's leaf and intermediate rotations (on 2026-12-25 .org
 * moved to a new leaf under WE6 and every request to it failed pinning).
 */
public object RutrackerCertificatePinningPolicy {
    // Leaf SPKI pins (captured on 2026-12-25), keyed by mirror TLD — NOT by
    // list position: reordering RUTRACKER_DEFAULT_MIRRORS in .env must never
    // re-pair hosts with the wrong pin.
    private const val PIN_LEAF_ORG: String = "sha256/LlZTLY3On/kEHZwNwghsVun8bi5mz51BkQ6cB/WFp2c="
    private const val PIN_LEAF_NET: String = "sha256/Ou31Eqtt+SGLhSsnqVrXcnlCNrYf/XBX8kbJcLBsUuA="

    private val leafPinByTld: Map<String, String> =
        mapOf(
            "org" to PIN_LEAF_ORG,
            "net" to PIN_LEAF_NET,
        )

    // Google Trust Services backups for renewals: WE1 and WE6 intermediates, GTS Root R4.
    private val backupPins: Set<String> =
        setOf(
            "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=",
            "sha256/LALux7WpkARY21N7EPPZqijs9P2Bo+RQ97hpPADIcnI=",
            "sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=",
        )

    // Canonical mirrors, supplied at build time from .env — never hardcoded.
    // Hosts whose TLD has no captured leaf pin fall back to standard validation.
    private val canonicalMirrors: List<String> =
        BuildConfig.RUTRACKER_DEFAULT_MIRRORS
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }

    public val hostPins: Map<String, Set<String>> =
        canonicalMirrors
            .mapNotNull { host ->
                val tld = host.substringAfterLast('.', "").lowercase()
                val leaf = leafPinByTld[tld] ?: return@mapNotNull null
                host to (backupPins + leaf)
            }.toMap()

    public val pinnedHosts: Set<String> = hostPins.keys

    public fun buildCertificatePinner(): CertificatePinner =
        CertificatePinner
            .Builder()
            .apply {
                hostPins.forEach { (host, pins) ->
                    add(host, *pins.toTypedArray())
                }
            }.build()
}
