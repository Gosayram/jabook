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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navOptions
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl

/**
 * Logger for Navigation.
 */
private val navigationLogger by lazy { LoggerFactoryImpl().get("Navigation") }

/**
 * Remembers and creates a [JabookAppState] instance.
 *
 * @param navController Navigation controller for the app
 */
@Composable
public fun rememberJabookAppState(
    navController: NavHostController = rememberNavController(),
    snackbarHostState: androidx.compose.material3.SnackbarHostState =
        remember { androidx.compose.material3.SnackbarHostState() },
): JabookAppState =
    remember(navController, snackbarHostState) {
        JabookAppState(navController, snackbarHostState)
    }

/**
 * State holder for the Jabook app.
 *
 * Manages:
 * - Navigation state
 * - Current destination
 * - Top-level destinations
 *
 * Based on Now in Android's NiaAppState pattern.
 */
@Stable
public class JabookAppState(
    public val navController: NavHostController,
    public val snackbarHostState: androidx.compose.material3.SnackbarHostState,
) {
    init {
        // Screen trail for crash reports; routes carry ids only, no personal data.
        navController.addOnDestinationChangedListener { _, destination, _ ->
            com.jabook.app.jabook.crash.CrashBreadcrumbs
                .screen(destination.route)
        }
    }

    /**
     * Current navigation destination.
     */
    public val currentDestination: NavDestination?
        @Composable get() =
            navController
                .currentBackStackEntryAsState()
                .value
                ?.destination

    /**
     * Top-level destinations in the app (shown in bottom nav).
     */
    public val topLevelDestinations: List<TopLevelDestination> = TopLevelDestination.entries

    /**
     * Navigates to a top-level destination.
     *
     * Handles single-top navigation to avoid multiple copies of the same destination.
     *
     * @param topLevelDestination The destination to navigate to
     */
    public fun navigateToTopLevelDestination(topLevelDestination: TopLevelDestination) {
        navigationLogger.d { "Navigating to top-level destination: ${topLevelDestination.name}" }
        when (topLevelDestination) {
            TopLevelDestination.LIBRARY -> {
                // For library, use dedicated function to ensure proper navigation
                // This handles cases where we're navigating from player or other screens
                navigateToLibrary()
            }
            TopLevelDestination.SEARCH,
            TopLevelDestination.DOWNLOADS,
            TopLevelDestination.SETTINGS,
            -> {
                val topLevelNavOptions =
                    navOptions {
                        // Pop up to the start destination of the graph to
                        // avoid building up a large stack of destinations
                        // on the back stack as users select items
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        // Avoid multiple copies of the same destination when
                        // reselecting the same item
                        launchSingleTop = true
                        // Restore state when reselecting a previously selected item
                        restoreState = true
                    }
                when (topLevelDestination) {
                    TopLevelDestination.SEARCH -> navController.navigate(SearchRoute, topLevelNavOptions)
                    TopLevelDestination.DOWNLOADS -> navController.navigate(DownloadsRoute(), topLevelNavOptions)
                    else -> navController.navigate(SettingsRoute, topLevelNavOptions)
                }
                navigationLogger.d { "Navigated to ${topLevelDestination.name}" }
            }
        }
    }

    /**
     * Navigates to the Library screen.
     *
     * Uses the same save/restore state semantics as the other top-level
     * destinations so the library's scroll position and state survive
     * round trips.
     */
    public fun navigateToLibrary() {
        navigationLogger.d { "Navigating to Library" }
        // Library is the start destination: popUpTo(start){saveState} + restoreState saved the stack above
        // it (e.g. Downloads) as Library's own state and restored it, so the tab did nothing. Pop back
        // to the live Library entry instead; it keeps its scroll state because it was never removed.
        if (!navController.popBackStack<LibraryRoute>(inclusive = false)) {
            navController.navigate(LibraryRoute) { launchSingleTop = true }
        }
        navigationLogger.d { "Navigated to Library" }
    }

    /**
     * Dedicated player shortcut: resume the current book when one is loaded,
     * fall back to the Library otherwise (Player needs a bookId to render).
     *
     * @param currentBookId Id of the currently loaded book, or null when nothing is loaded
     */
    public fun navigateToPlayer(currentBookId: String?) {
        if (currentBookId != null) {
            navigationLogger.d { "Navigating to Player for current book" }
            navController.navigate(PlayerRoute(bookId = currentBookId)) {
                launchSingleTop = true
            }
        } else {
            navigationLogger.d { "No current book; player shortcut falls back to Library" }
            navigateToLibrary()
        }
    }
}
