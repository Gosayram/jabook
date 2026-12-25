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

package com.jabook.app.jabook.compose.feature.player

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.HapticManager
import com.jabook.app.jabook.compose.designsystem.component.JabookModalBottomSheet
import com.jabook.app.jabook.compose.domain.model.SleepTimerState
import java.time.LocalDateTime

/**
 * Bottom sheet for managing sleep timer.
 *
 * @param currentState Current sleep timer state
 * @param lastUsedDurationMinutes Last used fixed timer duration in minutes
 * @param onStartTimer Callback when timer duration is selected
 * @param onStartTimerEndOfChapter Callback when "End of Chapter" is selected
 * @param onStartTimerEndOfTrack Callback when "End of Track" is selected
 * @param onCancelTimer Callback to cancel active timer
 * @param onDismiss Callback to dismiss the sheet
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun SleepTimerSheet(
    currentState: SleepTimerState,
    lastUsedDurationMinutes: Int?,
    onStartTimer: (Int) -> Unit,
    onStartTimerEndOfChapter: () -> Unit,
    onStartTimerEndOfTrack: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
    autoSleepEnabled: Boolean = false,
    autoSleepMinutes: Int = 30,
    onAutoSleepToggle: (Boolean) -> Unit = {},
    onAutoSleepMinutesChange: (Int) -> Unit = {},
    presetDurations: List<Int> = DEFAULT_SLEEP_TIMER_PRESET_DURATIONS,
    modifier: Modifier = Modifier,
) {
    JabookModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = stringResource(R.string.sleepTimerTitle),
    ) {
        val hapticFeedback = LocalHapticFeedback.current
        var showTimePicker by rememberSaveable { mutableStateOf(false) }
        if (showTimePicker) {
            StopAtTimeDialog(
                onDismiss = { showTimePicker = false },
                onConfirm = { hour, minute ->
                    onStartTimer(
                        SleepTimerSchedulePolicy.minutesUntil(
                            targetHour = hour,
                            targetMinute = minute,
                            now = LocalDateTime.now(),
                        ),
                    )
                    HapticManager.performTap(hapticFeedback)
                    onDismiss()
                },
            )
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(),
        ) {
            // Rows sit on the sheet surface instead of a lighter band of their own.
            val itemColors = ListItemDefaults.colors(containerColor = Color.Transparent)
            when (currentState) {
                is SleepTimerState.Idle -> {
                    lastUsedDurationMinutes?.let { minutes ->
                        ListItem(
                            colors = itemColors,
                            supportingContent = {
                                Text(
                                    pluralStringResource(
                                        R.plurals.durationMinutesFull,
                                        minutes,
                                        minutes,
                                    ),
                                )
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Filled.History,
                                    contentDescription = null,
                                )
                            },
                            modifier =
                                Modifier.clickable(
                                    onClickLabel = stringResource(R.string.sleepTimerTitle),
                                    role = Role.Button,
                                ) {
                                    HapticManager.performTap(hapticFeedback)
                                    onStartTimer(minutes)
                                    onDismiss()
                                },
                        ) {
                            // The duration is the supporting line; the last use may have been today.
                            Text(stringResource(R.string.sleepTimerRepeatYesterday))
                        }
                    }

                    // End of Chapter option
                    ListItem(
                        colors = itemColors,
                        leadingContent = {
                            Icon(
                                Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = null,
                            )
                        },
                        modifier =
                            Modifier.clickable(
                                onClickLabel = stringResource(R.string.endOfChapterLabel),
                                role = Role.Button,
                            ) {
                                HapticManager.performTap(hapticFeedback)
                                onStartTimerEndOfChapter()
                                onDismiss()
                            },
                    ) {
                        Text(stringResource(R.string.endOfChapterLabel))
                    }

                    ListItem(
                        colors = itemColors,
                        leadingContent = {
                            Icon(
                                Icons.Filled.Audiotrack,
                                contentDescription = null,
                            )
                        },
                        modifier =
                            Modifier.clickable(
                                onClickLabel = stringResource(R.string.endOfTrackLabel),
                                role = Role.Button,
                            ) {
                                HapticManager.performTap(hapticFeedback)
                                onStartTimerEndOfTrack()
                                onDismiss()
                            },
                    ) {
                        Text(stringResource(R.string.endOfTrackLabel))
                    }

                    ListItem(
                        colors = itemColors,
                        supportingContent = {
                            Text(stringResource(R.string.stopAtSpecificTimeDesc))
                        },
                        leadingContent = {
                            Icon(
                                Icons.Filled.Schedule,
                                contentDescription = null,
                            )
                        },
                        modifier =
                            Modifier.clickable(
                                onClickLabel = stringResource(R.string.stopAtSpecificTime),
                                role = Role.Button,
                            ) {
                                showTimePicker = true
                            },
                    ) {
                        Text(stringResource(R.string.stopAtSpecificTime))
                    }

                    // Timer options
                    SleepTimerPresetChips(
                        durations = presetDurations,
                        onPresetClick = { minutes ->
                            HapticManager.performTap(hapticFeedback)
                            handleSleepTimerPresetSelection(minutes, onStartTimer, onDismiss)
                        },
                    )

                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))

                    // Auto-sleep timer section
                    Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                // One TalkBack stop announcing "switch, on/off" instead of a row plus a separate Switch.
                                .toggleable(
                                    value = autoSleepEnabled,
                                    role = androidx.compose.ui.semantics.Role.Switch,
                                    onValueChange = onAutoSleepToggle,
                                ).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            Icons.Filled.Bedtime,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.auto_sleep_timer_title),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(R.string.auto_sleep_timer_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoSleepEnabled,
                            onCheckedChange = null,
                        )
                    }

                    if (autoSleepEnabled) {
                        // Rows of three equal chips like the presets above; empty cells keep the last row aligned.
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(15, 30, 45, 60, 90).chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { minutes ->
                                        FilterChip(
                                            selected = minutes == autoSleepMinutes,
                                            onClick = {
                                                HapticManager.performTap(hapticFeedback)
                                                onAutoSleepMinutesChange(minutes)
                                            },
                                            label = {
                                                Text(
                                                    pluralStringResource(R.plurals.durationMinutesFull, minutes, minutes),
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                is SleepTimerState.Active -> {
                    // Show countdown
                    ActiveTimerContent(
                        timeText =
                            stringResource(
                                R.string.sleep_timer_active,
                                formatSleepTimerRemaining(currentState.remainingSeconds),
                            ),
                        detailsText =
                            stringResource(
                                R.string.sleepTimerStopsAt,
                                formatSleepTimerStopAt(currentState.remainingSeconds),
                                formatSleepTimerRemaining(currentState.remainingSeconds),
                            ),
                        progressFraction =
                            (
                                currentState.remainingSeconds.toFloat() /
                                    currentState.initialSeconds.coerceAtLeast(1).toFloat()
                            ).coerceIn(0f, 1f),
                        onCancelTimer = onCancelTimer,
                        onDismiss = onDismiss,
                    )
                }

                is SleepTimerState.EndOfChapter -> {
                    // Show End of Chapter status
                    ActiveTimerContent(
                        timeText =
                            stringResource(
                                R.string.sleep_timer_end_of_chapter,
                                stringResource(R.string.endOfChapterLabel),
                            ),
                        onCancelTimer = onCancelTimer,
                        onDismiss = onDismiss,
                    )
                }

                is SleepTimerState.EndOfTrack -> {
                    ActiveTimerContent(
                        timeText =
                            stringResource(
                                R.string.sleep_timer_end_of_track,
                                if (currentState.fallbackFromChapter) {
                                    stringResource(R.string.endOfTrackFallbackLabel)
                                } else {
                                    stringResource(R.string.endOfTrackLabel)
                                },
                            ),
                        onCancelTimer = onCancelTimer,
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

internal val DEFAULT_SLEEP_TIMER_PRESET_DURATIONS: List<Int> = listOf(5, 10, 15, 30, 45, 60)

/**
 * Extracted to keep click behavior deterministic and unit-testable without Compose runtime.
 */
