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

package com.jabook.app.jabook.compose.feature.festive

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
public class FestiveViewModel
    @Inject
    constructor(
        private val repository: FestiveRepository,
    ) : ViewModel() {
        // WhileSubscribed: receivers stop in the background and the date is re-read on return.
        public val state: StateFlow<FestiveState> =
            repository.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), FestiveState())

        public fun setMode(mode: FestiveMode) {
            viewModelScope.launch { repository.setMode(mode) }
        }

        public fun setSeason(profile: FestiveSeasonProfile?) {
            viewModelScope.launch { repository.setSeason(profile) }
        }

        public fun setSnow(enabled: Boolean) {
            viewModelScope.launch { repository.setSnow(enabled) }
        }

        public fun setLights(enabled: Boolean) {
            viewModelScope.launch { repository.setLights(enabled) }
        }

        public fun setColors(enabled: Boolean) {
            viewModelScope.launch { repository.setColors(enabled) }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
