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

package com.jabook.app.jabook.compose

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.designsystem.component.JabookSnackbarHost
import com.jabook.app.jabook.compose.feature.auth.AuthRoute
import com.jabook.app.jabook.compose.feature.festive.snowy
import com.jabook.app.jabook.compose.feature.player.mapBareArrowKeyUpToSeekDeltaMs
import com.jabook.app.jabook.compose.navigation.AudioSettingsRoute
import com.jabook.app.jabook.compose.navigation.DebugRoute
import com.jabook.app.jabook.compose.navigation.JabookAppState
import com.jabook.app.jabook.compose.navigation.JabookNavHost
import com.jabook.app.jabook.compose.navigation.LibraryRoute
import com.jabook.app.jabook.compose.navigation.PlayerRoute
import com.jabook.app.jabook.compose.navigation.PrivacyPolicyRoute
import com.jabook.app.jabook.compose.navigation.ScanSettingsRoute
import com.jabook.app.jabook.compose.navigation.SettingsRoute
import com.jabook.app.jabook.compose.navigation.TopLevelDestination
import com.jabook.app.jabook.compose.navigation.WebViewRoute
import com.jabook.app.jabook.compose.navigation.rememberJabookAppState
import com.jabook.app.jabook.ui.theme.JabookTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val SETTINGS_BADGE_TEST_TAG: String = "settings_badge"

/** Bottom clearance the shell reserves for the MiniPlayer; snackbar hosts offset above it. */
internal val MINI_PLAYER_FOOTER_CLEARANCE: Dp = 72.dp

/**
 * Root composable for the Jabook app.
 *
 * This is the main entry point for the Compose UI, containing:
 * - Theme wrapper
 * - Bottom navigation bar
 * - Navigation graph
 *
 * Based on Now in Android's app structure.
 *
 * @param appState App state holder, defaults to remembered state
 */