internal fun handleSleepTimerPresetSelection(
    minutes: Int,
    onStartTimer: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    onStartTimer(minutes)
    onDismiss()
}

@Composable
private fun SleepTimerPresetChips(
    durations: List<Int>,
    onPresetClick: (Int) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxItemsInEachRow = 3,
    ) {
        durations.forEach { minutes ->
            AssistChip(
                onClick = { onPresetClick(minutes) },
                label = {
                    Text(
                        pluralStringResource(
                            R.plurals.durationMinutesFull,
                            minutes,
                            minutes,
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ActiveTimerContent(
    timeText: String,
    detailsText: String? = null,
    progressFraction: Float? = null,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
    ) {
        if (progressFraction != null) {
            Box(
                modifier = Modifier.size(96.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularWavyProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.size(96.dp),
                    stroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(6.dp),
                    trackStroke =
                        com.jabook.app.jabook.compose.designsystem.component
                            .wavyStroke(6.dp),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Icon(
                    imageVector = Icons.Filled.Timer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Text(
            text = stringResource(R.string.timerActive),
            style = MaterialTheme.typography.titleMedium,
        )

        Text(
            text = timeText,
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.primary,
        )

        Text(
            text = stringResource(R.string.playbackWillStopAutomatically),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!detailsText.isNullOrBlank()) {
            Text(
                text = detailsText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                onCancelTimer()
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(0.7f),
        ) {
            Text(stringResource(R.string.cancelTimer))
        }
    }
}

/** Clock dialog in the app theme (the platform one is grey and ignores it). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StopAtTimeDialog(
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    val now = remember { LocalDateTime.now() }
    val state =
        rememberTimePickerState(
            initialHour = now.hour,
            initialMinute = now.minute,
            is24Hour = DateFormat.is24HourFormat(LocalContext.current),
        )
    var typing by rememberSaveable { mutableStateOf(false) }
    val displayMode = if (typing) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { TimePickerDialogDefaults.Title(displayMode) },
        modeToggleButton = {
            TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = { typing = !typing },
                displayMode = displayMode,
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) { Text(stringResource(R.string.done)) }
        },
    ) {
        if (typing) TimeInput(state) else TimePicker(state)
    }
}
