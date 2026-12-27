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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.jabook.app.jabook.compose.feature.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.jabook.app.jabook.BuildConfig
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.processors.SpeedDialPolicy
import com.jabook.app.jabook.compose.core.navigation.NavigationClickGuard
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.data.indexing.IndexingProgress
import com.jabook.app.jabook.compose.data.model.AppTheme
import com.jabook.app.jabook.compose.data.model.ScanProgress
import com.jabook.app.jabook.compose.data.network.MirrorHealth
import com.jabook.app.jabook.compose.data.permissions.PersistedTreeUriPermissionGuard
import com.jabook.app.jabook.compose.data.preferences.SkipSilenceMode
import com.jabook.app.jabook.compose.data.preferences.autoSleepMinutes
import com.jabook.app.jabook.compose.data.torrent.LocalNetworkAccess
import com.jabook.app.jabook.compose.designsystem.component.ConfirmDialog
import com.jabook.app.jabook.compose.designsystem.component.WavySlider
import com.jabook.app.jabook.compose.feature.festive.snowy
import com.jabook.app.jabook.compose.feature.indexing.ForumSelection
import com.jabook.app.jabook.compose.feature.library.ListeningHeatmap
import com.jabook.app.jabook.compose.feature.library.shareYearRecap
import com.jabook.app.jabook.compose.feature.torrent.details
import com.jabook.app.jabook.compose.feature.torrent.title
import com.jabook.app.jabook.crash.CrashDiagnostics
import kotlinx.coroutines.launch
import java.util.Locale

private object GitHubUrls {
    public const val REPOSITORY = "https://github.com/Gosayram/jabook"
    public const val LICENSE = "$REPOSITORY/blob/main/LICENSE"
    public const val CHANGELOG = "$REPOSITORY/blob/main/CHANGELOG.md"
    public const val TELEGRAM_CHANNEL = "https://t.me/jabook_audiobook"

    public fun releaseTag(version: String): String {
        val cleanVersion = version.replace("-dev", "").replace("-beta", "").replace("-prod", "")
        return "$REPOSITORY/releases/tag/$cleanVersion"
    }
}

