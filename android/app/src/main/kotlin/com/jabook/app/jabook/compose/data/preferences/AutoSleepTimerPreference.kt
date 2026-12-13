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

package com.jabook.app.jabook.compose.data.preferences

/** Auto sleep timer length in minutes; an unset proto field (0) means the documented default of 30. */
public val UserPreferences.autoSleepMinutes: Int
    get() = if (autoSleepTimerMinutes <= 0) DEFAULT_AUTO_SLEEP_MINUTES else autoSleepTimerMinutes.coerceIn(5, 240)

/** Auto sleep timer length used when the user never picked one (the proto field is unset, i.e. 0). */
public const val DEFAULT_AUTO_SLEEP_MINUTES: Int = 30
