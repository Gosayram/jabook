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

@file:Suppress("DEPRECATION")

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.jabook.app.jabook.compose.feature.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AdaptStrategy
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.rememberSupportingPaneScaffoldNavigator
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl
import com.jabook.app.jabook.compose.core.navigation.NavigationClickGuard
import com.jabook.app.jabook.compose.core.theme.GlassmorphismTokens
import com.jabook.app.jabook.compose.core.theme.LocalJabookMotionScheme
import com.jabook.app.jabook.compose.core.theme.SurfaceElevationTokens
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.ContrastPolicy
import com.jabook.app.jabook.compose.core.util.HapticManager
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.core.util.rememberReduceMotion
import com.jabook.app.jabook.compose.designsystem.component.EmptyState
import com.jabook.app.jabook.compose.designsystem.component.ErrorScreen
import com.jabook.app.jabook.compose.designsystem.component.JabookModalBottomSheet
import com.jabook.app.jabook.compose.designsystem.component.JabookSnackbarHost
import com.jabook.app.jabook.compose.domain.model.BookmarkItem
import com.jabook.app.jabook.compose.feature.festive.snowy
import com.jabook.app.jabook.compose.util.rememberClickDebouncer
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Logger for PlayerScreen Composable functions.
 */
private val playerScreenLogger by lazy { LoggerFactoryImpl().get("PlayerScreen") }

/**
 * Player screen - full screen audio player.
 *
 * Displays:
 * - Book cover
 * - Title and author
 * - Playback controls
 * - Progress bar
 * - Chapter information
 *
 * @param onNavigateBack Callback to navigate back
 * @param viewModel ViewModel provided by Hilt
 */