/**
 * Settings screen for app configuration.
 *
 * M3-compliant section order:
 * 1. Profile
 * 2. Account
 * 3. Appearance (theme, colors, language, font, player cover)
 * 4. Playback (speed, auto-play, seek, resume rewind, crossfade, skip silence)
 * 5. Audio Processing (equalizer)
 * 6. Library (scan, folders, statistics)
 * 7. Downloads
 * 8. Data Management (backup, cache, indexing)
 * 9. Network (mirrors)
 * 10. About
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
public fun SettingsScreen(
    onNavigateToAuth: () -> Unit,
    onNavigateToDebug: () -> Unit = {},
    onNavigateToPrivacyPolicy: () -> Unit = {},
    onNavigateToScanSettings: () -> Unit = {},
    onNavigateToAudioSettings: () -> Unit = {},
    onNavigateToDownloads: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    indexingViewModel: com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val persistedTreePermissionGuard =
        remember(context) {
            PersistedTreeUriPermissionGuard(
                takePermission = { uri ->
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                },
                releasePermission = {},
                isPermissionPersisted = { uri ->
                    context.contentResolver.persistedUriPermissions.any {
                        it.uri == uri && it.isReadPermission && it.isWritePermission
                    }
                },
            )
        }
    val notificationPermissionLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            contract =
                androidx.activity.result.contract.ActivityResultContracts
                    .RequestPermission(),
        ) { isGranted ->
            if (!isGranted) {
                android.widget.Toast
                    .makeText(
                        context,
                        context.getString(R.string.notificationPermissionDeniedToast),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
            }
        }
    val withAudioReadAccess = rememberWithAudioReadAccess()
    val windowSizeClass = LocalWindowSizeClass.current
    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)
    val smallSpacing = AdaptiveUtils.getSmallSpacingOrDefault(windowSizeClass)

    val userPreferences by viewModel.userPreferences.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val weeklyRecap by viewModel.weeklyRecapState.collectAsStateWithLifecycle()
    val yearRecap by viewModel.yearRecapState.collectAsStateWithLifecycle()
    val dailyListeningMinutes by viewModel.dailyListeningMinutes.collectAsStateWithLifecycle()
    var showStatsExpanded by rememberSaveable { mutableStateOf(false) }
    // Categories start folded so the screen reads as a short list; the open ones survive rotation.
    var expandedSections by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val navigationClickGuard = remember { NavigationClickGuard() }
    val safeNavigateToAuth = dropUnlessResumed { navigationClickGuard.run(onNavigateToAuth) }
    val safeNavigateToDebug = dropUnlessResumed { navigationClickGuard.run(onNavigateToDebug) }
    val safeNavigateToScanSettings = dropUnlessResumed { navigationClickGuard.run(onNavigateToScanSettings) }
    val safeNavigateToPrivacyPolicy = dropUnlessResumed { navigationClickGuard.run(onNavigateToPrivacyPolicy) }
    val safeNavigateToAudioSettings = dropUnlessResumed { navigationClickGuard.run(onNavigateToAudioSettings) }
    val safeNavigateToDownloads = dropUnlessResumed { navigationClickGuard.run(onNavigateToDownloads) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            com.jabook.app.jabook.compose.feature.festive.FestiveTopBar {
                TopAppBar(
                    windowInsets =
                        com.jabook.app.jabook.compose.feature.festive.festiveTopBarInsets(
                            androidx.compose.material3.TopAppBarDefaults.windowInsets,
                        ),
                    title = { Text(stringResource(R.string.navSettingsText)) },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        modifier = modifier,
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .verticalScroll(rememberScrollState()),
        ) {
            // ─── 1. Profile ────────────────────────────────────────────────
            ProfileHeader(
                authStatus = viewModel.authStatus.collectAsStateWithLifecycle().value,
                onSignIn = { safeNavigateToAuth() },
                contentPadding = contentPadding,
            )

            HorizontalDivider()

            // Own restart scope: download ticks (every second) recompose only this row, not the whole screen.
            ActiveDownloadsRow(viewModel = viewModel, onClick = { safeNavigateToDownloads() })

            // ─── 2. Account ────────────────────────────────────────────────
            // Guests already get "Sign in" on the profile card; the section only adds logout.
            val authStatus by viewModel.authStatus.collectAsStateWithLifecycle()
            (authStatus as? com.jabook.app.jabook.compose.domain.model.AuthStatus.Authenticated)?.let { status ->
                SettingsSection(
                    title = stringResource(R.string.account),
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                )
                SettingsItem(
                    title = stringResource(R.string.loggedInAs, status.username),
                    subtitle = stringResource(R.string.tapToLogout),
                    onClick = { viewModel.logout() },
                )
                HorizontalDivider()
            }

            // ─── 3. Appearance ─────────────────────────────────────────────
            val protoSettings by viewModel.protoSettings.collectAsStateWithLifecycle()

            CollapsibleSettingsSection(
                title = stringResource(R.string.appearance),
                icon = Icons.Filled.Palette,
                summary = stringResource(R.string.settingsSummaryAppearance),
                expanded = "appearance" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("appearance") },
                contentPadding = contentPadding,
            ) {
                // Language (consolidated from General + Appearance)
                // Show the language actually on screen: with no per-app locale the UI follows the system,
                // while the stored default ("ru") made the picker claim Russian over an English UI.
                val shownLanguage =
                    androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                        .language
                        .let { if (it == "ru") "ru" else "en" }
                var selectedLang by remember(shownLanguage) { mutableStateOf(shownLanguage) }
                StackedSegmentedControl(
                    label = stringResource(R.string.settingsLanguage),
                    options = listOf("Русский" to "ru", "English" to "en"),
                    selectedValue = selectedLang,
                    onSelect = { value: String ->
                        selectedLang = value
                        viewModel.updateLanguage(value)
                    },
                    contentPadding = contentPadding,
                )

                SettingsItemWithContent(
                    title = stringResource(R.string.themeTitle),
                    subtitle = stringResource(R.string.chooseAppTheme),
                ) {
                    ThemeSelector(
                        selectedTheme = userPreferences?.theme ?: AppTheme.SYSTEM,
                        onThemeSelected = { theme -> viewModel.updateTheme(theme) },
                    )
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.dynamicColorsTitle),
                        subtitle = stringResource(R.string.dynamicColorsDescription),
                        checked = protoSettings.useDynamicColors,
                        onCheckedChange = viewModel::updateDynamicColors,
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                // The accent is only a fallback: hidden while Material You colors are in use.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !protoSettings.useDynamicColors) {
                    SettingsItemWithContent(
                        title = stringResource(R.string.accentColorTitle),
                        subtitle = stringResource(R.string.accentColorDescription),
                    ) {
                        AccentSwatchSelector(
                            selectedIndex = protoSettings.accentSwatchIndex,
                            onSwatchSelected = { viewModel.updateAccentSwatchIndex(it) },
                        )
                    }
                }

                FestiveSettingsSection(
                    viewModel = hiltViewModel(),
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsItemWithContent(
                    title = stringResource(R.string.fontTitle),
                    subtitle = stringResource(R.string.chooseFontFamily),
                ) {
                    FontSelector(
                        selectedFont = userPreferences?.font ?: com.jabook.app.jabook.compose.data.model.AppFont.DEFAULT,
                        onFontSelected = { font -> viewModel.updateFont(font) },
                    )
                }

                // Player cover mode (moved from Device and Layout)
                SettingsItemWithContent(
                    title = stringResource(R.string.playerCoverModeTitle),
                    subtitle = stringResource(R.string.playerCoverModeDescription),
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            0 to R.string.coverModeCard,
                            1 to R.string.coverModeVinyl,
                        ).forEachIndexed { index, (mode, labelRes) ->
                            SegmentedButton(
                                selected = protoSettings.playerCoverMode == mode,
                                onClick = { viewModel.updatePlayerCoverMode(mode) },
                                label = {
                                    Text(
                                        stringResource(labelRes),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                            )
                        }
                    }
                }

                // Layout mode override (adaptive / compact / expanded)
                SettingsItemWithContent(
                    title = stringResource(R.string.layoutModeTitle),
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            AdaptiveUtils.LAYOUT_MODE_ADAPTIVE to R.string.layoutModeAdaptive,
                            AdaptiveUtils.LAYOUT_MODE_COMPACT to R.string.layoutModeCompact,
                            AdaptiveUtils.LAYOUT_MODE_EXPANDED to R.string.layoutModeExpanded,
                        ).forEachIndexed { index, (mode, labelRes) ->
                            SegmentedButton(
                                selected = protoSettings.layoutMode == mode,
                                onClick = { viewModel.updateLayoutMode(mode) },
                                label = {
                                    Text(
                                        stringResource(labelRes),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = 3),
                            )
                        }
                    }
                }
            }

            // ─── 4. Playback ───────────────────────────────────────────────
            CollapsibleSettingsSection(
                title = stringResource(R.string.playback),
                icon = Icons.Filled.PlayCircle,
                summary = stringResource(R.string.settingsSummaryPlayback),
                expanded = "playback" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("playback") },
                contentPadding = contentPadding,
            ) {
                SettingsSwitchItem(
                    title = stringResource(R.string.autoplayNextChapter),
                    subtitle = stringResource(R.string.automaticallyPlayNextChapterWhenCurrentEnds),
                    checked = userPreferences?.autoPlayNext ?: true,
                    onCheckedChange = viewModel::updateAutoPlayNext,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSliderItem(
                    title = stringResource(R.string.playbackSpeed),
                    sliderValue = userPreferences?.playbackSpeed ?: 1.0f,
                    onValueChange = { viewModel.updatePlaybackSpeed(it) },
                    valueRange = SpeedDialPolicy.MIN_SPEED..SpeedDialPolicy.MAX_SPEED,
                    steps = SpeedDialPolicy.TOTAL_STEPS - 2, // the slider does not count the two ends
                    valueFormatter = UiFormatters::formatSpeedDisplay,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                com.jabook.app.jabook.compose.feature.player.SpeedPresetsRow(
                    currentSpeed = userPreferences?.playbackSpeed ?: 1.0f,
                    onPresetClick = { viewModel.updatePlaybackSpeed(it) },
                    modifier = Modifier.padding(horizontal = contentPadding, vertical = smallSpacing),
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.pitchCorrection),
                    subtitle = stringResource(R.string.pitchCorrectionDesc),
                    checked = userPreferences?.pitchCorrectionEnabled ?: true,
                    onCheckedChange = { viewModel.updatePitchCorrection(it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSliderItem(
                    title = stringResource(R.string.rewindDurationTitle),
                    sliderValue = protoSettings.rewindDurationSeconds.toFloat(),
                    onValueChange = { viewModel.updateAudioSettings(rewindSeconds = it.toInt()) },
                    valueRange = 5f..60f,
                    steps = 10,
                    valueFormatter = { context.getString(R.string.secondsSuffix, it.toInt()) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSliderItem(
                    title = stringResource(R.string.forwardDurationTitle),
                    sliderValue = protoSettings.forwardDurationSeconds.toFloat(),
                    onValueChange = { viewModel.updateAudioSettings(forwardSeconds = it.toInt()) },
                    valueRange = 5f..120f,
                    steps = 22,
                    valueFormatter = { context.getString(R.string.secondsSuffix, it.toInt()) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Resume rewind (inlined from AudioSettingsScreen)
                SettingsItemWithContent(
                    title = stringResource(R.string.resume_rewind_title),
                    subtitle = stringResource(R.string.resume_rewind_desc),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected =
                                protoSettings.resumeRewindMode == com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.SMART,
                            onClick = {
                                viewModel.updateAudioSettings(
                                    resumeRewindMode = com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.SMART,
                                )
                            },
                            label = { Text(stringResource(R.string.resume_rewind_mode_smart)) },
                            modifier =
                                Modifier.semantics {
                                    role = Role.Checkbox
                                    selected =
                                        protoSettings.resumeRewindMode ==
                                        com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.SMART
                                },
                        )
                        FilterChip(
                            selected =
                                protoSettings.resumeRewindMode == com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.FIXED,
                            onClick = {
                                viewModel.updateAudioSettings(
                                    resumeRewindMode = com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.FIXED,
                                )
                            },
                            label = { Text(stringResource(R.string.resume_rewind_mode_fixed)) },
                            modifier =
                                Modifier.semantics {
                                    role = Role.Checkbox
                                    selected =
                                        protoSettings.resumeRewindMode ==
                                        com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.FIXED
                                },
                        )
                    }
                }

                if (protoSettings.resumeRewindMode == com.jabook.app.jabook.compose.data.preferences.ResumeRewindMode.FIXED) {
                    SettingsItemWithContent(
                        title = stringResource(R.string.resume_rewind_fixed_title),
                        subtitle = stringResource(R.string.resume_rewind_fixed_desc),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0, 5, 10, 30).forEach { seconds ->
                                FilterChip(
                                    selected = protoSettings.resumeRewindSeconds == seconds,
                                    onClick = { viewModel.updateAudioSettings(resumeRewindSeconds = seconds) },
                                    label = { Text(stringResource(R.string.resume_rewind_option_seconds, seconds)) },
                                    modifier =
                                        Modifier.semantics {
                                            role = Role.Checkbox
                                            selected =
                                                protoSettings.resumeRewindSeconds == seconds
                                        },
                                )
                            }
                        }
                    }
                } else {
                    SettingsSliderItem(
                        title = stringResource(R.string.resume_rewind_aggressiveness_title),
                        subtitle = stringResource(R.string.resume_rewind_aggressiveness_desc),
                        sliderValue = protoSettings.resumeRewindAggressiveness,
                        onValueChange = { viewModel.updateAudioSettings(resumeRewindAggressiveness = it) },
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        valueFormatter = { String.format(Locale.getDefault(), "%.2fx", it) },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                SettingsSwitchItem(
                    title = stringResource(R.string.sleep_timer_shake_extend_title),
                    subtitle = stringResource(R.string.sleep_timer_shake_extend_desc),
                    checked = protoSettings.sleepTimerShakeExtendEnabled,
                    onCheckedChange = { viewModel.updateAudioSettings(sleepTimerShakeExtendEnabled = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.auto_sleep_timer_title),
                    subtitle = stringResource(R.string.auto_sleep_timer_desc),
                    checked = protoSettings.autoSleepTimerEnabled,
                    onCheckedChange = { viewModel.updateAudioSettings(autoSleepTimerEnabled = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                if (protoSettings.autoSleepTimerEnabled) {
                    SettingsItemWithContent(
                        title = stringResource(R.string.auto_sleep_timer_duration),
                        subtitle = stringResource(R.string.auto_sleep_timer_desc),
                    ) {
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(15, 30, 45, 60, 90).forEach { minutes ->
                                FilterChip(
                                    selected = protoSettings.autoSleepMinutes == minutes,
                                    onClick = { viewModel.updateAudioSettings(autoSleepTimerMinutes = minutes) },
                                    label = {
                                        Text(
                                            pluralStringResource(
                                                R.plurals.durationMinutesFull,
                                                minutes,
                                                minutes,
                                            ),
                                        )
                                    },
                                    modifier =
                                        Modifier.semantics {
                                            role = Role.Checkbox
                                            selected =
                                                protoSettings.autoSleepMinutes == minutes
                                        },
                                )
                            }
                        }
                    }
                }

                SettingsItemWithContent(
                    title = stringResource(R.string.hold_to_boost_speed_title),
                    subtitle = stringResource(R.string.hold_to_boost_speed_desc),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2.0f, 2.5f, 3.0f).forEach { speed ->
                            FilterChip(
                                selected = kotlin.math.abs(protoSettings.holdToBoostSpeed - speed) < 0.01f,
                                onClick = { viewModel.updateAudioSettings(holdToBoostSpeed = speed) },
                                label = { Text(stringResource(R.string.playback_speed_format, speed)) },
                                modifier =
                                    Modifier.semantics {
                                        role = Role.Checkbox
                                        selected =
                                            kotlin.math.abs(protoSettings.holdToBoostSpeed - speed) < 0.01f
                                    },
                            )
                        }
                    }
                }

                SettingsSwitchItem(
                    title = stringResource(R.string.auto_pip_title),
                    subtitle = stringResource(R.string.auto_pip_desc),
                    checked = protoSettings.autoPipEnabled,
                    onCheckedChange = { viewModel.updateAudioSettings(autoPipEnabled = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.headset_autoplay_title),
                    subtitle = stringResource(R.string.headset_autoplay_desc),
                    checked = protoSettings.headsetAutoplayEnabled,
                    onCheckedChange = { viewModel.updateAudioSettings(headsetAutoplayEnabled = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.headset_buttons_change_chapter_title),
                    subtitle = stringResource(R.string.headset_buttons_change_chapter_desc),
                    checked = protoSettings.headsetButtonsChangeChapter,
                    onCheckedChange = { viewModel.updateAudioSettings(headsetButtonsChangeChapter = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.notification_lockscreen_title),
                    subtitle = stringResource(R.string.notification_lockscreen_desc),
                    checked = !protoSettings.notificationLockscreenPrivate,
                    onCheckedChange = { viewModel.updateAudioSettings(notificationLockscreenPrivate = !it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Crossfade
                SettingsSwitchItem(
                    title = stringResource(R.string.crossfade_title),
                    subtitle = stringResource(R.string.crossfade_desc),
                    checked = protoSettings.crossfadeEnabled,
                    onCheckedChange = { viewModel.updateAudioSettings(crossfadeEnabled = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                if (protoSettings.crossfadeEnabled) {
                    SettingsSliderItem(
                        title = stringResource(R.string.crossfade_duration),
                        sliderValue = protoSettings.crossfadeDurationMs.toFloat(),
                        onValueChange = { viewModel.updateAudioSettings(crossfadeDurationMs = it.toLong()) },
                        valueRange = 1000f..10000f,
                        steps = 8,
                        valueFormatter = { context.getString(R.string.secondsSuffix, (it / 1000).toInt()) },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                // Crossfade between different books
                SettingsSliderItem(
                    title = stringResource(R.string.crossfade_between_books_title),
                    subtitle = stringResource(R.string.crossfade_between_books_desc),
                    sliderValue = protoSettings.crossfadeBetweenBooksMs.toFloat(),
                    onValueChange = { viewModel.updateAudioSettings(crossfadeBetweenBooksMs = it.toLong()) },
                    valueRange = 0f..2000f,
                    steps = 19,
                    valueFormatter = { context.getString(R.string.millisecondsSuffix, (it.toInt() / 100) * 100) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Auto-rewind on pause
                SettingsSwitchItem(
                    title = stringResource(R.string.auto_rewind_on_pause_title),
                    subtitle = stringResource(R.string.auto_rewind_on_pause_desc),
                    checked = protoSettings.autoRewindOnPause,
                    onCheckedChange = { viewModel.updateAudioSettings(autoRewindOnPause = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                if (protoSettings.autoRewindOnPause) {
                    SettingsSliderItem(
                        title = stringResource(R.string.auto_rewind_seconds_title),
                        sliderValue = protoSettings.autoRewindSeconds.toFloat(),
                        onValueChange = { viewModel.updateAudioSettings(autoRewindSeconds = it.toInt()) },
                        valueRange = 1f..10f,
                        steps = 8,
                        valueFormatter = { context.getString(R.string.secondsSuffix, it.toInt()) },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                // Skip Silence
                SettingsSwitchItem(
                    title = stringResource(R.string.skip_silence_title),
                    subtitle = stringResource(R.string.skip_silence_desc),
                    checked = protoSettings.skipSilence,
                    onCheckedChange = { viewModel.updateAudioSettings(skipSilence = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                if (protoSettings.skipSilence) {
                    SettingsSliderItem(
                        title = stringResource(R.string.skip_silence_threshold_title),
                        subtitle = stringResource(R.string.skip_silence_threshold_desc),
                        sliderValue = protoSettings.skipSilenceThresholdDb,
                        onValueChange = { viewModel.updateAudioSettings(skipSilenceThresholdDb = it) },
                        valueRange = -40f..-20f,
                        steps = 19,
                        valueFormatter = { "${it.toInt()} dB" },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )

                    SettingsSliderItem(
                        title = stringResource(R.string.skip_silence_min_ms_title),
                        subtitle = stringResource(R.string.skip_silence_min_ms_desc),
                        sliderValue = protoSettings.skipSilenceMinMs.toFloat(),
                        onValueChange = { viewModel.updateAudioSettings(skipSilenceMinMs = it.toInt()) },
                        valueRange = 150f..300f,
                        steps = 14,
                        valueFormatter = { context.getString(R.string.millisecondsSuffix, it.toInt()) },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )

                    SettingsItemWithContent(
                        title = stringResource(R.string.skip_silence_mode_title),
                        subtitle = stringResource(R.string.skip_silence_mode_desc),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected =
                                    protoSettings.skipSilenceMode == SkipSilenceMode.SKIP,
                                onClick = {
                                    viewModel.updateAudioSettings(
                                        skipSilenceMode = SkipSilenceMode.SKIP,
                                    )
                                },
                                label = { Text(stringResource(R.string.skip_silence_mode_skip)) },
                                modifier =
                                    Modifier.semantics {
                                        role = Role.Checkbox
                                        selected =
                                            protoSettings.skipSilenceMode ==
                                            SkipSilenceMode.SKIP
                                    },
                            )
                            FilterChip(
                                selected =
                                    protoSettings.skipSilenceMode == SkipSilenceMode.SPEED_UP,
                                onClick = {
                                    viewModel.updateAudioSettings(
                                        skipSilenceMode = SkipSilenceMode.SPEED_UP,
                                    )
                                },
                                label = { Text(stringResource(R.string.skip_silence_mode_speed_up)) },
                                modifier =
                                    Modifier.semantics {
                                        role = Role.Checkbox
                                        selected =
                                            protoSettings.skipSilenceMode ==
                                            SkipSilenceMode.SPEED_UP
                                    },
                            )
                        }
                    }
                }

                // Volume Normalization
                SettingsSwitchItem(
                    title = stringResource(R.string.normalizeVolumeTitle),
                    subtitle = stringResource(R.string.normalizeVolumeDescription),
                    checked = protoSettings.normalizeVolume,
                    onCheckedChange = { viewModel.updateAudioSettings(normalizeVolume = it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Reset Global Book Settings
                var showResetBookSettingsDialog by rememberSaveable { mutableStateOf(false) }

                SettingsItem(
                    title = stringResource(R.string.resetAllBookSettings),
                    subtitle =
                        stringResource(R.string.resetAllBookSettingsConfirmation)
                            .lineSequence()
                            .firstOrNull()
                            ?.trim()
                            .orEmpty(),
                    onClick = { showResetBookSettingsDialog = true },
                )

                if (showResetBookSettingsDialog) {
                    ConfirmDialog(
                        title = stringResource(R.string.resetAllBookSettings),
                        text = stringResource(R.string.resetAllBookSettingsConfirmation),
                        confirmLabel = stringResource(R.string.resetButton),
                        destructive = true,
                        onConfirm = {
                            viewModel.resetAllBookSettings()
                            showResetBookSettingsDialog = false
                        },
                        onDismiss = { showResetBookSettingsDialog = false },
                    )
                }

                SettingsItem(
                    title = stringResource(R.string.audioSettingsTitle),
                    subtitle = stringResource(R.string.audioDescription),
                    onClick = { safeNavigateToAudioSettings() },
                )
            }

            // ─── 6. Library ────────────────────────────────────────────────
            CollapsibleSettingsSection(
                title = stringResource(R.string.library),
                icon = Icons.AutoMirrored.Filled.LibraryBooks,
                summary = stringResource(R.string.settingsSummaryLibrary),
                expanded = "library" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("library") },
                contentPadding = contentPadding,
            ) {
                val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
                SettingsItemWithContent(
                    title = stringResource(R.string.scan_library),
                    subtitle =
                        when (val p = scanProgress) {
                            is ScanProgress.Idle -> stringResource(R.string.tap_to_scan_now)
                            is ScanProgress.Discovery -> stringResource(R.string.scan_status_discovery, p.fileCount)
                            is ScanProgress.Parsing -> stringResource(R.string.scan_status_parsing, p.currentBook, p.progress, p.total)
                            is ScanProgress.Saving -> stringResource(R.string.scan_status_saving)
                            is ScanProgress.Completed ->
                                if (p.skippedPaths > 0) {
                                    pluralStringResource(
                                        R.plurals.scan_status_complete_plural,
                                        p.booksAdded,
                                        p.booksAdded,
                                    ) +
                                        " " + stringResource(R.string.scan_status_skipped_paths, p.skippedPaths)
                                } else {
                                    pluralStringResource(
                                        R.plurals.scan_status_complete_plural,
                                        p.booksAdded,
                                        p.booksAdded,
                                    )
                                }
                            is ScanProgress.Error -> stringResource(R.string.scan_status_error, p.message)
                        },
                    onClick =
                        if (scanProgress is ScanProgress.Idle ||
                            scanProgress is ScanProgress.Completed ||
                            scanProgress is ScanProgress.Error
                        ) {
                            { withAudioReadAccess { viewModel.scanLibrary() } }
                        } else {
                            null
                        },
                ) {
                    if (scanProgress is ScanProgress.Discovery ||
                        scanProgress is ScanProgress.Parsing ||
                        scanProgress is ScanProgress.Saving
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            androidx.compose.material3.LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                androidx.compose.material3.OutlinedButton(
                                    onClick = { viewModel.cancelScan() },
                                    modifier = Modifier.padding(top = 8.dp),
                                ) {
                                    Text(stringResource(R.string.cancel))
                                }
                            }
                        }
                    }
                }
                SettingsItem(
                    title = stringResource(R.string.libraryFoldersTitle),
                    subtitle = stringResource(R.string.manageFoldersToScanForAudiobooks),
                    onClick = { safeNavigateToScanSettings() },
                )
                SettingsSwitchItem(
                    title = stringResource(R.string.normalizeChapterTitles),
                    subtitle = stringResource(R.string.normalizeChapterTitlesDesc),
                    checked = userPreferences?.normalizeChapterTitles ?: false,
                    onCheckedChange = { viewModel.updateNormalizeChapterTitles(it) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Statistics (moved into Library)
                weeklyRecap?.let { recap ->
                    HorizontalDivider()

                    SettingsSection(
                        title = stringResource(R.string.statistics),
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                    )

                    WeeklyRecapCard(
                        stats = recap,
                        modifier = Modifier.padding(horizontal = contentPadding, vertical = 6.dp),
                    )
                    // Nothing to share before the first listened minute.
                    yearRecap?.takeIf { it.totalMinutesListened > 0 }?.let { recapYear ->
                        YearRecapPromptCard(
                            yearRecap = recapYear,
                            onShareClick = { shareYearRecap(context, recapYear) },
                            modifier = Modifier.padding(horizontal = contentPadding, vertical = 6.dp),
                        )
                    }
                    if (showStatsExpanded) {
                        ListeningHeatmap(
                            data = dailyListeningMinutes,
                            modifier = Modifier.padding(horizontal = contentPadding, vertical = 6.dp),
                        )
                    }
                    TextButton(
                        onClick = { showStatsExpanded = !showStatsExpanded },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = contentPadding),
                    ) {
                        Icon(
                            imageVector = if (showStatsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text(
                            text =
                                stringResource(
                                    if (showStatsExpanded) R.string.hideStatistics else R.string.showStatistics,
                                ),
                        )
                    }
                }
            }

            // ─── 7. Downloads ──────────────────────────────────────────────
            CollapsibleSettingsSection(
                title = stringResource(R.string.downloads),
                icon = Icons.Filled.Download,
                summary = stringResource(R.string.settingsSummaryDownloads),
                expanded = "downloads" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("downloads") },
                contentPadding = contentPadding,
            ) {
                val folderLauncher =
                    androidx.activity.compose.rememberLauncherForActivityResult(
                        contract =
                            androidx.activity.result.contract.ActivityResultContracts
                                .OpenDocumentTree(),
                    ) { uri ->
                        uri?.takeIf(persistedTreePermissionGuard::take)?.let {
                            viewModel.updateDownloadPath(it.toString())
                        }
                    }

                SettingsItem(
                    title = stringResource(R.string.downloadLocationTitle),
                    subtitle =
                        if (protoSettings.downloadPath.isNotEmpty()) {
                            android.net.Uri
                                .parse(protoSettings.downloadPath)
                                .path ?: protoSettings.downloadPath
                        } else {
                            stringResource(R.string.internalAppStorageDefault)
                        },
                    onClick = { folderLauncher.launch(null) },
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.wifiOnly),
                    subtitle = stringResource(R.string.downloadOnlyViaWifi),
                    checked = protoSettings.wifiOnlyDownload,
                    onCheckedChange = { enabled -> viewModel.updateWifiOnly(enabled) },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                // Android 17+: router port mapping and LAN peers need ACCESS_LOCAL_NETWORK, asked only from here.
                if (LocalNetworkAccess.needsRuntimePermission) {
                    var localNetworkGranted by remember { mutableStateOf(LocalNetworkAccess.isGranted(context)) }
                    val localNetworkLauncher =
                        androidx.activity.compose.rememberLauncherForActivityResult(
                            contract =
                                androidx.activity.result.contract.ActivityResultContracts
                                    .RequestPermission(),
                        ) { isGranted ->
                            localNetworkGranted = isGranted
                            viewModel.refreshLocalNetworkAccess()
                            if (!isGranted) {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.localNetworkPermissionDeniedToast),
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                            }
                        }
                    SettingsItem(
                        title = stringResource(R.string.localNetworkAccessTitle),
                        subtitle =
                            stringResource(
                                if (localNetworkGranted) R.string.localNetworkAccessGranted else R.string.localNetworkAccessSubtitle,
                            ),
                        onClick = {
                            if (!localNetworkGranted) {
                                localNetworkLauncher.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK)
                            }
                        },
                    )
                }

                // Seeding is its own choice, apart from where downloads may run.
                val seedingMode =
                    com.jabook.app.jabook.compose.data.network.SeedingMode
                        .fromPreference(protoSettings.seedingMode)
                SettingsItemWithContent(
                    title = stringResource(R.string.seedingTitle),
                    subtitle =
                        stringResource(
                            when (seedingMode) {
                                com.jabook.app.jabook.compose.data.network.SeedingMode.WIFI_ONLY -> R.string.seedingWifiOnlyDesc
                                com.jabook.app.jabook.compose.data.network.SeedingMode.ALWAYS -> R.string.seedingAlwaysDesc
                                com.jabook.app.jabook.compose.data.network.SeedingMode.OFF -> R.string.seedingOffDesc
                            },
                        ),
                ) {
                    ConnectedChoiceRow(
                        options =
                            listOf(
                                Triple(
                                    com.jabook.app.jabook.compose.data.network.SeedingMode.WIFI_ONLY,
                                    R.string.seedingWifiOnly,
                                    androidx.compose.material.icons.Icons.Filled.Wifi,
                                ),
                                Triple(
                                    com.jabook.app.jabook.compose.data.network.SeedingMode.ALWAYS,
                                    R.string.seedingAlways,
                                    androidx.compose.material.icons.Icons.Filled.SignalCellularAlt,
                                ),
                                Triple(
                                    com.jabook.app.jabook.compose.data.network.SeedingMode.OFF,
                                    R.string.seedingOff,
                                    androidx.compose.material.icons.Icons.Filled.Block,
                                ),
                            ),
                        selected = seedingMode,
                        onSelect = { viewModel.updateAudioSettings(seedingMode = it.name) },
                    )
                }

                SettingsSwitchItem(
                    title = stringResource(R.string.autoLoadCoversOnCellular),
                    subtitle = stringResource(R.string.autoLoadCoversOnCellularDesc),
                    checked = protoSettings.autoLoadCoversOnCellular,
                    onCheckedChange = viewModel::updateAutoLoadCoversOnCellular,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsSwitchItem(
                    title = stringResource(R.string.limitDownloadSpeed),
                    subtitle = stringResource(R.string.setMaximumDownloadSpeed),
                    checked = protoSettings.limitDownloadSpeed,
                    onCheckedChange = viewModel::updateLimitDownloadSpeed,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                if (protoSettings.limitDownloadSpeed) {
                    SettingsSliderItem(
                        title = stringResource(R.string.maxSpeed),
                        sliderValue = protoSettings.maxDownloadSpeedKb.toFloat(),
                        onValueChange = { viewModel.updateMaxDownloadSpeed(it.toInt()) },
                        valueRange = 100f..10000f,
                        steps = 98,
                        valueFormatter = { context.getString(R.string.kilobytesPerSecondSuffix, it.toInt()) },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                SettingsSliderItem(
                    title = stringResource(R.string.concurrentDownloads),
                    sliderValue = protoSettings.maxConcurrentDownloads.toFloat(),
                    onValueChange = { viewModel.updateMaxConcurrentDownloads(it.toInt()) },
                    valueRange = 1f..5f,
                    steps = 3,
                    valueFormatter = { "${it.toInt()}" },
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                Spacer(modifier = Modifier.height(itemSpacing))

                val torrentStorageSize by viewModel.torrentStorageSize.collectAsStateWithLifecycle()
                LaunchedEffect(protoSettings.downloadPath) {
                    viewModel.loadTorrentStorageSize()
                }

                SettingsItem(
                    title = stringResource(R.string.downloadsStorage),
                    subtitle =
                        stringResource(
                            R.string.storageUsedFormat,
                            UiFormatters.formatFileSize(torrentStorageSize, androidx.compose.ui.platform.LocalContext.current.resources),
                        ),
                )

                var showDeleteAllDialog by rememberSaveable { mutableStateOf(false) }

                SettingsItem(
                    title = stringResource(R.string.deleteAllDownloads),
                    subtitle = stringResource(R.string.deleteAllDownloadsDesc),
                    onClick = { showDeleteAllDialog = true },
                )

                if (showDeleteAllDialog) {
                    ConfirmDialog(
                        title = stringResource(R.string.deleteAllDownloads),
                        text = stringResource(R.string.deleteAllConfirmation),
                        confirmLabel = stringResource(R.string.deleteButton),
                        destructive = true,
                        onConfirm = {
                            viewModel.deleteAllTorrents(true)
                            showDeleteAllDialog = false
                        },
                        onDismiss = { showDeleteAllDialog = false },
                    )
                }
            }

            // ─── 8. Data Management ────────────────────────────────────────
            CollapsibleSettingsSection(
                title = stringResource(R.string.dataManagement),
                icon = Icons.Filled.Storage,
                summary = stringResource(R.string.settingsSummaryData),
                expanded = "data" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("data") },
                contentPadding = contentPadding,
            ) {
                // Backup & Restore
                val backupState by viewModel.backupState.collectAsStateWithLifecycle()

                var showImportConfirmation by rememberSaveable { mutableStateOf(false) }
                var selectedBackupUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }

                val importFilePicker =
                    androidx.activity.compose.rememberLauncherForActivityResult(
                        contract =
                            androidx.activity.result.contract.ActivityResultContracts
                                .GetContent(),
                    ) { uri: android.net.Uri? ->
                        uri?.let {
                            showImportConfirmation = true
                            selectedBackupUri = it
                        }
                    }

                // Survives the picker covering (and possibly killing) the screen.
                var exportedBackupUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
                val exportFilePicker =
                    androidx.activity.compose.rememberLauncherForActivityResult(
                        contract =
                            androidx.activity.result.contract.ActivityResultContracts
                                .CreateDocument("application/json"),
                    ) { target: android.net.Uri? ->
                        val source = exportedBackupUri
                        if (target != null && source != null) viewModel.saveBackupTo(source, target)
                    }

                SettingsItem(
                    title = stringResource(R.string.exportDataButton),
                    subtitle = stringResource(R.string.saveSettingsAndLibraryToBackupFile),
                    onClick = { viewModel.exportData(share = false) },
                )

                SettingsItem(
                    title = stringResource(R.string.shareBackup),
                    subtitle = stringResource(R.string.shareBackupDesc),
                    onClick = { viewModel.exportData(share = true) },
                )

                SettingsItem(
                    title = stringResource(R.string.importDataButton),
                    subtitle = stringResource(R.string.restoreSettingsAndLibraryFromBackup),
                    onClick = {
                        importFilePicker.launch("application/json")
                    },
                )

                if (showImportConfirmation) {
                    ConfirmDialog(
                        title = stringResource(R.string.importBackup),
                        text = stringResource(R.string.thisWillReplaceYourCurrentSettingsAreYouSureYouWan),
                        confirmLabel = stringResource(R.string.importButton),
                        destructive = true,
                        onConfirm = {
                            selectedBackupUri?.let { viewModel.importData(it) }
                            showImportConfirmation = false
                        },
                        onDismiss = { showImportConfirmation = false },
                    )
                }

                LaunchedEffect(backupState) {
                    when (val state = backupState) {
                        is BackupUiState.ExportReady -> {
                            viewModel.resetBackupState()
                            if (!state.share) {
                                exportedBackupUri = state.uri
                                exportFilePicker.launch(state.uri.lastPathSegment?.substringAfterLast('/') ?: "jabook_backup.json")
                                return@LaunchedEffect
                            }
                            val intent =
                                android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(android.content.Intent.EXTRA_STREAM, state.uri)
                                    putExtra(android.content.Intent.EXTRA_SUBJECT, context.getString(R.string.jabookBackup))
                                    putExtra(
                                        android.content.Intent.EXTRA_TEXT,
                                        context.getString(R.string.backupOfJabookSettingsAndData),
                                    )
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            context.startActivity(
                                android.content.Intent.createChooser(intent, context.getString(R.string.exportBackup)),
                            )
                        }
                        is BackupUiState.ExportSaved -> {
                            android.widget.Toast
                                .makeText(context, R.string.backupSaved, android.widget.Toast.LENGTH_LONG)
                                .show()
                            viewModel.resetBackupState()
                        }
                        is BackupUiState.ImportComplete -> {
                            android.widget.Toast
                                .makeText(
                                    context,
                                    context.getString(R.string.importSuccessfulStats, state.stats.booksRestored),
                                    android.widget.Toast.LENGTH_LONG,
                                ).show()
                            viewModel.resetBackupState()
                        }
                        is BackupUiState.Error -> {
                            android.widget.Toast
                                .makeText(context, state.message, android.widget.Toast.LENGTH_LONG)
                                .show()
                            viewModel.resetBackupState()
                        }
                        else -> {}
                    }
                }

                // Cache Management
                val cacheStats by viewModel.cacheStats.collectAsStateWithLifecycle()
                val cacheOperation by viewModel.cacheOperation.collectAsStateWithLifecycle()

                var showClearCacheDialog by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    viewModel.loadCacheStatistics()
                }

                SettingsItem(
                    title = stringResource(R.string.totalCacheSize),
                    subtitle =
                        cacheStats?.let {
                            UiFormatters.formatFileSize(
                                it.totalSize,
                                androidx.compose.ui.platform.LocalContext.current.resources,
                            )
                        }
                            ?: if (cacheOperation is CacheOperationState.Loading) {
                                stringResource(R.string.calculating)
                            } else {
                                stringResource(R.string.unknown)
                            },
                )

                SettingsItem(
                    title = stringResource(R.string.lastCleanup),
                    subtitle =
                        cacheStats?.let {
                            if (it.lastCleanup > 0) {
                                formatTimestamp(it.lastCleanup)
                            } else {
                                stringResource(R.string.neverDate)
                            }
                        } ?: "-",
                )

                SettingsItem(
                    title = stringResource(R.string.clearAllCacheButton),
                    subtitle =
                        cacheStats?.let {
                            stringResource(
                                R.string.freeUpCacheSize,
                                UiFormatters.formatFileSize(it.totalSize, androidx.compose.ui.platform.LocalContext.current.resources),
                            )
                        } ?: "",
                    onClick = {
                        if (cacheOperation != CacheOperationState.Clearing) {
                            showClearCacheDialog = true
                        }
                    },
                )

                if (showClearCacheDialog) {
                    ConfirmDialog(
                        title = stringResource(R.string.clearCache),
                        text =
                            stringResource(
                                R.string.clearCacheConfirmation,
                                cacheStats?.let {
                                    UiFormatters.formatFileSize(
                                        it.totalSize,
                                        androidx.compose.ui.platform.LocalContext.current.resources,
                                    )
                                }
                                    ?: stringResource(R.string.unknown),
                            ),
                        confirmLabel = stringResource(R.string.clearButton),
                        onConfirm = {
                            viewModel.clearCache()
                            showClearCacheDialog = false
                        },
                        onDismiss = { showClearCacheDialog = false },
                    )
                }

                LaunchedEffect(cacheOperation) {
                    when (cacheOperation) {
                        is CacheOperationState.Success -> {
                            android.widget.Toast
                                .makeText(
                                    context,
                                    context.getString(R.string.cacheClearedSuccessMessage),
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            viewModel.resetCacheOperation()
                        }
                        is CacheOperationState.Error -> {
                            val error = (cacheOperation as CacheOperationState.Error).message
                            android.widget.Toast
                                .makeText(context, error, android.widget.Toast.LENGTH_LONG)
                                .show()
                            viewModel.resetCacheOperation()
                        }
                        else -> {}
                    }
                }

                // Indexing
                val indexingProgress by indexingViewModel.indexingProgress.collectAsStateWithLifecycle()
                val isIndexing by indexingViewModel.isIndexing.collectAsStateWithLifecycle()
                val indexingStartTime by indexingViewModel.indexingStartTime.collectAsStateWithLifecycle()
                val clearingInProgress by indexingViewModel.clearingInProgress.collectAsStateWithLifecycle()
                val forumStatuses by indexingViewModel.forumStatuses.collectAsStateWithLifecycle()

                var showIndexingDialog by rememberSaveable { mutableStateOf(false) }
                var indexSize by remember { mutableStateOf(0) }
                var indexMetadata by remember {
                    mutableStateOf<com.jabook.app.jabook.compose.data.local.dao.IndexMetadata?>(
                        null,
                    )
                }
                var elapsedTimeStr by remember { mutableStateOf("") }

                LaunchedEffect(isIndexing, indexingStartTime) {
                    if (isIndexing && indexingStartTime != null) {
                        val start = indexingStartTime ?: return@LaunchedEffect
                        while (true) {
                            val duration = System.currentTimeMillis() - start
                            elapsedTimeStr = UiFormatters.formatDuration(duration)
                            kotlinx.coroutines.delay(1000L)
                        }
                    } else {
                        elapsedTimeStr = ""
                    }
                }

                LaunchedEffect(Unit) {
                    indexSize = indexingViewModel.getIndexSize()
                    indexMetadata = indexingViewModel.getIndexMetadata()
                }

                LaunchedEffect(indexingProgress) {
                    if (indexingProgress is IndexingProgress.Completed) {
                        indexSize = indexingViewModel.getIndexSize()
                        indexMetadata = indexingViewModel.getIndexMetadata()
                    }
                }

                val indexTopicsCount = pluralStringResource(R.plurals.indexTopicsCount, indexSize, indexSize)

                // Forum choice for the index: only checked forums are downloaded, the others leave the phone
                // (RemoteIndexSync). Stored in selected_forum_ids (comma string, blank = all forums).
                val forumNameLabels by viewModel.forumNameLabels.collectAsStateWithLifecycle()
                // Names from the shared snapshot: guests have no forum catalog, so the list showed "Форум 2387".
                val snapshotForumNames by produceState(emptyMap<String, String>(), indexSize) {
                    value = indexingViewModel.snapshotForumNames()
                }
                val forumName: (String) -> String? = { id -> snapshotForumNames[id] ?: forumNameLabels[id] }
                val allForumIds =
                    remember(snapshotForumNames, forumNameLabels) {
                        (
                            com.jabook.app.jabook.compose.data.remote.api.RutrackerApi.AUDIOBOOKS_FORUM_IDS
                                .split(",")
                                .map(String::trim) +
                                com.jabook.app.jabook.compose.domain.model.RutorTopic.FORUM_ID
                        ).sortedBy { id ->
                            forumName(id)?.let(
                                com.jabook.app.jabook.compose.feature.search.IndexCategoryOrder::rank,
                            ) ?: Int.MAX_VALUE
                        }
                    }
                // Fiction most listeners come for: Russian and foreign fantasy, detectives, classics.
                val popularPreset =
                    remember(allForumIds) {
                        ForumSelection.toStored(setOf("2387", "2388", "2137", "499", "402", "399"), allForumIds)
                    }
                var selectedForums by rememberSaveable { mutableStateOf(protoSettings.selectedForumIds) }
                var forumSelectorExpanded by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(protoSettings.selectedForumIds) {
                    selectedForums = protoSettings.selectedForumIds
                }

                val checkedSet = ForumSelection.checkedIds(selectedForums, allForumIds)
                val selectForums: (String) -> Unit = { ids ->
                    selectedForums = ids
                    indexingViewModel.applyForumSelection(ids)
                }

                SettingsItem(
                    title = stringResource(R.string.forumsToIndex),
                    subtitle =
                        if (selectedForums.isBlank()) {
                            stringResource(R.string.allForumsCount, allForumIds.size)
                        } else {
                            stringResource(R.string.selectedForumsCount, checkedSet.size)
                        },
                    onClick = { forumSelectorExpanded = !forumSelectorExpanded },
                )

                if (forumSelectorExpanded) {
                    Column(modifier = Modifier.padding(horizontal = contentPadding, vertical = 4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedForums.isBlank(),
                                onClick = { selectForums("") },
                                label = { Text(stringResource(R.string.all)) },
                            )
                            FilterChip(
                                selected = selectedForums == popularPreset,
                                onClick = { selectForums(popularPreset) },
                                label = { Text(stringResource(R.string.quickForumsCount, popularPreset.split(",").size)) },
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        allForumIds.forEach { forumId ->
                            val checked = forumId in checkedSet
                            // The last box stays checked: an empty choice would mean "all forums" (blank) by storage.
                            val canToggle = !checked || checkedSet.size > 1
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .toggleable(
                                            value = checked,
                                            enabled = canToggle,
                                            role = Role.Checkbox,
                                            onValueChange = {
                                                selectForums(
                                                    ForumSelection.toStored(ForumSelection.toggle(checkedSet, forumId), allForumIds),
                                                )
                                            },
                                        ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null, enabled = canToggle)
                                Text(
                                    text = forumName(forumId) ?: stringResource(R.string.forumId, forumId),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.affectsOfflineIndexingOnly),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Quick indexing depth window: index only what's newer than N days
                // (0 = legacy full crawl). Keeps the 3-day re-index fast.
                val daysWindow = protoSettings.indexingDaysWindow
                val windowOptions = listOf(1, 7, 14, 30, 0)
                SettingsItemWithContent(
                    title = stringResource(R.string.indexingDepthWindow),
                    subtitle = stringResource(R.string.indexingDepthWindowHint),
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        windowOptions.forEachIndexed { index, days ->
                            SegmentedButton(
                                selected = daysWindow == days,
                                onClick = { viewModel.updateIndexingDaysWindow(days) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = windowOptions.size),
                            ) {
                                Text(
                                    text =
                                        if (days == 0) {
                                            stringResource(R.string.all)
                                        } else {
                                            stringResource(R.string.indexingWindowDays, days)
                                        },
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }

                SettingsItem(
                    title =
                        if (indexSize == 0) {
                            stringResource(R.string.indexNotCreatedTitle)
                        } else {
                            stringResource(R.string.indexStatusWithTopics, indexTopicsCount)
                        },
                    subtitle =
                        if (indexSize == 0) {
                            stringResource(R.string.indexTapToCreate)
                        } else {
                            stringResource(R.string.indexTapToUpdate)
                        },
                    onClick = {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        showIndexingDialog = true
                        indexingViewModel.startIndexing(context)
                    },
                )

                // Shared snapshot (built from RuTracker's public API every 2 hours): checked on its own, quickly,
                // without the forum crawl the item above starts.
                val snapshotCheck by indexingViewModel.snapshotCheck.collectAsStateWithLifecycle()
                val snapshotGeneratedSec by indexingViewModel.snapshotGeneratedSec.collectAsStateWithLifecycle()
                val snapshotDate =
                    if (snapshotGeneratedSec > 0) {
                        java.text.DateFormat
                            .getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                            .format(java.util.Date(snapshotGeneratedSec * 1000))
                    } else {
                        null
                    }
                val snapshotState =
                    when (val check = snapshotCheck) {
                        com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel.SnapshotCheck.Running ->
                            stringResource(
                                R.string.sharedIndexChecking,
                            )
                        is com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel.SnapshotCheck.Updated ->
                            // Only the parts that happened: "обновлено тем: 674", "убрано тем снятых разделов: 67818".
                            listOfNotNull(
                                check.topics.takeIf { it > 0 }?.let { stringResource(R.string.sharedIndexUpdated, it) },
                                check.removed.takeIf { it > 0 }?.let { stringResource(R.string.sharedIndexRemoved, it) },
                            ).joinToString(", ").ifEmpty { stringResource(R.string.sharedIndexUpToDate) }
                        com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel.SnapshotCheck.UpToDate ->
                            stringResource(
                                R.string.sharedIndexUpToDate,
                            )
                        com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel.SnapshotCheck.Failed ->
                            stringResource(
                                R.string.sharedIndexFailed,
                            )
                        null -> stringResource(R.string.sharedIndexTapToCheck)
                    }
                SettingsItem(
                    title = stringResource(R.string.sharedIndexTitle),
                    subtitle =
                        snapshotDate?.let { stringResource(R.string.sharedIndexSubtitle, it, snapshotState) }
                            ?: snapshotState,
                    onClick = { indexingViewModel.checkSnapshotNow() },
                )

                if (isIndexing || indexSize > 0 || clearingInProgress) {
                    val statusOnlyProgress =
                        (indexingProgress as? IndexingProgress.InProgress)
                            ?.detail
                            ?.takeUnless { it.hasDetailedProgress }
                    SettingsItemWithContent(
                        title =
                            if (clearingInProgress) {
                                stringResource(R.string.indexClearingTitle)
                            } else {
                                stringResource(R.string.indexingStatusTitle)
                            },
                        subtitle =
                            when {
                                clearingInProgress -> stringResource(R.string.pleaseWait)
                                indexingProgress is IndexingProgress.InProgress -> {
                                    val progress = indexingProgress as IndexingProgress.InProgress
                                    val timeText = if (elapsedTimeStr.isNotEmpty()) " • $elapsedTimeStr" else ""
                                    if (progress.detail.hasDetailedProgress) {
                                        stringResource(
                                            R.string.indexingCompactStatus,
                                            progress.detail.currentForumName,
                                            progress.detail.totalForumsCompleted + 1,
                                            progress.detail.totalForums,
                                            timeText,
                                        )
                                    } else {
                                        progress.detail.currentForumName
                                            .ifBlank { stringResource(R.string.indexingPreparing) }
                                    }
                                }
                                indexingProgress is IndexingProgress.Completed -> {
                                    val completed =
                                        indexingProgress as IndexingProgress.Completed
                                    val displayCount =
                                        if (indexSize > 0) {
                                            indexSize
                                        } else {
                                            completed.totalTopics
                                        }
                                    val durationMs =
                                        (indexingProgress as IndexingProgress.Completed)
                                            .durationMs
                                    val durationText =
                                        if (durationMs > 0) {
                                            stringResource(R.string.indexDurationSeconds, durationMs / 1000)
                                        } else {
                                            ""
                                        }
                                    val completedTopicsCount =
                                        pluralStringResource(
                                            R.plurals.indexTopicsCount,
                                            displayCount,
                                            displayCount,
                                        )
                                    stringResource(R.string.indexCompletedCompactStatus, completedTopicsCount, durationText)
                                }
                                indexingProgress is IndexingProgress.Error ->
                                    stringResource(
                                        R.string.errorWithMessage,
                                        (indexingProgress as IndexingProgress.Error)
                                            .message
                                            .ifBlank { stringResource(R.string.unknownError) },
                                    )
                                else -> stringResource(R.string.indexReadyToStart)
                            },
                        subtitleModifier =
                            if (statusOnlyProgress != null) {
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            } else {
                                Modifier
                            },
                    ) {
                        if (isIndexing &&
                            indexingProgress is IndexingProgress.InProgress
                        ) {
                            val progress = indexingProgress as IndexingProgress.InProgress

                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (progress.detail.hasDetailedProgress) {
                                    val progressValue = progress.detail.percentComplete
                                    androidx.compose.material3.LinearWavyProgressIndicator(
                                        progress = { progressValue },
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(top = 8.dp),
                                    )
                                    val indexedTopics =
                                        pluralStringResource(
                                            R.plurals.indexTopicsCount,
                                            progress.detail.topicsFound,
                                            progress.detail.topicsFound,
                                        )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.indexProgressWithTopics,
                                                (progressValue * 100).toInt(),
                                                indexedTopics,
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                } else {
                                    androidx.compose.material3.LinearWavyProgressIndicator(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(top = 8.dp),
                                    )
                                }
                            }
                        } else if (clearingInProgress) {
                            androidx.compose.material3.LinearWavyProgressIndicator(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                            )
                        }
                    }

                    if (indexSize > 0 && !isIndexing && !clearingInProgress) {
                        var showClearConfirmDialog by rememberSaveable { mutableStateOf(false) }

                        SettingsItem(
                            title = stringResource(R.string.resetIndexTitle),
                            subtitle = stringResource(R.string.resetIndexSubtitle, indexTopicsCount),
                            onClick = {
                                showClearConfirmDialog = true
                            },
                        )

                        if (showClearConfirmDialog) {
                            ConfirmDialog(
                                title = stringResource(R.string.resetIndexDialogTitle),
                                text = stringResource(R.string.resetIndexDialogMessage, indexTopicsCount),
                                confirmLabel = stringResource(R.string.reset),
                                destructive = true,
                                onConfirm = {
                                    showClearConfirmDialog = false
                                    coroutineScope.launch {
                                        val success = indexingViewModel.clearIndex()
                                        if (success) {
                                            indexSize = indexingViewModel.getIndexSize()
                                            indexMetadata = indexingViewModel.getIndexMetadata()
                                        }
                                    }
                                },
                                onDismiss = { showClearConfirmDialog = false },
                            )
                        }
                    }

                    indexMetadata?.let { metadata ->
                        if (indexSize > 0) {
                            val oldestDate =
                                metadata.oldest?.let { timestamp ->
                                    java.time.Instant
                                        .ofEpochMilli(timestamp)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .format(
                                            java.time.format.DateTimeFormatter
                                                .ofPattern("dd.MM.yyyy"),
                                        )
                                } ?: stringResource(R.string.unknown)
                            val newestDate =
                                metadata.newest?.let { timestamp ->
                                    java.time.Instant
                                        .ofEpochMilli(timestamp)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .format(
                                            java.time.format.DateTimeFormatter
                                                .ofPattern("dd.MM.yyyy"),
                                        )
                                } ?: stringResource(R.string.unknown)

                            SettingsItem(
                                title = stringResource(R.string.indexCheckTitle),
                                subtitle = stringResource(R.string.indexCheckSubtitle, indexTopicsCount, oldestDate, newestDate),
                            )
                        }
                    }
                }

                if (showIndexingDialog &&
                    indexingProgress !is IndexingProgress.Idle
                ) {
                    com.jabook.app.jabook.compose.feature.indexing.IndexingProgressDialog(
                        progress = indexingProgress,
                        indexSize = indexSize,
                        forumStatuses = forumStatuses,
                        indexingStartTime = indexingStartTime ?: 0L,
                        onDismiss = {
                            if (indexingProgress is IndexingProgress.Completed ||
                                indexingProgress is IndexingProgress.Error ||
                                indexingProgress is IndexingProgress.Paused
                            ) {
                                showIndexingDialog = false
                                coroutineScope.launch {
                                    indexSize = indexingViewModel.getIndexSize()
                                }
                            }
                        },
                        onHide = {
                            showIndexingDialog = false
                            indexingViewModel.startIndexingInBackground(context)
                        },
                        onNavigateToAuth = safeNavigateToAuth,
                        onPauseIndexing = indexingViewModel::pauseIndexing,
                        onResumeIndexing = {
                            showIndexingDialog = false
                            // Re-enqueues the worker; backfill resumes from persisted cursors
                            indexingViewModel.startIndexing(context)
                        },
                    )
                }
            }

            // ─── 9. Network ────────────────────────────────────────────────
            val currentMirror by viewModel.currentMirror.collectAsStateWithLifecycle()
            val availableMirrors by viewModel.availableMirrors.collectAsStateWithLifecycle()

            var showAddMirrorDialog by rememberSaveable { mutableStateOf(false) }
            var customMirrorUrl by rememberSaveable { mutableStateOf("") }
            var healthCheckInProgress by remember { mutableStateOf<String?>(null) }
            val healthStatus = remember { mutableStateOf<Map<String, MirrorHealth?>>(emptyMap()) }

            CollapsibleSettingsSection(
                title = stringResource(R.string.networkAndMirrors),
                icon = Icons.Filled.Public,
                summary = stringResource(R.string.settingsSummaryNetwork),
                expanded = "network" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("network") },
                contentPadding = contentPadding,
            ) {
                SettingsItem(
                    title = stringResource(R.string.currentMirror),
                    subtitle = currentMirror,
                )

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(start = contentPadding),
                ) {
                    availableMirrors.forEach { mirror ->
                        MirrorOption(
                            domain = mirror,
                            selected = mirror == currentMirror,
                            healthStatus = healthStatus.value[mirror],
                            isChecking = healthCheckInProgress == mirror,
                            onSelected = { viewModel.updateMirror(mirror) },
                            onCheckHealth = {
                                healthCheckInProgress = mirror
                                viewModel.checkMirrorHealth(mirror) { health ->
                                    healthCheckInProgress = null
                                    healthStatus.value = healthStatus.value + (mirror to health)
                                }
                            },
                            onRemove =
                                if (mirror !in com.jabook.app.jabook.compose.data.network.MirrorManager.DEFAULT_MIRRORS) {
                                    { viewModel.removeCustomMirror(mirror) }
                                } else {
                                    null
                                },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(itemSpacing))

                SettingsSwitchItem(
                    title = stringResource(R.string.autoSwitching),
                    subtitle = stringResource(R.string.autoSwitchToWorkingMirrorOnError),
                    checked = protoSettings.autoSwitchMirror,
                    onCheckedChange = viewModel::updateAutoSwitch,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                    smallSpacing = smallSpacing,
                )

                SettingsItem(
                    title = stringResource(R.string.addCustomMirror),
                    subtitle = stringResource(R.string.enterMirrorUrl),
                    onClick = {
                        customMirrorUrl = ""
                        showAddMirrorDialog = true
                    },
                )

                if (showAddMirrorDialog) {
                    AddMirrorDialog(
                        currentValue = customMirrorUrl,
                        onValueChange = { customMirrorUrl = it },
                        onDismiss = { showAddMirrorDialog = false },
                        onConfirm = {
                            val domain = extractDomain(customMirrorUrl)
                            if (domain != null && domain !in availableMirrors) {
                                viewModel.addCustomMirror(domain)
                                showAddMirrorDialog = false
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.mirrorAddedFormat, domain),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                            } else if (domain in availableMirrors) {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.mirrorAlreadyAddedError),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                            } else {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.invalidUrlFormatError),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                            }
                        },
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }
            }

            // ─── 10. About ─────────────────────────────────────────────────
            CollapsibleSettingsSection(
                title = stringResource(R.string.aboutTitle),
                icon = Icons.Filled.Info,
                summary = stringResource(R.string.settingsSummaryAbout),
                expanded = "about" in expandedSections,
                onToggle = { expandedSections = expandedSections.toggled("about") },
                contentPadding = contentPadding,
            ) {
                SettingsItem(
                    title = stringResource(R.string.version),
                    subtitle = getVersionName(context),
                    onClick = {
                        val url = GitHubUrls.releaseTag(getVersionName(context))
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        context.startActivity(intent)
                    },
                )

                SettingsItem(
                    title = stringResource(R.string.openSourceLicenses),
                    subtitle = stringResource(R.string.viewLicenses),
                    onClick = {
                        val intent =
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(GitHubUrls.LICENSE),
                            )
                        context.startActivity(intent)
                    },
                )

                SettingsItem(
                    title = stringResource(R.string.changelog),
                    subtitle = stringResource(R.string.changelogDescription),
                    onClick = {
                        val intent =
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(GitHubUrls.CHANGELOG),
                            )
                        context.startActivity(intent)
                    },
                )

                SettingsItem(
                    title = stringResource(R.string.github),
                    subtitle = stringResource(R.string.githubRepositoryDescription),
                    onClick = {
                        val intent =
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(GitHubUrls.REPOSITORY),
                            )
                        context.startActivity(intent)
                    },
                )

                SettingsItem(
                    title = stringResource(R.string.telegramChannel),
                    subtitle = stringResource(R.string.telegramChannelDescription),
                    onClick = {
                        // t.me links open in the Telegram app when it is installed, otherwise in the browser.
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(GitHubUrls.TELEGRAM_CHANNEL),
                                ),
                            )
                        }
                    },
                )

                if (BuildConfig.HAS_GOOGLE_SERVICES) {
                    var diagnosticsEnabled by remember { mutableStateOf(CrashDiagnostics.isCollectionEnabled()) }
                    SettingsSwitchItem(
                        title = stringResource(R.string.sendDiagnostics),
                        subtitle = stringResource(R.string.sendDiagnosticsDescription),
                        checked = diagnosticsEnabled,
                        onCheckedChange = {
                            CrashDiagnostics.setCollectionEnabled(context, it)
                            diagnosticsEnabled = it
                        },
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                        smallSpacing = smallSpacing,
                    )
                }

                SettingsItem(
                    title = stringResource(R.string.privacyPolicy),
                    subtitle = stringResource(R.string.privacyPolicyDescription),
                    onClick = { safeNavigateToPrivacyPolicy() },
                )

                if (BuildConfig.DEBUG || BuildConfig.FLAVOR != "prod") {
                    SettingsSection(
                        title = stringResource(R.string.developer),
                        contentPadding = contentPadding,
                        itemSpacing = itemSpacing,
                    )

                    SettingsItem(
                        title = stringResource(R.string.debugToolsTitle),
                        subtitle = stringResource(R.string.viewLogsTestMirrorsCheckCache),
                        onClick = { safeNavigateToDebug() },
                    )
                }
            }
            Spacer(modifier = Modifier.height(itemSpacing))
            // Winter look: the list ends on snowy hills.
            com.jabook.app.jabook.compose.feature.festive
                .FestiveHills()
        }
    }
}

/**
 * Live torrent status under the profile, hidden when there are no torrents. The title follows the leading mode
 * (downloading, sharing, paused) and the line lists only the modes in use; the bar shows real progress and only
 * while something downloads (a seeding or paused book has nothing to fill).
 */