@Composable
public fun JabookApp(
    windowSizeClass: WindowSizeClass,
    intent: android.content.Intent? = null,
    onFirstMeaningfulContentDrawn: () -> Unit = {},
    onPlayerScreenVisibilityChanged: (Boolean) -> Unit = {},
    appState: JabookAppState = rememberJabookAppState(),
    viewModel: MainViewModel = hiltViewModel(),
    permissionViewModel: com.jabook.app.jabook.compose.feature.permissions.PermissionViewModel = hiltViewModel(),
    settingsViewModel: com.jabook.app.jabook.compose.feature.settings.SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activeDownloadsCount by settingsViewModel.activeDownloadsCount.collectAsStateWithLifecycle()
    val layoutMode by settingsViewModel.layoutMode.collectAsStateWithLifecycle()

    // Detect if this is a beta/dev/stage flavor by checking package name
    // Beta: com.jabook.app.jabook.beta, Dev: .dev, Stage: .stage, Prod: com.jabook.app.jabook
    val context = LocalContext.current
    val packageName = context.packageName
    val isBetaFlavor =
        com.jabook.app.jabook.ui.theme
            .isBetaFlavorPackage(packageName)

    // Effective WSC applies the user layout-mode override once at the shell, so every
    // LocalWindowSizeClass consumer (and rememberBreakpointValue) respects it.
    val effectiveWindowSizeClass =
        remember(windowSizeClass, layoutMode) {
            AdaptiveUtils.getEffectiveWindowSizeClass(windowSizeClass, context, layoutMode)
        }

    // Permission State
    val permissionUiState by permissionViewModel.uiState.collectAsStateWithLifecycle()
    var permissionSkipped by androidx.compose.runtime.saveable
        .rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }

    // Check permissions on start and when returning to the app
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionViewModel.checkPermissions()
    }

    val onboardingCompleted =
        when (uiState) {
            is MainActivityUiState.Success -> (uiState as MainActivityUiState.Success).userData.onboardingCompleted
            else -> false // Default to false during loading to avoid flickering
        }
    val useDynamicColors =
        when (uiState) {
            is MainActivityUiState.Success -> (uiState as MainActivityUiState.Success).useDynamicColors
            else -> false
        }
    val accentSwatchIndex =
        when (uiState) {
            is MainActivityUiState.Success -> (uiState as MainActivityUiState.Success).accentSwatchIndex
            else -> 0
        }

    // If onboarding is not completed, we show it.
    // It will handle its own internal navigation and permissions.
    if (!onboardingCompleted && uiState is MainActivityUiState.Success) {
        // Onboarding IS meaningful content — the splash must not wait for the library.
        androidx.compose.runtime.LaunchedEffect(Unit) { onFirstMeaningfulContentDrawn() }
        JabookTheme(
            darkTheme = isSystemInDarkTheme(),
            dynamicColor = useDynamicColors,
            isBetaFlavor = isBetaFlavor,
        ) {
            com.jabook.app.jabook.compose.feature.onboarding.OnboardingScreen(
                isBeta = isBetaFlavor,
                onFinish = {
                    permissionSkipped = true
                },
            )
        }
        return
    }

    val darkTheme =
        when (uiState) {
            is MainActivityUiState.Loading -> androidx.compose.foundation.isSystemInDarkTheme()
            is MainActivityUiState.Success -> {
                val theme = (uiState as MainActivityUiState.Success).userData.theme
                when (theme) {
                    com.jabook.app.jabook.compose.data.model.AppTheme.SYSTEM ->
                        androidx.compose.foundation
                            .isSystemInDarkTheme()
                    com.jabook.app.jabook.compose.data.model.AppTheme.LIGHT -> false
                    com.jabook.app.jabook.compose.data.model.AppTheme.DARK,
                    com.jabook.app.jabook.compose.data.model.AppTheme.AMOLED,
                    -> true
                }
            }
        }

    val isAmoledMode =
        when (uiState) {
            is MainActivityUiState.Success ->
                (uiState as MainActivityUiState.Success).userData.theme ==
                    com.jabook.app.jabook.compose.data.model.AppTheme.AMOLED
            else -> false
        }

    val selectedFont =
        when (uiState) {
            is MainActivityUiState.Loading -> com.jabook.app.jabook.compose.data.model.AppFont.DEFAULT
            is MainActivityUiState.Success -> {
                (uiState as MainActivityUiState.Success).userData.font
            }
        }

    // Winter look: theme colors, snow and lights follow the season and the user's festive settings.
    val festiveViewModel: com.jabook.app.jabook.compose.feature.festive.FestiveViewModel = hiltViewModel()
    val festive by festiveViewModel.state.collectAsStateWithLifecycle()

    // Existing check for storage permission
    if (!permissionUiState.hasStoragePermission && onboardingCompleted && !permissionSkipped) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onFirstMeaningfulContentDrawn() }
        JabookTheme(
            darkTheme = darkTheme,
            amoledMode = isAmoledMode,
            dynamicColor = useDynamicColors,
            accentSwatchIndex = accentSwatchIndex,
            isBetaFlavor = isBetaFlavor,
            selectedFont = selectedFont,
            festive = festive.showColors,
        ) {
            Surface(modifier = Modifier.fillMaxSize()) {
                com.jabook.app.jabook.compose.feature.permissions.PermissionScreen(
                    onPermissionsGranted = { permissionViewModel.checkPermissions() },
                    onSkip = { permissionSkipped = true },
                )
            }
        }
        return
    }

    // Handle deep links when intent changes
    androidx.compose.runtime.LaunchedEffect(intent) {
        val target = intent?.data
        if (target != null) {
            // Not NavController.handleDeepLink: with FLAG_ACTIVITY_NEW_TASK it restarts the whole task, without it it
            // pops the entire back stack, so Back from a notification's target left the app. singleTop: on a cold
            // start the NavHost has already opened the same target.
            val navController = appState.navController
            // The graph is set once the NavHost is composed.
            navController.currentBackStackEntryFlow.first()
            val request =
                androidx.navigation.NavDeepLinkRequest.Builder
                    .fromUri(target)
                    .build()
            if (navController.graph.hasDeepLink(request)) {
                // Screens read their arguments once, so singleTop would leave another book, topic or magnet unopened.
                val current = navController.currentBackStackEntry
                val staleScreenId =
                    current
                        ?.destination
                        ?.takeIf { it.hasDeepLink(request) && !showsDeepLinkTarget(target, current.arguments) }
                        ?.id
                navController.navigate(
                    request,
                    androidx.navigation.navOptions {
                        launchSingleTop = staleScreenId == null
                        staleScreenId?.let { popUpTo(it) { inclusive = true } }
                    },
                )
            }
        }
    }

    // Setup Lyricist for type-safe localization - REMOVED, using standard Android resources
    JabookTheme(
        darkTheme = darkTheme,
        amoledMode = isAmoledMode,
        dynamicColor = useDynamicColors,
        accentSwatchIndex = accentSwatchIndex,
        isBetaFlavor = isBetaFlavor,
        selectedFont = selectedFont,
        festive = festive.showColors,
    ) {
        val appScope = androidx.compose.runtime.rememberCoroutineScope()
        val appSnackbar =
            androidx.compose.runtime.remember(appState.snackbarHostState, appScope) {
                com.jabook.app.jabook.compose.designsystem.component
                    .AppSnackbar(appState.snackbarHostState, appScope)
            }
        com.jabook.app.jabook.compose.feature.festive.ProvideFestive(festive) {
            CompositionLocalProvider(
                LocalWindowSizeClass provides effectiveWindowSizeClass,
                com.jabook.app.jabook.compose.designsystem.component.LocalAppSnackbar provides appSnackbar,
            ) {
                com.jabook.app.jabook.compose.feature.webview
                    .SiteCheckDialog()
                // Mini-player state management using MiniPlayerViewModel
                // MiniPlayerViewModel is a lightweight wrapper around AudioPlayerController
                // Safe to instantiate at app root (no navigation dependencies)
                val miniPlayerViewModel: com.jabook.app.jabook.compose.feature.miniplayer.MiniPlayerViewModel = hiltViewModel()
                val isPlaying by miniPlayerViewModel.isPlaying.collectAsStateWithLifecycle()
                val hasNextChapter by miniPlayerViewModel.hasNextChapter.collectAsStateWithLifecycle()
                val hasPreviousChapter by miniPlayerViewModel.hasPreviousChapter.collectAsStateWithLifecycle()
                val currentBook by miniPlayerViewModel.currentBook.collectAsStateWithLifecycle()
                // Real-playback gate from the VM: visible only while the player session is
                // actually live (book loaded into the player, no terminal error) — not merely
                // because a "last played" book exists.
                val miniPlayerSessionActive by miniPlayerViewModel.isVisible.collectAsStateWithLifecycle()
                val miniPlayerResumable by miniPlayerViewModel.isResumable.collectAsStateWithLifecycle()
                val currentDestination = appState.currentDestination // Hoist to Composable scope
                val currentOnPlayerScreenVisibilityChanged by rememberUpdatedState(onPlayerScreenVisibilityChanged)

                // Check if we're on the player screen - hide mini player in that case
                val isOnPlayerScreen = currentDestination?.hierarchy?.any { it.hasRoute<PlayerRoute>() } == true
                val isOnUtilityScreen = currentDestination?.hierarchy?.any { it.isUtilityScreen() } == true
                androidx.compose.runtime.DisposableEffect(isOnPlayerScreen) {
                    currentOnPlayerScreenVisibilityChanged(isOnPlayerScreen)
                    onDispose {
                        currentOnPlayerScreenVisibilityChanged(false)
                    }
                }

                // State for mini player visibility — user-dismiss override on top of the
                // session gate (dismiss stays hidden until the book changes).
                var isMiniPlayerVisible by remember { mutableStateOf(true) }
                val miniPlayerShown =
                    (miniPlayerSessionActive || miniPlayerResumable) && isMiniPlayerVisible && !isOnPlayerScreen && !isOnUtilityScreen

                // Reset visibility when book changes
                LaunchedEffect(currentBook?.id) {
                    isMiniPlayerVisible = true
                }
                // Playback started elsewhere (notification, headset, car) brings a hidden mini player back.
                LaunchedEffect(isPlaying) {
                    if (isPlaying) isMiniPlayerVisible = true
                }

                // Drawer State
                val scope = rememberCoroutineScope()

                // No navigation drawer: four destinations fit the bar/rail (M3: drawer only for 5+,
                // deprecated in M3 Expressive); the player is reached through the mini player.
                run {
                    // NavigationSuiteScaffold automatically adapts navigation to screen size
                    // - Compact: Bottom navigation bar
                    // - Medium/Expanded: Navigation rail
                    // - Large/Extra-large: Wide navigation rail or drawer
                    val navItemColors = festiveNavColors()
                    // A detail screen (topic, book, downloads item) is not a tab: keep the tab it was opened from
                    // highlighted instead of none.
                    val currentTopLevel =
                        appState.topLevelDestinations.firstOrNull { currentDestination.isTopLevelDestinationInHierarchy(it) }
                    var lastTopLevel by rememberSaveable { mutableStateOf<TopLevelDestination?>(null) }
                    LaunchedEffect(currentTopLevel) { currentTopLevel?.let { lastTopLevel = it } }
                    val highlightedTopLevel = currentTopLevel ?: lastTopLevel
                    NavigationSuiteScaffold(
                        navigationSuiteItems = {
                            appState.topLevelDestinations.forEach { destination ->
                                val selected = destination == highlightedTopLevel

                                item(
                                    icon = {
                                        val icon =
                                            if (selected) {
                                                destination.selectedIcon
                                            } else {
                                                destination.unselectedIcon
                                            }
                                        // Snow settles on the selected tab's pill (the 64x32 dp M3 indicator) and builds up anew
                                        // on each newly selected tab; unselected icons have no surface to hold it.
                                        Box(contentAlignment = Alignment.Center) {
                                            if (selected) NavIndicatorSnow("nav_${destination.name}")
                                            TopLevelDestinationIcon(
                                                destination = destination,
                                                icon = icon,
                                                activeDownloadsCount = activeDownloadsCount,
                                            )
                                        }
                                    },
                                    label = {
                                        // One line: at a large font scale "Библиотека" broke into "Библиотек / а" on a phone.
                                        // The side padding keeps auto-sized labels off the screen edges on a 360 dp phone.
                                        // The font scale stops where "Библиотека" still fits a quarter of a 360 dp phone:
                                        // beyond it every label shrank to a size of its own and the longest was cut.
                                        val density = LocalDensity.current
                                        CompositionLocalProvider(
                                            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.1f)),
                                        ) {
                                            Text(
                                                stringResource(destination.titleTextId),
                                                modifier = Modifier.padding(horizontal = 4.dp),
                                                maxLines = 1,
                                                softWrap = false,
                                                autoSize =
                                                    androidx.compose.foundation.text.TextAutoSize.StepBased(
                                                        minFontSize = 8.sp,
                                                        maxFontSize = MaterialTheme.typography.labelMedium.fontSize,
                                                    ),
                                            )
                                        }
                                    },
                                    selected = selected,
                                    onClick = {
                                        // A restored tab may open on a nested screen, never showing its root
                                        lastTopLevel = destination
                                        appState.navigateToTopLevelDestination(destination)
                                    },
                                    colors = navItemColors,
                                )
                            }
                        },
                        // The player is full-screen: the bottom bar pushed Play below the fold on phones.
                        layoutType =
                            if (currentDestination?.hierarchy?.any {
                                    it.hasRoute<com.jabook.app.jabook.compose.navigation.PlayerRoute>()
                                } == true
                            ) {
                                androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.None
                            } else if (
                                LocalWindowSizeClass.current?.widthSizeClass?.let {
                                    it != androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Compact
                                } == true
                            ) {
                                // Wide but short windows (phone in landscape) get a rail: the default
                                // bottom bar took a third of the height there.
                                androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.NavigationRail
                            } else {
                                androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.NavigationBar
                            },
                        modifier =
                            Modifier
                                .fillMaxSize()
                                // ponytail: global Space play/pause + bare Left/Right seek (spotube
                                // SeekAction pattern) — BUBBLING onKeyEvent, so children that consume
                                // these keys (TextField Space, focus-target arrows) never reach this
                                // root handler; we only ever see un-consumed events. Returning false
                                // for everything else lets focus traversal proceed untouched.
                                // ponytail: single-step per KeyUp — PlayerScreen has no key-repeat
                                // handler/policy (its repeats are incidental KeyDown auto-repeat),
                                // which a KeyUp handler cannot mirror; add a repeat policy if needed.
                                .onKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyUp && miniPlayerShown) {
                                        when {
                                            event.key == Key.Spacebar -> {
                                                miniPlayerViewModel.togglePlayPause()
                                                true
                                            }
                                            else -> {
                                                val seekDeltaMs = mapBareArrowKeyUpToSeekDeltaMs(event)
                                                if (seekDeltaMs != null) {
                                                    miniPlayerViewModel.seekBy(seekDeltaMs)
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                        }
                                    } else {
                                        false
                                    }
                                },
                    ) {
                        // ponytail: SharedTransitionLayout wraps both NavHost and mini-player so cover
                        // morphs via sharedElement ("cover_${bookId}") instead of crossfade.
                        @OptIn(ExperimentalSharedTransitionApi::class)
                        androidx.compose.animation.SharedTransitionLayout(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .fillMaxSize(),
                                ) {
                                    JabookNavHost(
                                        appState = appState,
                                        // Landscape with 3-button nav puts the bar on the right: without this, Search's filter
                                        // button and the Settings cards sat under it. The rail already covers the start side.
                                        modifier =
                                            Modifier.fillMaxSize().windowInsetsPadding(
                                                androidx.compose.foundation.layout.WindowInsets.safeDrawing
                                                    .only(androidx.compose.foundation.layout.WindowInsetsSides.End),
                                            ),
                                        sharedTransitionScope = this@SharedTransitionLayout,
                                        onFirstMeaningfulContentDrawn = onFirstMeaningfulContentDrawn,
                                        onPlayerShortcut = { appState.navigateToPlayer(currentBook?.id) },
                                    )

                                    if (festive.showSnow) {
                                        com.jabook.app.jabook.compose.feature.festive
                                            .SnowOverlay()
                                    }

                                    JabookSnackbarHost(
                                        hostState = appState.snackbarHostState,
                                        modifier =
                                            Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(
                                                    bottom = if (miniPlayerShown) MINI_PLAYER_FOOTER_CLEARANCE else 16.dp,
                                                ),
                                    )
                                }

                                // Mini player — inside same SharedTransitionLayout for cover morph
                                // Slides in from / out to the bottom edge instead of popping.
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = miniPlayerShown && currentBook != null,
                                    // In a Column: expand/shrink too, so the content above resizes smoothly.
                                    enter =
                                        androidx.compose.animation.slideInVertically { it } +
                                            androidx.compose.animation.expandVertically() +
                                            androidx.compose.animation.fadeIn(),
                                    exit =
                                        androidx.compose.animation.slideOutVertically { it } +
                                            androidx.compose.animation.shrinkVertically() +
                                            androidx.compose.animation.fadeOut(),
                                ) {
                                    currentBook?.let { book ->
                                        run {
                                            com.jabook.app.jabook.compose.feature.player.MiniPlayer(
                                                // Local books keep their cover in files, not in coverUrl.
                                                coverUrl =
                                                    com.jabook.app.jabook.compose.core.util
                                                        .rememberCoverModel(book),
                                                title = book.title,
                                                author = book.author,
                                                isPlaying = isPlaying,
                                                onPlayPauseClick = {
                                                    if (miniPlayerSessionActive) {
                                                        miniPlayerViewModel.togglePlayPause()
                                                    } else {
                                                        // Nothing loaded yet: open the player and start where the book stopped.
                                                        appState.navController.navigate(PlayerRoute(bookId = book.id, autoPlay = true)) {
                                                            launchSingleTop = true
                                                        }
                                                    }
                                                },
                                                onNextClick = { miniPlayerViewModel.skipToNext() },
                                                onPreviousClick = { miniPlayerViewModel.skipToPrevious() },
                                                // Chapter swipes need a loaded playlist; the resume offer has none yet.
                                                hasNextChapter = miniPlayerSessionActive && hasNextChapter,
                                                hasPreviousChapter = miniPlayerSessionActive && hasPreviousChapter,
                                                onMiniPlayerClick = {
                                                    appState.navController.navigate(PlayerRoute(bookId = book.id)) {
                                                        launchSingleTop = true
                                                    }
                                                },
                                                onDismiss = {
                                                    miniPlayerViewModel.pause()
                                                    isMiniPlayerVisible = false
                                                    scope.launch {
                                                        val result =
                                                            appState.snackbarHostState.showSnackbar(
                                                                message = context.getString(R.string.mini_player_dismissed_undo),
                                                                actionLabel = context.getString(R.string.mini_player_dismissed_resume),
                                                                withDismissAction = true,
                                                                duration = SnackbarDuration.Long,
                                                            )
                                                        if (result == SnackbarResult.ActionPerformed) {
                                                            miniPlayerViewModel.play()
                                                            isMiniPlayerVisible = true
                                                        }
                                                    }
                                                },
                                                modifier =
                                                    Modifier.fillMaxWidth().let { m ->
                                                        if (windowSizeClass.widthSizeClass == WindowWidthSizeClass.Compact) {
                                                            m
                                                        } else {
                                                            m.navigationBarsPadding()
                                                        }
                                                    },
                                                currentPositionMs = miniPlayerViewModel.currentPosition,
                                                durationMs = miniPlayerViewModel.duration,
                                                fallbackProgress = if (miniPlayerSessionActive) 0f else book.progress,
                                                bookId = book.id,
                                                sharedTransitionScope = this@SharedTransitionLayout,
                                                animatedVisibilityScope = this@AnimatedVisibility,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A snow cap the size of the navigation indicator pill, centered on the icon. It takes no layout space: a 64x32
 * icon slot made the indicator itself grow to fill the whole tab.
 */
@Composable
private fun NavIndicatorSnow(key: String) {
    androidx.compose.foundation.layout.Spacer(
        Modifier
            .layout { measurable, _ ->
                val pill =
                    measurable.measure(
                        androidx.compose.ui.unit.Constraints
                            .fixed(64.dp.roundToPx(), 32.dp.roundToPx()),
                    )
                layout(0, 0) { pill.place(-pill.width / 2, -pill.height / 2) }
            }.snowy(key, 16.dp),
    )
}

@Composable
internal fun TopLevelDestinationIcon(
    destination: TopLevelDestination,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    activeDownloadsCount: Int,
) {
    val context = LocalContext.current
    if (destination == TopLevelDestination.DOWNLOADS && activeDownloadsCount > 0) {
        val downloadsStateDescription =
            context.resources.getQuantityString(
                com.jabook.app.jabook.R.plurals.downloads_active_plural,
                activeDownloadsCount,
                activeDownloadsCount,
            )
        BadgedBox(
            badge = {
                // ponytail: badge count labelSmallEmphasized ceiling — Badge defaults to labelSmall, swap to EmphasizedTypography.labelSmall if badge needs emphasis
                Badge(modifier = Modifier.testTag(SETTINGS_BADGE_TEST_TAG)) {
                    Text(if (activeDownloadsCount > 99) "99+" else activeDownloadsCount.toString())
                }
            },
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null, // the item label already names the tab
                modifier =
                    Modifier.semantics {
                        stateDescription = downloadsStateDescription
                    },
            )
        }
    } else {
        Icon(
            imageVector = icon,
            contentDescription = null, // the item label already names the tab
        )
    }
}

/**
 * Checks if the current destination is in the hierarchy of a top-level destination.
 *
 * This matches based on route name, checking if the destination route contains
 * the top-level destination name (case-insensitive).
 *
 * @param destination The top-level destination to check against
 * @return true if the current destination is part of this top-level destination's hierarchy
 */
private fun androidx.navigation.NavDestination?.isTopLevelDestinationInHierarchy(destination: TopLevelDestination): Boolean =
    this?.hierarchy?.any { navDestination ->
        when (destination) {
            TopLevelDestination.LIBRARY -> navDestination.hasRoute<LibraryRoute>()
            TopLevelDestination.SEARCH ->
                navDestination.hasRoute<com.jabook.app.jabook.compose.navigation.SearchRoute>() ||
                    navDestination.hasRoute<com.jabook.app.jabook.compose.navigation.RutrackerSearchRoute>()
            TopLevelDestination.DOWNLOADS -> navDestination.hasRoute<com.jabook.app.jabook.compose.navigation.DownloadsRoute>()
            TopLevelDestination.SETTINGS -> navDestination.hasRoute<SettingsRoute>()
        }
    } == true

/** Winter look: the selected tab gets the gold details (bar and rail); null keeps the defaults. */
@Composable
private fun festiveNavColors(): androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors? {
    val (container, content) =
        com.jabook.app.jabook.compose.feature.festive
            .festiveGold() ?: return null
    return androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults.itemColors(
        navigationBarItemColors =
            androidx.compose.material3.NavigationBarItemDefaults.colors(
                indicatorColor = container,
                selectedIconColor = content,
                // The default (secondary) label clashed with the gold pill where there is no dynamic colour (cyan).
                selectedTextColor = MaterialTheme.colorScheme.onSurface,
            ),
        navigationRailItemColors =
            androidx.compose.material3.NavigationRailItemDefaults.colors(
                indicatorColor = container,
                selectedIconColor = content,
                // The default (secondary) label clashed with the gold pill where there is no dynamic colour (cyan).
                selectedTextColor = MaterialTheme.colorScheme.onSurface,
            ),
    )
}

/** Whether a screen opened with [arguments] already shows [target] (`jabook://player/<bookId>`, `jabook://topic/<topicId>`). */
internal fun showsDeepLinkTarget(
    target: android.net.Uri,
    arguments: android.os.Bundle?,
): Boolean {
    if (target.getQueryParameter("magnetLink") != null) return false
    val id = target.pathSegments.firstOrNull() ?: return true
    val argument =
        when (target.host) {
            "player" -> "bookId"
            "topic" -> "topicId"
            else -> return true
        }
    return arguments?.getString(argument) == id
}

/** Settings, sign-in and web pages: forms and lists where the mini player only takes room. Playback goes on. */
private fun androidx.navigation.NavDestination.isUtilityScreen(): Boolean =
    hasRoute<SettingsRoute>() ||
        hasRoute<ScanSettingsRoute>() ||
        hasRoute<AudioSettingsRoute>() ||
        hasRoute<PrivacyPolicyRoute>() ||
        hasRoute<DebugRoute>() ||
        hasRoute<AuthRoute>() ||
        hasRoute<WebViewRoute>()