@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3AdaptiveApi::class,
    ExperimentalMaterial3WindowSizeClassApi::class,
    dev.chrisbanes.haze.ExperimentalHazeApi::class,
)
@Composable
public fun PlayerScreen(
    onNavigateBack: () -> Unit,
    onNavigateToBook: (String) -> Unit,
    onNavigateToLibrary: () -> Unit = onNavigateBack,
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = hiltViewModel(),
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentPosition by viewModel.currentPosition.collectAsStateWithLifecycle()
    val hasNextChapter by viewModel.hasNextChapter.collectAsStateWithLifecycle()
    val hasPreviousChapter by viewModel.hasPreviousChapter.collectAsStateWithLifecycle()
    val playbackSpeed by viewModel.playbackSpeed.collectAsStateWithLifecycle()
    val pitchCorrectionEnabled by viewModel.pitchCorrectionEnabled.collectAsStateWithLifecycle()
    val sleepTimerState by viewModel.sleepTimerState.collectAsStateWithLifecycle()
    val lastSleepTimerDurationMinutes by viewModel.lastSleepTimerDurationMinutes.collectAsStateWithLifecycle()
    val normalizeEnabled by viewModel.normalizeChapterTitles.collectAsStateWithLifecycle()
    val audioSettings by viewModel.audioSettings.collectAsStateWithLifecycle()
    val visualizerWaveformDataRaw by viewModel.visualizerWaveformData.collectAsStateWithLifecycle()
    val nextBookAutoplayState by viewModel.nextBookAutoplayState.collectAsStateWithLifecycle()
    val visualizerMode by viewModel.visualizerMode.collectAsStateWithLifecycle()
    val playerStats by viewModel.playerStats.collectAsStateWithLifecycle()
    val abRepeatState by viewModel.abRepeatState.collectAsStateWithLifecycle()

    // Phased init (#59): defer heavy waveform data to avoid janky first frame
    var waveformReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameMillis { } // wait for the first frame to complete
        waveformReady = true
    }
    val emptyWaveform = remember { FloatArray(0) }
    val visualizerWaveformData = if (waveformReady) visualizerWaveformDataRaw else emptyWaveform
    val reduceMotion = rememberReduceMotion()
    val hapticFeedback = LocalHapticFeedback.current
    // ponytail: Media3 1.11 PlaybackSpeedState — system UI slider reflects 3× boost via temporarilyOverride
    val playerForSpeedState = viewModel.getPlayerForPlaybackSpeedState()
    val playbackSpeedState =
        androidx.media3.ui.compose.state
            .rememberPlaybackSpeedState(playerForSpeedState)

    // ponytail: guard per action — the shared guard let a series-autoplay NavigateToBook
    // arm the 350ms lockout that then swallowed the user's next back-press (and vice versa).
    val backNavClickGuard = remember { NavigationClickGuard() }
    val bookNavClickGuard = remember { NavigationClickGuard() }

    // Auto-initialize player when book data is ready
    // Only initialize once when we have Success state with actual chapters
    // Use derivedStateOf to avoid recomputing on every uiState emission (hot path)
    val shouldInitializePlayer by remember {
        derivedStateOf {
            uiState is PlayerState.Active && (uiState as? PlayerState.Active)?.chapters?.isNotEmpty() == true
        }
    }
    androidx.compose.runtime.LaunchedEffect(shouldInitializePlayer) {
        if (shouldInitializePlayer) {
            viewModel.dispatch(PlayerIntent.InitializePlayer)
        }
    }

    var showSpeedSheet by rememberSaveable { mutableStateOf(false) }
    var showSleepTimerSheet by rememberSaveable { mutableStateOf(false) }
    var showAudioSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showChapterSheet by rememberSaveable { mutableStateOf(false) }
    var showOverflowMenu by rememberSaveable { mutableStateOf(false) }
    var showStatsOverlay by rememberSaveable { mutableStateOf(false) }
    var isBookmarkNoteSheetVisible by rememberSaveable { mutableStateOf(false) }

    // Vinyl Mode State — driven by the player_cover_mode setting (0 = card, 1 = vinyl);
    // the pref is the source of truth, persisted from the Settings screen.
    val playerCoverMode by viewModel.playerCoverMode.collectAsStateWithLifecycle()
    val isVinylMode = playerCoverMode == 1
    var showBookmarkSheet by rememberSaveable { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }

    // Navigator for SupportingPaneScaffold — supporting pane for chapters, library-default 360/412 widths, 24dp spacer
    // Hide (not reflow) on single-pane widths: phones open chapters as a bottom sheet, and the
    // reflowed pane pushed the title and transport controls off screen.
    val scaffoldNavigator =
        rememberSupportingPaneScaffoldNavigator(
            adaptStrategies =
                SupportingPaneScaffoldDefaults.adaptStrategies(
                    supportingPaneAdaptStrategy = AdaptStrategy.Hide,
                ),
        )
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() }

    // Top of the play / seek buttons in window pixels: snackbars rise above them instead of covering them (at the
    // bottom they sat over the speed/sleep row; above that row they still hid Play on a short 720x1600 screen).
    // NaN until the row is laid out.
    var controlRowTopPx by remember { androidx.compose.runtime.mutableFloatStateOf(Float.NaN) }
    var snackbarHostBottomPx by remember { androidx.compose.runtime.mutableFloatStateOf(Float.NaN) }
    val snackbarGapPx = with(LocalDensity.current) { 8.dp.toPx() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val audioManager = remember(context) { context.getSystemService<AudioManager>() }
    val wsc = LocalWindowSizeClass.current
    val isCompactScreen =
        wsc?.widthSizeClass == androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Compact
    val openSettingsLabel = stringResource(R.string.openSettings)
    val notificationPermissionPlaybackHint = stringResource(R.string.notificationPermissionPlaybackHint)
    val audioVisualizerPermissionHint = stringResource(R.string.audioVisualizerPermissionHint)

    val currentOnNavigateBack by rememberUpdatedState(onNavigateBack)
    val currentOnNavigateToBook by rememberUpdatedState(onNavigateToBook)

    // Sleep timer expiry haptic — double vibration when timer transitions from active to idle
    val sleepTimerMode = (uiState as? PlayerState.Active)?.sleepTimerMode
    var previousSleepTimerMode by remember { mutableStateOf(sleepTimerMode) }
    LaunchedEffect(sleepTimerMode) {
        val prev = previousSleepTimerMode
        val curr = sleepTimerMode
        previousSleepTimerMode = curr
        if (prev != null && prev != PlayerSleepTimerMode.IDLE && curr == PlayerSleepTimerMode.IDLE) {
            HapticManager.performLongPress(hapticFeedback)
            delay(100)
            HapticManager.performLongPress(hapticFeedback)
        }
    }

    LaunchedEffect(viewModel) {
        // collect, not collectLatest: a later effect must not cancel a shown snackbar and its Undo action.
        viewModel.effects.collect { effect ->
            when (effect) {
                is PlayerEffect.ShowError ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            com.jabook.app.jabook.compose.designsystem.component
                                .JabookSnackbarVisuals(effect.message, isError = true),
                        )
                    }
                is PlayerEffect.ShowSnackbar ->
                    scope.launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message = effect.message,
                                actionLabel = effect.actionLabel,
                                // With an action M3 defaults to Indefinite: a hint then covered the
                                // speed/sleep/chapters row until tapped.
                                withDismissAction = effect.actionLabel != null,
                                duration = androidx.compose.material3.SnackbarDuration.Long,
                            )
                        if (
                            result == androidx.compose.material3.SnackbarResult.ActionPerformed &&
                            effect.actionIntent != null
                        ) {
                            viewModel.dispatch(effect.actionIntent)
                        }
                    }
                PlayerEffect.NavigateBack -> backNavClickGuard.run(currentOnNavigateBack)
                is PlayerEffect.NavigateToBook -> bookNavClickGuard.run { currentOnNavigateToBook(effect.bookId) }
            }
        }
    }

    // Keep expensive visual effects in sync with Battery Saver while the player is visible.
    var isPowerSaveMode by remember(context) {
        val powerManager = context.getSystemService<PowerManager>()
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    receiverContext: Context,
                    intent: Intent,
                ) {
                    isPowerSaveMode = receiverContext.getSystemService<PowerManager>()?.isPowerSaveMode == true
                }
            }
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    var hasRecordAudioPermission by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    LifecycleResumeEffect(context) {
        hasRecordAudioPermission =
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }

    val notificationPermissionsLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            contract =
                androidx.activity.result.contract.ActivityResultContracts
                    .RequestMultiplePermissions(),
            onResult = { result ->
                // Handle Notification permission result
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    val notificationGranted = result[android.Manifest.permission.POST_NOTIFICATIONS] ?: false
                    if (!notificationGranted) {
                        // Show rationale via snackbar if denied
                        playerScreenLogger.w { "Notification permission denied" }
                        scope.launch {
                            val snackResult =
                                snackbarHostState.showSnackbar(
                                    message = notificationPermissionPlaybackHint,
                                    actionLabel = openSettingsLabel,
                                    duration = androidx.compose.material3.SnackbarDuration.Indefinite,
                                )
                            if (snackResult == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                                try {
                                    val intent =
                                        android.content
                                            .Intent(
                                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            ).apply {
                                                data = android.net.Uri.fromParts("package", context.packageName, null)
                                            }
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    playerScreenLogger.e(e) { "Failed to open settings" }
                                }
                            }
                        }
                    }
                }
            },
        )

    val recordAudioPermissionLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            contract =
                androidx.activity.result.contract.ActivityResultContracts
                    .RequestPermission(),
            onResult = { granted ->
                hasRecordAudioPermission = granted
                if (granted) {
                    playerScreenLogger.d { "RECORD_AUDIO permission granted by user intent" }
                    viewModel.dispatch(PlayerIntent.InitializeVisualizer)
                } else {
                    playerScreenLogger.w { "RECORD_AUDIO permission denied by user intent" }
                    scope.launch {
                        val snackResult =
                            snackbarHostState.showSnackbar(
                                message = audioVisualizerPermissionHint,
                                actionLabel = openSettingsLabel,
                                duration = androidx.compose.material3.SnackbarDuration.Indefinite,
                            )
                        if (snackResult == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                            try {
                                val intent =
                                    android.content
                                        .Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        ).apply {
                                            data = android.net.Uri.fromParts("package", context.packageName, null)
                                        }
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                playerScreenLogger.e(e) { "Failed to open settings" }
                            }
                        }
                    }
                }
            },
        )

    val requestRecordAudioPermission: () -> Unit = {
        val alreadyGranted =
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (alreadyGranted) {
            hasRecordAudioPermission = true
            viewModel.dispatch(PlayerIntent.InitializeVisualizer)
        } else {
            recordAudioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    val requestNotificationPermissionForPlayback: () -> Unit = {
        val notificationPermissionGranted =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                androidx.core.content.ContextCompat
                    .checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        val permissionsToRequest =
            PlayerPermissionPolicy.playbackPermissionsToRequest(
                sdkInt = android.os.Build.VERSION.SDK_INT,
                isNotificationPermissionGranted = notificationPermissionGranted,
            )
        val permissionsMissing =
            permissionsToRequest.filter {
                androidx.core.content.ContextCompat
                    .checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }

        if (permissionsMissing.isNotEmpty()) {
            playerScreenLogger.d { "Requesting playback permissions: $permissionsMissing" }
            notificationPermissionsLauncher.launch(permissionsMissing.toTypedArray())
        }
    }

    // ponytail: auto-open supporting pane on Expanded when book loaded
    LaunchedEffect(wsc?.widthSizeClass, uiState is PlayerState.Active) {
        if (wsc?.widthSizeClass == androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Expanded &&
            uiState is PlayerState.Active &&
            !scaffoldNavigator.canNavigateBack()
        ) {
            scaffoldNavigator.navigateTo(SupportingPaneScaffoldRole.Supporting)
        } else if (isCompactScreen && scaffoldNavigator.canNavigateBack()) {
            // Phones show chapters in a bottom sheet. The pane opened in landscape stayed the destination after
            // rotating back, and the player showed only the chapter list.
            scaffoldNavigator.navigateBack()
        }
    }

    // Back priority chain. ModalBottomSheets register their own back handlers
    // and win while shown. StatsOverlay is a plain
    // AnimatedVisibility with no handler, so it must be dismissed here first.
    // Then collapse the supporting chapters pane, then navigate back to library.
    // androidx.activity.compose.BackHandler already participates in Android 14+
    // predictive back; a finger-following pane animation would need
    // PredictiveBackHandler + a progress-driven partial expand (skipped — ceiling).
    // Intercept only when something is open: otherwise the NavHost pops with the system
    // predictive-back animation (an always-on handler disabled it on the player).
    androidx.activity.compose.BackHandler(enabled = showStatsOverlay || scaffoldNavigator.canNavigateBack()) {
        when {
            showStatsOverlay -> showStatsOverlay = false
            scaffoldNavigator.canNavigateBack() -> {
                scope.launch {
                    scaffoldNavigator.navigateBack()
                }
            }
            else -> backNavClickGuard.run { currentOnNavigateBack() }
        }
    }

    // Playback Speed Sheet
    if (showSpeedSheet) {
        PlaybackSpeedSheet(
            currentSpeed = playbackSpeed,
            pitchCorrectionEnabled = pitchCorrectionEnabled,
            onSpeedSelected = { speed ->
                viewModel.dispatch(PlayerIntent.SetPlaybackSpeed(speed))
            },
            onPitchCorrectionChanged = { enabled ->
                viewModel.dispatch(PlayerIntent.SetPitchCorrectionEnabled(enabled))
            },
            onDismiss = { showSpeedSheet = false },
        )
    }

    // Sleep Timer Sheet
    if (showSleepTimerSheet) {
        val autoSleepEnabled by viewModel.autoSleepTimerEnabled.collectAsStateWithLifecycle()
        val autoSleepMinutes by viewModel.autoSleepTimerMinutes.collectAsStateWithLifecycle()
        SleepTimerSheet(
            currentState = sleepTimerState,
            lastUsedDurationMinutes = lastSleepTimerDurationMinutes,
            onStartTimer = { minutes ->
                viewModel.dispatch(PlayerIntent.StartSleepTimer(minutes))
            },
            onStartTimerEndOfChapter = {
                viewModel.dispatch(PlayerIntent.StartSleepTimerEndOfChapter)
            },
            onStartTimerEndOfTrack = {
                viewModel.dispatch(PlayerIntent.StartSleepTimerEndOfTrack)
            },
            onCancelTimer = { viewModel.dispatch(PlayerIntent.CancelSleepTimer) },
            onDismiss = { showSleepTimerSheet = false },
            autoSleepEnabled = autoSleepEnabled,
            autoSleepMinutes = autoSleepMinutes,
            onAutoSleepToggle = { enabled -> viewModel.updateAutoSleepTimer(enabled = enabled) },
            onAutoSleepMinutesChange = { minutes -> viewModel.updateAutoSleepTimer(minutes = minutes) },
        )
    }

    // Resume after long pause sheet (TASK-PLAYER-38)
    val resumeState by viewModel.resumeAfterLongPauseState.collectAsStateWithLifecycle()
    if (resumeState != null) {
        resumeState?.let { data ->
            JabookModalBottomSheet(
                onDismissRequest = { viewModel.dismissResumeAfterLongPause() },
            ) {
                ResumeAfterLongPauseSheet(
                    chapterName =
                        com.jabook.app.jabook.compose.core.util.ChapterUtils.displayTitle(
                            data.chapterName,
                            data.chapterIndex,
                            stringResource(R.string.chapter_prefix),
                        ),
                    chapterPosition = data.chapterPosition,
                    daysAgo = data.daysAgo,
                    onContinue = { viewModel.resumeAfterLongPauseContinue() },
                    onRestartChapter = { viewModel.resumeAfterLongPauseRestartChapter() },
                    onSelectChapter = {
                        viewModel.resumeAfterLongPauseSelectChapter()
                        showChapterSheet = true
                    },
                    onDismiss = { viewModel.dismissResumeAfterLongPause() },
                )
            }
        }
    }

    // Removed Chapter Selector Sheet - using adaptive pane instead
    if (showChapterSheet && uiState is PlayerState.Active) {
        val state = uiState as PlayerState.Active
        JabookModalBottomSheet(
            onDismissRequest = { showChapterSheet = false },
        ) {
            PlayerChapterPane(
                chapters = state.chapters,
                currentChapterIndex = state.currentChapterIndex,
                normalizeEnabled = normalizeEnabled,
                onChapterClick = { chapterIndex ->
                    viewModel.dispatch(PlayerIntent.SelectChapter(chapterIndex))
                    showChapterSheet = false
                },
            )
        }
    }

    // Audio Enhancements Sheet
    if (showAudioSettingsSheet) {
        AudioSettingsSheet(
            state = audioSettings,
            onUpdateSettings = {
                volumeBoostLevel,
                skipSilence,
                skipSilenceThresholdDb,
                skipSilenceMinMs,
                skipSilenceMode,
                normalizeVolume,
                speechEnhancer,
                autoVolumeLeveling,
                ->
                viewModel.dispatch(
                    PlayerIntent.UpdateAudioSettings(
                        volumeBoostLevel = volumeBoostLevel,
                        skipSilence = skipSilence,
                        skipSilenceThresholdDb = skipSilenceThresholdDb,
                        skipSilenceMinMs = skipSilenceMinMs,
                        skipSilenceMode = skipSilenceMode,
                        normalizeVolume = normalizeVolume,
                        speechEnhancer = speechEnhancer,
                        autoVolumeLeveling = autoVolumeLeveling,
                    ),
                )
            },
            onDismiss = { showAudioSettingsSheet = false },
        )
    }

    // Player Overflow Menu Sheet
    if (showOverflowMenu && uiState is PlayerState.Active) {
        val state = uiState as PlayerState.Active
        JabookModalBottomSheet(
            onDismissRequest = { showOverflowMenu = false },
        ) {
            PlayerOverflowMenuSheet(
                isFavorite = state.book.isFavorite,
                hasLyrics = !state.lyrics.isNullOrEmpty(),
                showingLyrics = showLyrics && !state.lyrics.isNullOrEmpty(),
                onShareClick = {
                    val shareIntent =
                        android.content.Intent().apply {
                            action = android.content.Intent.ACTION_SEND
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                // Local books often have no author: "Title by " read as broken
                                if (state.book.author.isBlank()) {
                                    state.book.title
                                } else {
                                    context.getString(R.string.playerShareByFormat, state.book.title, state.book.author)
                                },
                            )
                            type = "text/plain"
                        }
                    context.startActivity(
                        android.content.Intent.createChooser(shareIntent, null),
                    )
                },
                onToggleFavorite = {
                    viewModel.toggleFavorite()
                },
                onToggleLyrics = {
                    HapticManager.performTap(hapticFeedback)
                    showLyrics = !showLyrics
                },
                onAudioSettingsClick = { showAudioSettingsSheet = true },
                // The visualizer is drawn only on wider layouts and needs the record-audio permission.
                onVisualizerModeCycle =
                    if (wsc != null && wsc.widthSizeClass != androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Compact) {
                        {
                            if (hasRecordAudioPermission) {
                                viewModel.dispatch(PlayerIntent.CycleVisualizerMode)
                            } else {
                                requestRecordAudioPermission()
                            }
                        }
                    } else {
                        null
                    },
                onChapterRepeatClick = { viewModel.dispatch(PlayerIntent.ToggleChapterRepeat) },
                onABRepeatClick = { viewModel.dispatch(PlayerIntent.ToggleABRepeat) },
                chapterRepeatMode = state.chapterRepeatMode,
                abRepeatState = abRepeatState,
                onStatsClick = { showStatsOverlay = true },
                onDismiss = { showOverflowMenu = false },
            )
        }
    }

    // Bookmarks Sheet
    if (showBookmarkSheet && uiState is PlayerState.Active) {
        val state = uiState as PlayerState.Active
        JabookModalBottomSheet(
            onDismissRequest = { showBookmarkSheet = false },
            title = stringResource(R.string.bookmarks),
        ) {
            BookmarksSheet(
                bookmarks = state.bookmarks,
                currentPositionMs = currentPosition,
                chapters = state.chapters,
                currentChapterIndex = state.currentChapterIndex,
                onJumpToBookmark = { bookmark ->
                    viewModel.seekToBookmark(bookmark)
                },
                onDeleteBookmark = { bookmarkId ->
                    val deleted = state.bookmarks.firstOrNull { it.id == bookmarkId }
                    viewModel.deleteBookmark(bookmarkId)
                    if (deleted != null) {
                        scope.launch {
                            var undone = false
                            try {
                                val result =
                                    snackbarHostState.showSnackbar(
                                        message = context.getString(R.string.bookmarkDeleted),
                                        actionLabel = context.getString(R.string.undoAction),
                                        duration = androidx.compose.material3.SnackbarDuration.Long,
                                    )
                                if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                                    undone = true
                                    viewModel.restoreBookmark(deleted)
                                }
                            } finally {
                                // Voice notes go only once Undo is off the table: deleting them up front made Undo
                                // bring the bookmark back without its recording.
                                if (!undone) deleteBookmarkVoiceNotes(context.filesDir, bookmarkId)
                            }
                        }
                    } else {
                        deleteBookmarkVoiceNotes(context.filesDir, bookmarkId)
                    }
                },
                snackbarHost = { JabookSnackbarHost(hostState = snackbarHostState) },
                onDismiss = { showBookmarkSheet = false },
                onAddBookmark = { viewModel.addBookmarkAtCurrentPosition() },
            )
        }
    }

    // Player content

    // Over the cover backdrop the bar and the status bar take the colour readable on it: the theme's (dark in the light
    // theme) was near-invisible on a dark cover.
    val barContent =
        (uiState as? PlayerState.Active)
            ?.themeColors
            ?.surfaceColor
            ?.let { ContrastPolicy.preferredOnColor(it) }
            ?: MaterialTheme.colorScheme.onSurface
    com.jabook.app.jabook.compose.designsystem.component
        .StatusBarIcons(light = barContent.luminance() > 0.5f)

    // SupportingPaneScaffold for adaptive chapter display (library-default 360/412 widths, 24dp spacer)
    SupportingPaneScaffold(
        directive = scaffoldNavigator.scaffoldDirective,
        value = scaffoldNavigator.scaffoldValue,
        mainPane = {
            AnimatedPane(modifier = Modifier) {
                val scaffoldDensity = LocalDensity.current
                Scaffold(
                    // TopAppBar applies statusBars insets itself; zero top to avoid double inset.
                    // Only preserve navigation bar insets for bottom content offset.
                    contentWindowInsets =
                        WindowInsets(
                            left = WindowInsets.systemBars.getLeft(scaffoldDensity, LayoutDirection.Ltr),
                            top = 0,
                            right = WindowInsets.systemBars.getRight(scaffoldDensity, LayoutDirection.Ltr),
                            bottom = WindowInsets.systemBars.getBottom(scaffoldDensity),
                        ),
                    modifier = Modifier.fillMaxSize(),
                    snackbarHost = {
                        JabookSnackbarHost(
                            hostState = snackbarHostState,
                            modifier =
                                Modifier
                                    // Measured before the lift (outer modifier): no feedback through the offset.
                                    .onGloballyPositioned { snackbarHostBottomPx = it.boundsInWindow().bottom }
                                    .offset {
                                        val lift = snackbarHostBottomPx - (controlRowTopPx - snackbarGapPx)
                                        androidx.compose.ui.unit.IntOffset(
                                            0,
                                            if (lift.isNaN() || lift <= 0f) 0 else -lift.toInt(),
                                        )
                                    },
                        )
                    },
                    topBar = {
                        androidx.compose.material3.TopAppBar(
                            title = {
                                androidx.compose.material3.Text(
                                    text = stringResource(R.string.nowListening),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = barContent.copy(alpha = 0.85f),
                                )
                            },
                            navigationIcon = {
                                androidx.compose.material3.IconButton(
                                    onClick = { backNavClickGuard.run(currentOnNavigateBack) },
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.backAction),
                                    )
                                }
                            },
                            actions = {
                                if (com.jabook.app.jabook.BuildConfig.DEBUG) {
                                    IconButton(onClick = { showStatsOverlay = true }) {
                                        Icon(
                                            imageVector = Icons.Filled.Info,
                                            contentDescription = stringResource(R.string.statsForNerds),
                                        )
                                    }
                                }
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.playerOverflowMenu),
                                    )
                                }
                            },
                            colors =
                                androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                    navigationIconContentColor = barContent,
                                    actionIconContentColor = barContent,
                                ),
                        )
                    },
                ) { padding ->
                    // The cover backdrop runs under the transparent top bar (no seam); only the player content is inset.
                    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
                    val drawsUnderTopBar = uiState is PlayerState.Active
                    Box(
                        modifier =
                            Modifier
                                .padding(
                                    start = padding.calculateStartPadding(layoutDirection),
                                    top = if (drawsUnderTopBar) 0.dp else padding.calculateTopPadding(),
                                    end = padding.calculateEndPadding(layoutDirection),
                                    // The player pads its controls for the navigation bar itself; insetting here too
                                    // left the light window background as a white strip under the dark backdrop.
                                    bottom = if (drawsUnderTopBar) 0.dp else padding.calculateBottomPadding(),
                                ).onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    val shouldIgnoreShortcuts =
                                        showStatsOverlay ||
                                            showSpeedSheet ||
                                            showSleepTimerSheet ||
                                            showAudioSettingsSheet ||
                                            showChapterSheet ||
                                            isBookmarkNoteSheetVisible ||
                                            showOverflowMenu
                                    if (shouldIgnoreShortcuts) return@onPreviewKeyEvent false
                                    when (keyEvent.key) {
                                        Key.DirectionUp -> {
                                            audioManager?.adjustMusicVolumeIfMutable(
                                                direction = AudioManager.ADJUST_RAISE,
                                                flags = AudioManager.FLAG_SHOW_UI,
                                            )
                                            true
                                        }
                                        Key.DirectionDown -> {
                                            audioManager?.adjustMusicVolumeIfMutable(
                                                direction = AudioManager.ADJUST_LOWER,
                                                flags = AudioManager.FLAG_SHOW_UI,
                                            )
                                            true
                                        }
                                        Key.B -> {
                                            val activeState = uiState as? PlayerState.Active ?: return@onPreviewKeyEvent false
                                            viewModel.addBookmarkAtPosition(
                                                chapterIndex = activeState.currentChapterIndex,
                                                positionMs = currentPosition,
                                            )
                                            true
                                        }
                                        Key.Escape -> {
                                            if (scaffoldNavigator.canNavigateBack()) {
                                                scope.launch { scaffoldNavigator.navigateBack() }
                                            } else {
                                                backNavClickGuard.run { onNavigateBack() }
                                            }
                                            true
                                        }
                                        else -> {
                                            val intent = mapKeyEventToPlayerIntent(keyEvent) ?: return@onPreviewKeyEvent false
                                            viewModel.dispatch(intent)
                                            true
                                        }
                                    }
                                },
                    ) {
                        val overlayHazeState = rememberHazeState()
                        val motionScheme = LocalJabookMotionScheme.current
                        val spatialSpec = motionScheme.defaultSpatialSpec<Float>()
                        val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
                        val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()
                        val fastSpatialSpec = motionScheme.fastSpatialSpec<Float>()
                        AnimatedContent(
                            targetState = uiState,
                            transitionSpec = {
                                if (reduceMotion) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    (
                                        fadeIn(animationSpec = effectsSpec) +
                                            scaleIn(initialScale = 0.98f, animationSpec = spatialSpec)
                                    ).togetherWith(
                                        fadeOut(animationSpec = fastEffectsSpec) +
                                            scaleOut(targetScale = 1.02f, animationSpec = fastSpatialSpec),
                                    )
                                }
                            },
                            contentKey = { state -> playerStateContentKey(state) },
                            label = "player_state_transition",
                        ) { animatedState ->
                            when (animatedState) {
                                is PlayerState.Loading -> {
                                    PlayerLoadingSkeleton(
                                        reduceMotion = reduceMotion,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                is PlayerState.Active -> {
                                    val state = animatedState

                                    // Click debouncer for preventing double clicks (inspired by Easybook)
                                    val clickDebouncer = rememberClickDebouncer(debounceTimeMs = 300)

                                    PremiumPlayerBackground(
                                        themeColors = state.themeColors,
                                        coverImageModel =
                                            com.jabook.app.jabook.compose.core.util
                                                .rememberCoverModel(state.book),
                                        hazeState = overlayHazeState,
                                        isPowerSaveMode = isPowerSaveMode,
                                        isPlaying = state.isPlaying,
                                    ) {
                                        PlayerContent(
                                            onControlRowTop = { controlRowTopPx = it },
                                            chaptersPaneVisible =
                                                scaffoldNavigator.scaffoldValue[SupportingPaneScaffoldRole.Supporting] ==
                                                    androidx.compose.material3.adaptive.layout.PaneAdaptedValue.Expanded,
                                            state = state,
                                            parseChapterMetadata = viewModel::parseChapterMetadata,
                                            playbackSpeed = playbackSpeed,
                                            reduceMotion = reduceMotion,
                                            hazeState = overlayHazeState,
                                            isVinylMode = isVinylMode,
                                            sleepTimerState = sleepTimerState,
                                            normalizeEnabled = normalizeEnabled,
                                            chapterRepeatMode = state.chapterRepeatMode,
                                            visualizerWaveformData = visualizerWaveformData,
                                            abRepeatState = abRepeatState,
                                            onABRepeatClick = {
                                                HapticManager.performTap(hapticFeedback)
                                                viewModel.dispatch(PlayerIntent.ToggleABRepeat)
                                            },
                                            onPlayPause = {
                                                HapticManager.performLongPress(hapticFeedback)
                                                requestNotificationPermissionForPlayback()
                                                clickDebouncer.debounce {
                                                    viewModel.dispatch(PlayerIntent.TogglePlayPause)
                                                }
                                            },
                                            onSkipNext = {
                                                HapticManager.performGesture(hapticFeedback)
                                                clickDebouncer.debounce {
                                                    val activeState = uiState as? PlayerState.Active ?: return@debounce
                                                    when (
                                                        val action =
                                                            ChapterNavigationPolicy.resolveNextAction(
                                                                activeState.chapters,
                                                                activeState.currentChapterIndex,
                                                            )
                                                    ) {
                                                        is ChapterNavigationAction.JumpToChapter ->
                                                            viewModel.skipToChapter(
                                                                action.chapterIndex,
                                                            )
                                                        is ChapterNavigationAction.EndOfBook -> viewModel.dispatch(PlayerIntent.SkipNext)
                                                        is ChapterNavigationAction.RestartCurrentChapter ->
                                                            viewModel.skipToChapter(
                                                                action.chapterIndex,
                                                            )
                                                    }
                                                }
                                            },
                                            onSkipPrevious = {
                                                HapticManager.performGesture(hapticFeedback)
                                                clickDebouncer.debounce {
                                                    viewModel.dispatch(PlayerIntent.SkipPrevious)
                                                }
                                            },
                                            onSwipeDown = { backNavClickGuard.run { currentOnNavigateBack() } },
                                            hasNextChapter = hasNextChapter,
                                            hasPreviousChapter = hasPreviousChapter,
                                            onSeek = { positionMs ->
                                                viewModel.dispatch(PlayerIntent.SeekTo(positionMs))
                                            },
                                            onScrubbingMode = viewModel::setScrubbingMode,
                                            onSeekForward = {
                                                HapticManager.performTap(hapticFeedback)
                                                clickDebouncer.debounce { viewModel.dispatch(PlayerIntent.SeekForward) }
                                            },
                                            onSeekBackward = {
                                                HapticManager.performTap(hapticFeedback)
                                                clickDebouncer.debounce { viewModel.dispatch(PlayerIntent.SeekBackward) }
                                            },
                                            onSelectChapter = { chapterIndex, positionMs ->
                                                viewModel.dispatch(PlayerIntent.SelectChapter(chapterIndex, positionMs))
                                            },
                                            onChapterClick = {
                                                // Phone: bottom sheet, larger screens: supporting pane.
                                                clickDebouncer.debounce {
                                                    if (isCompactScreen) {
                                                        showChapterSheet = true
                                                    } else {
                                                        scope.launch {
                                                            if (scaffoldNavigator.canNavigateBack()) {
                                                                scaffoldNavigator.navigateBack()
                                                            } else {
                                                                scaffoldNavigator.navigateTo(
                                                                    SupportingPaneScaffoldRole.Supporting,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            onSpeedClick = {
                                                HapticManager.performLongPress(hapticFeedback)
                                                showSpeedSheet = true
                                            },
                                            onHoldToBoostStart = {
                                                HapticManager.performLongPress(hapticFeedback)
                                                // ponytail fallback: if player null, ViewModel uses SetPlaybackSpeed intent
                                                viewModel.startHoldToBoost(playbackSpeed, playbackSpeedState)
                                            },
                                            onHoldToBoostEnd = {
                                                viewModel.endHoldToBoost(playbackSpeedState)
                                            },
                                            onAudioSettingsClick = { showAudioSettingsSheet = true },
                                            onSleepTimerClick = {
                                                HapticManager.performTap(hapticFeedback)
                                                showSleepTimerSheet = true
                                            },
                                            onChapterRepeatClick = {
                                                HapticManager.performTap(hapticFeedback)
                                                clickDebouncer.debounce {
                                                    viewModel.dispatch(PlayerIntent.ToggleChapterRepeat)
                                                }
                                            },
                                            onBookmarksClick = {
                                                HapticManager.performLongPress(hapticFeedback)
                                                showBookmarkSheet = true
                                            },
                                            onStatsClick = { showStatsOverlay = true },
                                            onAddBookmarkAtPosition = { chapterIndex, positionMs, onCreated ->
                                                viewModel.addBookmarkAtPosition(
                                                    chapterIndex = chapterIndex,
                                                    positionMs = positionMs,
                                                    onCreated = onCreated,
                                                )
                                            },
                                            onUpdateBookmark = { bookmarkId, noteText, noteAudioPath ->
                                                viewModel.updateBookmarkContent(
                                                    bookmarkId = bookmarkId,
                                                    noteText = noteText,
                                                    noteAudioPath = noteAudioPath,
                                                )
                                            },
                                            onDeleteBookmark = { bookmarkId ->
                                                val deleted =
                                                    (uiState as? PlayerState.Active)?.bookmarks?.firstOrNull {
                                                        it.id == bookmarkId
                                                    }
                                                deleteBookmarkVoiceNotes(context.filesDir, bookmarkId)
                                                viewModel.deleteBookmark(bookmarkId)
                                                if (deleted != null) {
                                                    scope.launch {
                                                        val result =
                                                            snackbarHostState.showSnackbar(
                                                                message = context.getString(R.string.bookmarkDeleted),
                                                                actionLabel = context.getString(R.string.undoAction),
                                                                duration = androidx.compose.material3.SnackbarDuration.Long,
                                                            )
                                                        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                                                            viewModel.restoreBookmark(deleted)
                                                        }
                                                    }
                                                }
                                            },
                                            hasRecordAudioPermission = hasRecordAudioPermission,
                                            onRequestRecordAudioPermission = requestRecordAudioPermission,
                                            onInitializeVisualizer = {
                                                viewModel.dispatch(PlayerIntent.InitializeVisualizer)
                                            },
                                            onSetVisualizerEnabled = { enabled ->
                                                viewModel.dispatch(PlayerIntent.SetVisualizerEnabled(enabled))
                                            },
                                            visualizerMode = visualizerMode,
                                            onVisualizerModeCycle = {
                                                viewModel.dispatch(PlayerIntent.CycleVisualizerMode)
                                            },
                                            onBookmarkNoteSheetVisibilityChanged = { isBookmarkNoteSheetVisible = it },
                                            snackbarHostState = snackbarHostState,
                                            currentPositionMs = { currentPosition },
                                            hasLyrics = !state.lyrics.isNullOrEmpty(),
                                            showingLyrics = showLyrics && !state.lyrics.isNullOrEmpty(),
                                            onToggleLyrics = {
                                                HapticManager.performTap(hapticFeedback)
                                                showLyrics = !showLyrics
                                            },
                                            modifier =
                                                Modifier.padding(top = padding.calculateTopPadding()).hazeEffect(
                                                    state = overlayHazeState,
                                                    style =
                                                        dev.chrisbanes.haze.HazeDefaults.style(
                                                            backgroundColor =
                                                                MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                                                            tint =
                                                                dev.chrisbanes.haze.HazeTint(
                                                                    Brush.verticalGradient(
                                                                        listOf(
                                                                            Color.Black.copy(alpha = 0.35f),
                                                                            Color.Black.copy(alpha = 0.55f),
                                                                        ),
                                                                    ),
                                                                ),
                                                            blurRadius = GlassmorphismTokens.PLAYER_CONTROLS_BLUR,
                                                        ),
                                                ) {
                                                    // 80%-resolution blur input — haze docs: ≥0.8 is
                                                    // imperceptible vs full-res; haze's built-in
                                                    // downscaled-blur pattern.
                                                    inputScale =
                                                        dev.chrisbanes.haze.HazeInputScale
                                                            .Fixed(0.8f)
                                                    // Pre-S / power-save: no RenderEffect, fall back to a tint scrim.
                                                    fallbackTint =
                                                        dev.chrisbanes.haze.HazeTint(
                                                            Color.Black.copy(alpha = 0.6f),
                                                        )
                                                },
                                            sharedTransitionScope = sharedTransitionScope,
                                            animatedVisibilityScope = animatedVisibilityScope,
                                        )
                                    }
                                }
                                is PlayerState.Error -> {
                                    val state = animatedState
                                    ErrorScreen(
                                        message = state.message,
                                        onRetry = viewModel::retryAfterError,
                                    )
                                }
                                is PlayerState.Empty -> {
                                    EmptyState(
                                        message = stringResource(R.string.noBookSelected),
                                        title = stringResource(R.string.noBookSelected),
                                        subtitle = stringResource(R.string.noBookSelectedSubtitle),
                                        icon = androidx.compose.material.icons.Icons.Filled.Info,
                                        ctaText = stringResource(R.string.browseLibrary),
                                        onCta = onNavigateToLibrary,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }

                        nextBookAutoplayState?.let { autoplayState ->
                            NextBookCountdownCard(
                                book = autoplayState.nextBook,
                                secondsLeft = autoplayState.secondsLeft,
                                totalSeconds = autoplayState.totalSeconds,
                                onContinue = viewModel::continueSeriesNow,
                                onDismiss = viewModel::dismissSeriesAutoplay,
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .hazeEffect(state = overlayHazeState),
                            )
                        }
                    }
                    // Outside the inset Box so the scrim also covers the system bar areas.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showStatsOverlay,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        StatsOverlay(
                            stats = playerStats,
                            onDismiss = { showStatsOverlay = false },
                        )
                    }
                }
            }
        },
        supportingPane = {
            AnimatedPane(modifier = Modifier) {
                // Show chapter pane only when we have chapters
                if (uiState is PlayerState.Active) {
                    val state = uiState as PlayerState.Active
                    PlayerChapterPane(
                        chapters = state.chapters,
                        currentChapterIndex = state.currentChapterIndex,
                        normalizeEnabled = normalizeEnabled,
                        onChapterClick = { chapterIndex ->
                            // Start playback immediately (skipToChapter now includes play())
                            viewModel.dispatch(PlayerIntent.SelectChapter(chapterIndex))
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
        modifier = modifier.background(MaterialTheme.colorScheme.background),
    )
}

@Composable
private fun NextBookCountdownCard(
    book: com.jabook.app.jabook.compose.domain.model.Book,
    secondsLeft: Int,
    totalSeconds: Int,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    MaterialTheme.colorScheme.surface.copy(
                        alpha = GlassmorphismTokens.PLAYER_CONTROLS_TINT_ALPHA,
                    ),
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = SurfaceElevationTokens.Level2),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(LocalContext.current)
                        .data(
                            com.jabook.app.jabook.compose.core.util
                                .rememberCoverModel(book),
                        ).size(
                            44 *
                                LocalContext.current.resources.displayMetrics.density
                                    .toInt(),
                        ).build(),
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp)),
                placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
                error = ColorPainter(MaterialTheme.colorScheme.surfaceVariant),
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.continueSeriesLabel),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularWavyProgressIndicator(
                    progress = {
                        val total = totalSeconds.coerceAtLeast(1)
                        secondsLeft.coerceIn(0, total) / total.toFloat()
                    },
                    modifier = Modifier.fillMaxSize(),
                    stroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(3.dp),
                    trackStroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(3.dp),
                )
                Text(text = secondsLeft.toString(), style = MaterialTheme.typography.labelSmall)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dismissAction))
            }
            TextButton(onClick = onContinue) {
                Text(stringResource(R.string.playNowAction))
            }
        }
    }
}