@Composable
private fun ActiveDownloadsRow(
    viewModel: SettingsViewModel,
    onClick: () -> Unit,
) {
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val summary =
        remember(activeDownloads) {
            com.jabook.app.jabook.compose.feature.torrent.TorrentActivitySummary
                .of(activeDownloads)
        }
    if (summary.isEmpty) return

    SettingsItemWithContent(
        title = summary.title(),
        subtitle = summary.details(),
        onClick = onClick,
    ) {
        if (summary.isDownloading) {
            val progress = summary.progress
            val barModifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            if (progress != null) {
                androidx.compose.material3.LinearWavyProgressIndicator(progress = { progress }, modifier = barModifier)
            } else {
                // Size still unknown (fetching metadata): no fake percentage.
                androidx.compose.material3.LinearWavyProgressIndicator(modifier = barModifier)
            }
        }
    }

    HorizontalDivider()
}

@Composable
internal fun SettingsSection(
    title: String,
    contentPadding: androidx.compose.ui.unit.Dp,
    itemSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { heading() }
                .padding(start = contentPadding, top = itemSpacing, end = contentPadding, bottom = 4.dp), // rows have no leading icons
    )
}

@Composable
internal fun SettingsItem(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        colors = transparentListItemColors(),
        supportingContent = {
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        trailingContent = {
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClick = onClick, role = Role.Button)
                    } else {
                        Modifier
                    },
                ),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun SettingsItemWithContent(
    title: String,
    subtitle: String? = null,
    subtitleModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    ListItem(
        colors = transparentListItemColors(),
        supportingContent = {
            Column {
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().then(subtitleModifier),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                content()
            }
        },
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClickLabel = stringResource(R.string.openSettings), role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun SettingsSwitchItem(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentPadding: androidx.compose.ui.unit.Dp,
    itemSpacing: androidx.compose.ui.unit.Dp,
    smallSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    ListItem(
        colors = transparentListItemColors(),
        supportingContent = {
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        },
        modifier =
            modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    onValueChange = onCheckedChange,
                    role = Role.Switch,
                    // ListItem already insets its content by 16dp; adding the full contentPadding pushed
                    // switch rows 16dp right of every other row
                ).padding(horizontal = (contentPadding - 16.dp).coerceAtLeast(0.dp), vertical = itemSpacing / 2),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun SettingsSliderItem(
    title: String,
    subtitle: String? = null,
    sliderValue: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    valueFormatter: (Float) -> String = { it.toString() },
    contentPadding: androidx.compose.ui.unit.Dp,
    itemSpacing: androidx.compose.ui.unit.Dp,
    smallSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    var currentValue by remember(sliderValue) { mutableStateOf(sliderValue) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = contentPadding, vertical = itemSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                )

                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(smallSpacing))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                text = valueFormatter(currentValue),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = valueFormatter(valueRange.start),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            WavySlider(
                value = currentValue,
                onValueChange = { currentValue = it },
                onValueChangeFinished = { onValueChange(currentValue) },
                valueRange = valueRange,
                steps = steps,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .semantics {
                            contentDescription = title
                        },
            )

            Text(
                text = valueFormatter(valueRange.endInclusive),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun List<String>.toggled(key: String): List<String> = if (key in this) this - key else this + key

/** A settings category: a tappable row (icon, title, chevron) whose rows unfold below it. */
@Composable
private fun CollapsibleSettingsSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    contentPadding: androidx.compose.ui.unit.Dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val chevronRotation by androidx.compose.animation.core
        .animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
    val state = stringResource(if (expanded) R.string.sectionExpanded else R.string.sectionCollapsed)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable(onClick = onToggle)
                    .semantics {
                        heading()
                        stateDescription = state
                    }.padding(horizontal = contentPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                // What lives inside, so people find a setting without opening every category.
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ExpandMore,
                contentDescription = null,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = expanded,
            enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
        ) {
            // A tonal card shows where the category's rows end; flush rows read as one endless list.
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).snowy("settings_$title", 16.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), content = content)
            }
        }
    }
}

/** Rows sit on the category card (or the screen); an opaque surface fill would stripe the card. */
@Composable
private fun transparentListItemColors() =
    androidx.compose.material3.ListItemDefaults
        .colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
