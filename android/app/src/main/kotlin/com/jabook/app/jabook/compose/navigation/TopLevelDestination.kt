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

package com.jabook.app.jabook.compose.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.jabook.app.jabook.R

/**
 * Top-level destinations in the Jabook app.
 * These appear in the bottom navigation bar.
 *
 * Based on Now in Android's TopLevelDestination pattern.
 */
public enum class TopLevelDestination(
    public val selectedIcon: ImageVector,
    public val unselectedIcon: ImageVector,
    @param:StringRes public val iconTextId: Int,
    @param:StringRes public val titleTextId: Int,
) {
    LIBRARY(
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        iconTextId = R.string.library,
        titleTextId = R.string.library,
    ),
    SEARCH(
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
        iconTextId = R.string.search,
        titleTextId = R.string.search,
    ),
    DOWNLOADS(
        selectedIcon = Icons.Filled.Download,
        unselectedIcon = Icons.Outlined.Download,
        iconTextId = R.string.downloads,
        titleTextId = R.string.downloads,
    ),
    SETTINGS(
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        iconTextId = R.string.navSettingsText,
        titleTextId = R.string.navSettingsText,
    ),
}