@OptIn(
    ExperimentalFoundationApi::class,
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3WindowSizeClassApi::class,
)
@RequiresApi(android.os.Build.VERSION_CODES.S)
@Composable
private fun PlayerContent(
    onControlRowTop: (Float) -> Unit,
    chaptersPaneVisible: Boolean,
    state: PlayerState.Active,
    parseChapterMetadata: suspend (String) -> com.jabook.app.jabook.compose.data.local.parser.AudioMetadata?,
    playbackSpeed: Float,
    reduceMotion: Boolean,
    hazeState: HazeState?,
    isVinylMode: Boolean,
    sleepTimerState: com.jabook.app.jabook.compose.domain.model.SleepTimerState,
    normalizeEnabled: Boolean,
    chapterRepeatMode: ChapterRepeatMode,
    visualizerWaveformData: FloatArray,
    abRepeatState: ABRepeatState = ABRepeatState(),
    onABRepeatClick: () -> Unit = {},
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSwipeDown: () -> Unit = {},
    hasNextChapter: Boolean,
    hasPreviousChapter: Boolean,
    onSeek: (Long) -> Unit,
    onScrubbingMode: (Boolean) -> Unit,
    onSeekForward: () -> Unit,
    onSeekBackward: () -> Unit,
    onSelectChapter: (Int, Long) -> Unit,
    onChapterClick: () -> Unit,
    onSpeedClick: () -> Unit,
    onHoldToBoostStart: () -> Unit,
    onHoldToBoostEnd: () -> Unit,
    onAudioSettingsClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onChapterRepeatClick: () -> Unit,
    onStatsClick: () -> Unit,
    onBookmarksClick: () -> Unit,
    onAddBookmarkAtPosition: (Int, Long, (com.jabook.app.jabook.compose.domain.model.BookmarkItem?) -> Unit) -> Unit,
    onUpdateBookmark: (String, String?, String?) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    hasRecordAudioPermission: Boolean,
    onRequestRecordAudioPermission: () -> Unit,
    onInitializeVisualizer: () -> Unit,
    onSetVisualizerEnabled: (Boolean) -> Unit,
    visualizerMode: Int,
    onVisualizerModeCycle: () -> Unit,
    onBookmarkNoteSheetVisibilityChanged: (Boolean) -> Unit = {},
    snackbarHostState: androidx.compose.material3.SnackbarHostState,
    currentPositionMs: () -> Long = { 0L },
    hasLyrics: Boolean = false,
    showingLyrics: Boolean = false,
    onToggleLyrics: () -> Unit = {},
    modifier: Modifier = Modifier,
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope? = null,
) {
    val currentOnHoldToBoostStart by rememberUpdatedState(onHoldToBoostStart)
    val currentOnHoldToBoostEnd by rememberUpdatedState(onHoldToBoostEnd)
    val currentOnInitializeVisualizer by rememberUpdatedState(onInitializeVisualizer)
    val currentOnSetVisualizerEnabled by rememberUpdatedState(onSetVisualizerEnabled)
    // Get window size class for adaptive sizing
    val context = LocalContext.current
    val windowSizeClass = LocalWindowSizeClass.current

    // Adaptive sizes for compact screens (phones)
    val isCompact =
        windowSizeClass == null ||
            windowSizeClass.widthSizeClass == androidx.compose.material3.windowsizeclass.WindowWidthSizeClass.Compact
    val playPauseButtonSize = if (isCompact) 72.dp else 80.dp
    val skipButtonSize = if (isCompact) 56.dp else 64.dp
    val seekButtonSize = if (isCompact) 48.dp else 56.dp
    val playPauseIconSize = if (isCompact) 40.dp else 48.dp
    val skipIconSize = if (isCompact) 40.dp else 48.dp
    val seekIconSize = if (isCompact) 32.dp else 40.dp
    val playPauseButtonScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.94f,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        label = "play_pause_button_scale",
    )
    val playPauseIconScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.92f,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        label = "play_pause_icon_scale",
    )
    // Optimized cover size: 70% for compact (phone optimization), 88% for larger screens
    val coverWidth = if (isCompact) 0.70f else 0.88f
    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    // Increased spacing for better ergonomics
    val itemSpacing = if (isCompact) 16.dp else AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)
    // Spacing for compact screens between specific elements
    val smallItemSpacing = if (isCompact) 8.dp else 12.dp
    val playbackSpeedLabel =
        remember(playbackSpeed) {
            formatPlaybackSpeedLabel(playbackSpeed)
        }
    val speedButtonInteractionSource = remember { MutableInteractionSource() }
    val speedButtonPressed by speedButtonInteractionSource.collectIsPressedAsState()
    var holdToBoostActivated by remember { mutableStateOf(false) }
    var suppressNextSpeedClick by remember { mutableStateOf(false) }

    LaunchedEffect(speedButtonPressed) {
        if (speedButtonPressed) {
            delay(HOLD_TO_BOOST_ACTIVATION_DELAY_MS)
            if (speedButtonPressed && !holdToBoostActivated) {
                holdToBoostActivated = true
                suppressNextSpeedClick = true
                currentOnHoldToBoostStart()
            }
        } else if (holdToBoostActivated) {
            holdToBoostActivated = false
            currentOnHoldToBoostEnd()
        }
    }
    // Large spacing for major sections
    val largeItemSpacing = if (isCompact) 24.dp else 32.dp

    // Get author from audio metadata if available
    var authorFromMetadata by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.currentChapter?.fileUrl) {
        authorFromMetadata = null
        val fileUrl = state.currentChapter?.fileUrl
        if (!fileUrl.isNullOrBlank()) {
            val metadata =
                withContext(Dispatchers.IO) {
                    if (File(fileUrl).exists()) parseChapterMetadata(fileUrl) else null
                }
            authorFromMetadata = metadata?.artist?.takeIf { it.isNotBlank() }
        }
    }

    val displayAuthor = authorFromMetadata ?: state.book.author

    // Lyrics state hoisted to PlayerScreen; fallback to state.lyrics when not provided (default false).
    val effectiveHasLyrics = hasLyrics || !state.lyrics.isNullOrEmpty()
    val effectiveShowingLyrics = showingLyrics
    val seekScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    var showBookmarkNoteSheet by rememberSaveable { mutableStateOf(false) }
    var showBookmarkMomentStamp by rememberSaveable { mutableStateOf(false) }
    var pendingBookmarkId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingBookmarkNote by rememberSaveable { mutableStateOf("") }
    var pendingBookmarkAudioPath by rememberSaveable { mutableStateOf<String?>(null) }

    // Discard any unsaved pending voice note when the player leaves composition (#40).
    // Recorder/player lifecycle lives in BookmarkNoteSheet.
    DisposableEffect(Unit) {
        onDispose {
            // filesDir stats the data dir (a disk read on Main, 10-40 ms): only when there is a note to discard.
            pendingBookmarkAudioPath?.let { discardBookmarkVoiceNote(context.filesDir, it) }
        }
    }

    LaunchedEffect(showBookmarkNoteSheet) { onBookmarkNoteSheetVisibilityChanged(showBookmarkNoteSheet) }

    var lastChapterBoundaryIndex by remember(state.book.id) { mutableIntStateOf(state.currentChapterIndex) }
    var skipTriggeredHaptic by remember { mutableStateOf(false) }
    LaunchedEffect(state.currentChapterIndex) {
        resolveChapterBoundaryHapticDecision(
            previousChapterIndex = lastChapterBoundaryIndex,
            newChapterIndex = state.currentChapterIndex,
            skipTriggeredHaptic = skipTriggeredHaptic,
        )?.let { decision ->
            if (decision.shouldPerformHaptic) {
                HapticManager.performGesture(hapticFeedback)
            }
            skipTriggeredHaptic = decision.nextSkipTriggeredHaptic
            lastChapterBoundaryIndex = decision.nextLastChapterBoundaryIndex
        }
    }

    // Dynamic Theme Background with Glassmorphism Effect
    // Background is now handled by PremiumPlayerBackground wrapping this content
    val themeColors = state.themeColors
    val motionScheme = LocalJabookMotionScheme.current
    val animatedPrimary by animateColorAsState(
        targetValue = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "playerPalettePrimary",
    )
    val contrastBackground = themeColors?.surfaceColor ?: MaterialTheme.colorScheme.surface
    val adaptiveOnSurface =
        remember(contrastBackground) {
            ContrastPolicy.preferredOnColor(contrastBackground)
        }
    val adaptiveOnSurfaceVariant =
        remember(adaptiveOnSurface) {
            adaptiveOnSurface.copy(alpha = 0.82f)
        }

    // Layout follows the width this pane actually gets (not orientation): two columns from 600dp —
    // foldables, phones in landscape and the tablet main pane beside the persistent chapters pane.
    Box(modifier = modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // Low and wide (phone landscape beside the chapters pane): a single column pushed the
            // controls off screen under a full-height cover, so split it even below 600dp.
            val twoColumn = maxWidth >= 600.dp || (maxHeight < 480.dp && maxWidth >= 440.dp)
            val narrowTwoColumn = twoColumn && maxWidth < 600.dp
            val paneMaxHeight = maxHeight
            // Low windows (phone in landscape): drop the chapter card and book strip so transport stays on screen
            val isShortPane = maxHeight < 480.dp
            val density = LocalDensity.current
            val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            val minBottomPadding = if (isCompact) 56.dp else 96.dp
            // Set once the single column cannot fit even a small cover: spacing tightens so the controls fit.
            // Sticky for this window height, so tightening (which frees space) cannot flip it back and forth.
            var tightColumn by remember(maxHeight) { mutableStateOf(false) }
            val coverItem: @Composable () -> Unit = {
                val imageModifier =
                    if (sharedTransitionScope != null && animatedVisibilityScope != null) {
                        with(sharedTransitionScope) {
                            Modifier.sharedElement(
                                sharedContentState = rememberSharedContentState(key = "cover_${state.book.id}"),
                                animatedVisibilityScope = animatedVisibilityScope,
                            )
                        }
                    } else {
                        Modifier
                    }

                val coverScale by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (state.isPlaying || reduceMotion) 1f else 0.92f,
                    animationSpec =
                        androidx.compose.animation.core.spring(
                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                        ),
                    label = "coverScale",
                )
                PlayerCoverSection(
                    state = state,
                    // Swipe the cover: left/right = chapter, down = close the player (like music apps).
                    imageModifier =
                        imageModifier
                            .playerSwipeGestures(
                                onAction = { action ->
                                    when (action) {
                                        PlayerSwipeAction.NEXT -> onSkipNext()
                                        PlayerSwipeAction.PREVIOUS -> onSkipPrevious()
                                        PlayerSwipeAction.DOWN -> onSwipeDown()
                                        else -> Unit
                                    }
                                },
                                isAllowed = { action ->
                                    when (action) {
                                        PlayerSwipeAction.NEXT -> hasNextChapter
                                        PlayerSwipeAction.PREVIOUS -> hasPreviousChapter
                                        else -> true
                                    }
                                },
                                allowUp = false,
                            ).graphicsLayer {
                                scaleX = coverScale
                                scaleY = coverScale
                            },
                    // Single column: the caller sizes the box to fit, the cover fills it.
                    coverWidth = 1f,
                    showingLyrics = effectiveShowingLyrics,
                    showLyrics = { wantsShow -> if (wantsShow != effectiveShowingLyrics) onToggleLyrics() },
                    isVinylMode = isVinylMode,
                    reduceMotion = reduceMotion,
                    hasLyrics = effectiveHasLyrics,
                    onStatsClick = onStatsClick,
                    onSeek = onSeek,
                    currentPositionMs = currentPositionMs(),
                )
            }
            // Plain composables (not lazy items): the column below measures them to size the cover.
            val controlItems: @Composable () -> Unit = {
                // Book info — title maxLines 2 with ellipsis; full text exposed via semantics for TalkBack.
                // ponytail: TooltipBox on truncated detection via TextLayoutResult.hasVisualOverflow/isLineEllipsized — add when overflow heuristic needed; contentDescription already covers a11y.
                run {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                        // ponytail: TooltipBox on truncated title (writing/page.md)
                        PlayerTruncatedTitle(
                            text = state.book.title,
                            style =
                                when {
                                    isShortPane -> MaterialTheme.typography.titleLarge // low window: leave room for the controls
                                    isCompact -> MaterialTheme.typography.headlineSmall
                                    else -> MaterialTheme.typography.headlineMedium
                                }.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                            color = adaptiveOnSurface,
                            textAlign = TextAlign.Start,
                        )
                        if (displayAuthor.isNotBlank() && displayAuthor != state.book.title) {
                            Text(
                                text = displayAuthor,
                                style = MaterialTheme.typography.bodyMedium,
                                color = adaptiveOnSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = displayAuthor },
                            )
                        }
                        // Current chapter card: opens the chapter list.
                        state.currentChapter?.takeIf { !isShortPane }?.let { chapter ->
                            androidx.compose.material3.Surface(
                                onClick = onChapterClick,
                                shape = RoundedCornerShape(16.dp),
                                color = adaptiveOnSurface.copy(alpha = 0.08f),
                                contentColor = adaptiveOnSurface,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            top = 12.dp,
                                        ).heightIn(min = 44.dp)
                                        .snowy("player_chapter", 16.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text =
                                            com.jabook.app.jabook.compose.core.util.ChapterUtils.formatChapterName(
                                                chapter,
                                                state.currentChapterIndex,
                                                stringResource(R.string.chapter_prefix),
                                                normalizeEnabled,
                                            ),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${state.currentChapterIndex + 1} / ${state.chapters.size}",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                        color = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )
                                    if (!chaptersPaneVisible) {
                                        Icon(
                                            imageVector = androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = adaptiveOnSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Progress section
                run {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = if (isCompact) 4.dp else 0.dp),
                    ) {
                        val seekState =
                            rememberPlayerSeekState(state = state, abRepeatState = abRepeatState, currentPositionMs = currentPositionMs())
                        val playbackPositionLabel = stringResource(R.string.playbackPositionLabel)
                        val seekBackwardActionLabel =
                            stringResource(R.string.seekBackwardDescription, state.rewindInterval)
                        val seekForwardActionLabel =
                            stringResource(R.string.seekForwardDescription, state.forwardInterval)
                        val addBookmarkActionLabel = stringResource(R.string.addBookmark)
                        val addBookmarkAtProgress: (Float) -> Unit = { pressedProgress ->
                            if (seekState.timeline.totalDurationMs > 0) {
                                HapticManager.performTap(hapticFeedback)
                                onAddBookmarkAtPosition(
                                    state.currentChapterIndex,
                                    seekState.chapterPositionAt(pressedProgress),
                                ) { createdBookmark ->
                                    if (createdBookmark != null) {
                                        showBookmarkMomentStamp = true
                                        seekScope.launch {
                                            delay(700L)
                                            showBookmarkMomentStamp = false
                                        }
                                        // No "added — Undo" snackbar: the note sheet confirms the add, and the
                                        // snackbar sat on top of the sheet right under Save, so Save hit Undo
                                        // and deleted the new bookmark. Remove it from the bookmarks list instead.
                                        pendingBookmarkId = createdBookmark.id
                                        pendingBookmarkNote = createdBookmark.noteText.orEmpty()
                                        pendingBookmarkAudioPath = createdBookmark.noteAudioPath
                                        showBookmarkNoteSheet = true
                                    }
                                }
                            }
                        }

                        WavySeekBar(
                            value = seekState.displayedProgress.value,
                            onValueChange = { newProgress ->
                                seekState.onSliderValueChange(newProgress, hapticFeedback)
                            },
                            onValueChangeFinished = {
                                HapticManager.performTap(hapticFeedback)
                                seekState.onSliderValueChangeFinished(onSeek, onSelectChapter)
                            },
                            onLongPress = addBookmarkAtProgress,
                            onScrubbingChange = onScrubbingMode,
                            isPlaying = state.isPlaying,
                            reduceMotion = reduceMotion,
                            bookmarkMarkersFractions = seekState.bookmarkMarkersFractions.value,
                            abRepeatRange = seekState.abRepeatFractions.value,
                            activeColor = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
                            trackColor = adaptiveOnSurface.copy(alpha = 0.22f),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .semantics {
                                        contentDescription = playbackPositionLabel
                                        // ponytail: hide live time from TalkBack — announcement only on drag via progressBarRangeInfo
                                        progressBarRangeInfo = ProgressBarRangeInfo(seekState.displayedProgress.value, 0f..1f)
                                        setProgress { targetProgress ->
                                            if (seekState.timeline.totalDurationMs <= 0) return@setProgress false
                                            onSeek(seekState.chapterPositionAt(targetProgress))
                                            true
                                        }
                                        customActions =
                                            listOf(
                                                CustomAccessibilityAction(
                                                    label = seekBackwardActionLabel,
                                                ) {
                                                    onSeekBackward()
                                                    true
                                                },
                                                CustomAccessibilityAction(
                                                    label = seekForwardActionLabel,
                                                ) {
                                                    onSeekForward()
                                                    true
                                                },
                                                CustomAccessibilityAction(
                                                    label = addBookmarkActionLabel,
                                                ) {
                                                    addBookmarkAtProgress(seekState.displayedProgress.value)
                                                    true
                                                },
                                            )
                                    },
                        )

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showBookmarkMomentStamp,
                            enter = fadeIn() + scaleIn(initialScale = 0.6f),
                            exit = fadeOut() + scaleOut(targetScale = 1.3f),
                            modifier =
                                Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(top = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bookmark,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }

                        // Time labels (tabular figures so digits don't jump): chapter elapsed | chapter remaining
                        val elapsedFormatted = formatDuration(seekState.currentGlobalPositionMs)
                        val totalFormatted =
                            "-" +
                                formatDuration(
                                    (seekState.timeline.totalDurationMs - seekState.currentGlobalPositionMs).coerceAtLeast(0L),
                                )
                        Row(
                            modifier = Modifier.fillMaxWidth().semantics { hideFromAccessibility() },
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = elapsedFormatted,
                                style =
                                    (if (isCompact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall)
                                        .copy(fontFeatureSettings = "tnum"),
                                color = adaptiveOnSurfaceVariant,
                            )

                            Text(
                                text = totalFormatted,
                                style =
                                    (if (isCompact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall)
                                        .copy(fontFeatureSettings = "tnum"),
                                color = adaptiveOnSurfaceVariant,
                            )
                        }

                        // Whole-book progress: the waveform covers only the current chapter.
                        val book = seekState.bookTimeline
                        if (book.totalDurationMs > 0L && !isShortPane) {
                            val bookFraction = (book.globalPositionMs.toFloat() / book.totalDurationMs).coerceIn(0f, 1f)
                            val remainingMs = (book.totalDurationMs - book.globalPositionMs).coerceAtLeast(0L)
                            val speed = state.playbackSpeed
                            val realRemainingMs = if (speed > 0f) (remainingMs / speed).toLong() else remainingMs
                            BookSegmentsBar(
                                chapterDurationsMs = state.chapters.map { it.duration.inWholeMilliseconds },
                                currentChapterIndex = state.currentChapterIndex,
                                chapterFraction = seekState.displayedProgress.value,
                                color = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
                                trackColor = adaptiveOnSurface.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.timeRemaining,
                                            UiFormatters.formatDurationCompact(
                                                realRemainingMs,
                                                androidx.compose.ui.platform.LocalContext.current.resources,
                                            ),
                                        ),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = adaptiveOnSurfaceVariant,
                                )
                                Text(
                                    text = "${(bookFraction * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = adaptiveOnSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Audio visualizer on wider screens once enabled (the enable entry lives in the overflow menu)
                if (!isCompact && hasRecordAudioPermission) {
                    run {
                        PlayerVisualizerSection(
                            hasRecordAudioPermission = hasRecordAudioPermission,
                            isPlaying = state.isPlaying,
                            visualizerMode = visualizerMode,
                            waveformData = visualizerWaveformData,
                            themeColors = state.themeColors,
                            onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                            onInitializeVisualizer = onInitializeVisualizer,
                            onSetVisualizerEnabled = onSetVisualizerEnabled,
                        )
                    }
                }

                // Spacer before playback controls
                run {
                    Spacer(
                        modifier =
                            Modifier.height(
                                if (isShortPane || tightColumn) {
                                    0.dp
                                } else if (isCompact) {
                                    12.dp
                                } else {
                                    16.dp
                                },
                            ),
                    )
                }

                // Playback controls
                run {
                    PlayerPlaybackButtons(
                        isPlaying = state.isPlaying,
                        rewindInterval = state.rewindInterval,
                        forwardInterval = state.forwardInterval,
                        onPlayPause = onPlayPause,
                        onSkipNext = onSkipNext,
                        onSkipPrevious = onSkipPrevious,
                        hasNextChapter = hasNextChapter,
                        hasPreviousChapter = hasPreviousChapter,
                        onSeekForward = onSeekForward,
                        onSeekBackward = onSeekBackward,
                        isCompact = isCompact,
                        playPauseButtonScale = playPauseButtonScale,
                        playPauseIconScale = playPauseIconScale,
                        primaryColor = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
                        onPrimaryColor = themeColors?.onPrimaryColor ?: MaterialTheme.colorScheme.onPrimary,
                        contentColor = adaptiveOnSurface,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { onControlRowTop(it.boundsInWindow().top) }
                                .padding(vertical = if (isCompact) smallItemSpacing else 0.dp),
                    )
                }

                // Spacer before control buttons
                run {
                    Spacer(
                        modifier =
                            Modifier.height(
                                if (isShortPane || tightColumn) {
                                    0.dp
                                } else if (isCompact) {
                                    12.dp
                                } else {
                                    16.dp
                                },
                            ),
                    )
                }

                // Control Buttons — Level 2: Speed | Sleep Timer | Chapters | Bookmarks
                run {
                    PlayerControlRow(
                        isCompact = isCompact,
                        playbackSpeedLabel = playbackSpeedLabel,
                        sleepTimerState = sleepTimerState,
                        bookmarkCount = state.bookmarks.size,
                        speedButtonInteractionSource = speedButtonInteractionSource,
                        onSpeedButtonClick = {
                            if (suppressNextSpeedClick) {
                                suppressNextSpeedClick = false
                            } else {
                                onSpeedClick()
                            }
                        },
                        onSleepTimerClick = onSleepTimerClick,
                        onChaptersClick = onChapterClick,
                        showChapters = !chaptersPaneVisible,
                        showLabels = !isShortPane,
                        onBookmarksClick = onBookmarksClick,
                        contentColor = adaptiveOnSurface,
                        activeColor = themeColors?.primaryColor ?: MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (twoColumn) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = contentPadding),
                    horizontalArrangement = Arrangement.spacedBy(if (narrowTwoColumn) 16.dp else 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Narrow split: the controls row needs the wider share.
                    Box(
                        modifier = Modifier.weight(if (narrowTwoColumn) 0.4f else 1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(modifier = Modifier.widthIn(max = paneMaxHeight * 0.8f)) { coverItem() }
                    }
                    androidx.compose.foundation.lazy.LazyColumn(
                        modifier = Modifier.weight(if (narrowTwoColumn) 0.6f else 1f).fillMaxHeight(),
                        contentPadding =
                            androidx.compose.foundation.layout
                                .PaddingValues(top = 8.dp, bottom = navBarBottomDp + 16.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(if (isShortPane) 4.dp else itemSpacing)) {
                                controlItems()
                            }
                        }
                    }
                }
            } else {
                // The cover takes what the controls leave: a fixed share of the width pushed the bottom row off
                // shorter or denser screens (Samsung S23 FE, large font or display size). The controls are measured
                // once and the cover's side becomes min(70% of the width, the height left); only when even a small
                // cover does not fit does the column scroll.
                val topPadding = if (isCompact) 0.dp else 8.dp
                val bottomPadding = if (tightColumn) navBarBottomDp + 12.dp else maxOf(minBottomPadding, navBarBottomDp + 16.dp)
                val columnSpacing = if (tightColumn) 8.dp else itemSpacing
                var controlsHeight by remember { mutableStateOf(0.dp) }
                val widthShare = (maxWidth - contentPadding * 2) * coverWidth
                val heightLeft = paneMaxHeight - topPadding - bottomPadding - controlsHeight - columnSpacing
                if (!tightColumn && controlsHeight > 0.dp && heightLeft < MIN_PLAYER_COVER * TIGHT_COVER_FACTOR) tightColumn = true
                val coverSide =
                    if (controlsHeight == 0.dp) widthShare else minOf(widthShare, heightLeft).coerceAtLeast(MIN_PLAYER_COVER)
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        androidx.compose.foundation.layout.PaddingValues(
                            start = contentPadding,
                            end = contentPadding,
                            top = topPadding,
                            bottom = bottomPadding,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(columnSpacing),
                ) {
                    item { Box(Modifier.width(coverSide)) { coverItem() } }
                    item {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(columnSpacing),
                            modifier =
                                Modifier.onSizeChanged { size ->
                                    controlsHeight = with(density) { size.height.toDp() }
                                },
                        ) { controlItems() }
                    }
                }
            }
        }
    }

    if (showBookmarkNoteSheet && pendingBookmarkId != null) {
        pendingBookmarkId?.let { bookmarkId ->
            BookmarkNoteSheet(
                bookmarkId = bookmarkId,
                note = pendingBookmarkNote,
                onNoteChange = { pendingBookmarkNote = it },
                audioPath = pendingBookmarkAudioPath,
                onAudioPathChange = { pendingBookmarkAudioPath = it },
                hasRecordAudioPermission = hasRecordAudioPermission,
                onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                onSave = { noteText, noteAudioPath ->
                    onUpdateBookmark(bookmarkId, noteText, noteAudioPath)
                    showBookmarkNoteSheet = false
                    pendingBookmarkId = null
                    pendingBookmarkNote = ""
                    pendingBookmarkAudioPath = null
                },
                onDismiss = {
                    showBookmarkNoteSheet = false
                    pendingBookmarkId = null
                    pendingBookmarkNote = ""
                    discardBookmarkVoiceNote(context.filesDir, pendingBookmarkAudioPath)
                    pendingBookmarkAudioPath = null
                },
                onError = { message ->
                    seekScope.launch { snackbarHostState.showSnackbar(message) }
                },
            )
        }
    }
}

@Composable
private fun PlayerLoadingSkeleton(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val loadingPlayerLabel = stringResource(R.string.loading_player)
    val shimmerShift =
        if (reduceMotion) {
            0f
        } else {
            val transition = rememberInfiniteTransition(label = "player_loading_skeleton")
            val shift by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1100, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "player_loading_shimmer_shift",
            )
            shift
        }
    val shimmerBrush =
        Brush.linearGradient(
            colors =
                listOf(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ),
            start =
                androidx.compose.ui.geometry
                    .Offset(x = -600f + 1200f * shimmerShift, y = 0f),
            end =
                androidx.compose.ui.geometry
                    .Offset(x = 0f + 1200f * shimmerShift, y = 600f),
        )

    Column(
        modifier =
            modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .semantics {
                    contentDescription = loadingPlayerLabel
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(shimmerBrush),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(0.64f)
                    .height(22.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(shimmerBrush),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(0.46f)
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(shimmerBrush),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(0.92f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(shimmerBrush),
        )
        Row(
            modifier = Modifier.fillMaxWidth(0.92f),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(width = 48.dp, height = 14.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(shimmerBrush),
            )
            Box(
                modifier =
                    Modifier
                        .size(width = 48.dp, height = 14.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(shimmerBrush),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(shimmerBrush),
            )
            Box(
                modifier =
                    Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .background(shimmerBrush),
            )
            Box(
                modifier =
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(shimmerBrush),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerTruncatedTitle(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
) {
    var truncated by remember(text) { mutableStateOf(false) }
    val state = rememberTooltipState()
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), tooltip = {
        PlainTooltip { Text(text) }
    }, state = state) {
        Text(
            text = text,
            style = style,
            color = color,
            textAlign = textAlign,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { truncated = it.hasVisualOverflow },
            modifier = modifier.semantics { contentDescription = text },
        )
    }
}

/** Below this the cover stops shrinking and the player column scrolls instead. */
private val MIN_PLAYER_COVER = 140.dp

/** A cover smaller than this many minimum sizes switches the column to tight spacing. */
private const val TIGHT_COVER_FACTOR = 1.6f
