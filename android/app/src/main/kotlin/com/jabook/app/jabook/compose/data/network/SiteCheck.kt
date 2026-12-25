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

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Headers
import javax.inject.Inject
import javax.inject.Singleton

/** Cloudflare marks its challenge answers with this documented header. */
public fun Headers.isSiteCheck(): Boolean = this["cf-mitigated"].equals("challenge", ignoreCase = true)

/**
 * RuTracker answered with a check only the user can pass (Cloudflare, captcha, sign-in) instead of the page.
 * The page is opened in a dialog; once it is passed, the screen that needed it loads again.
 */
@Singleton
public class SiteCheck
    @Inject
    constructor() {
        private val _blocked = MutableStateFlow(false)

        /** The last topic page was replaced by a check. */
        public val blocked: StateFlow<Boolean> = _blocked.asStateFlow()

        private val _dialogUrl = MutableStateFlow<String?>(null)

        /** Page to show in the dialog, null when it is closed. */
        public val dialogUrl: StateFlow<String?> = _dialogUrl.asStateFlow()

        private val _passed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        public val passed: SharedFlow<Unit> = _passed.asSharedFlow()

        @Volatile
        private var autoShown = false

        /** Result of a topic page request; a normal answer lets the dialog open by itself again. */
        public fun onAnswer(blocked: Boolean) {
            _blocked.value = blocked
            if (!blocked) autoShown = false
        }

        /**
         * Opens the dialog. By itself it opens once until the site answers normally again: a closed dialog must not
         * return on every page, and a check that passes but does not help must not loop.
         */
        public fun ask(
            url: String,
            byUser: Boolean = false,
        ) {
            if (!byUser && autoShown) return
            autoShown = true
            _dialogUrl.value = url
        }

        public fun close(isPassed: Boolean) {
            _dialogUrl.value = null
            if (isPassed) _passed.tryEmit(Unit)
        }
    }
