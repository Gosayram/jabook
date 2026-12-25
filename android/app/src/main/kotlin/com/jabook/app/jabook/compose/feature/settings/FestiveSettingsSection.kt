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

package com.jabook.app.jabook.compose.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.feature.festive.FestiveMode
import com.jabook.app.jabook.compose.feature.festive.FestiveSeasonProfile
import com.jabook.app.jabook.compose.feature.festive.FestiveViewModel
import com.jabook.app.jabook.compose.feature.festive.FestiveWindow
import java.time.format.DateTimeFormatter

/** Winter holiday look: Auto / On / Off, the season for Auto, and the snow, garland and colors switches. */
@Composable
internal fun FestiveSettingsSection(
    viewModel: FestiveViewModel,
    contentPadding: Dp,
    itemSpacing: Dp,
    smallSpacing: Dp,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val help =
        when (state.mode) {
            FestiveMode.AUTO -> {
                val (from, to) = state.profile.window.labels()
                stringResource(
                    R.string.festiveHelpAuto,
                    from,
                    to,
                    stringResource(if (state.active) R.string.festiveNowOn else R.string.festiveNowOff),
                )
            }
            FestiveMode.ALWAYS -> stringResource(R.string.festiveHelpAlways)
            FestiveMode.OFF -> stringResource(R.string.festiveHelpOff)
        }
    SettingsItemWithContent(title = stringResource(R.string.festiveTitle), subtitle = help) {
        FestiveModeSelector(mode = state.mode, onSelect = viewModel::setMode, modifier = Modifier.padding(top = smallSpacing))
    }

    if (state.mode == FestiveMode.AUTO) {
        var menuOpen by rememberSaveable { mutableStateOf(false) }
        val detected = stringResource(state.detectedProfile.titleRes())
        Box {
            SettingsItem(
                title = stringResource(R.string.festiveSeason),
                subtitle =
                    state.chosenProfile?.let { stringResource(it.titleRes()) } ?: stringResource(R.string.festiveSeasonDetect, detected),
                onClick = { menuOpen = true },
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.festiveSeasonDetect, detected)) },
                    onClick = {
                        viewModel.setSeason(null)
                        menuOpen = false
                    },
                )
                FestiveSeasonProfile.entries.forEach { profile ->
                    val (from, to) = profile.window.labels()
                    DropdownMenuItem(
                        text = { Text("${stringResource(profile.titleRes())} · $from – $to") },
                        onClick = {
                            viewModel.setSeason(profile)
                            menuOpen = false
                        },
                    )
                }
            }
        }
    }

    if (state.mode != FestiveMode.OFF) {
        SettingsSwitchItem(
            title = stringResource(R.string.festiveSnow),
            subtitle = stringResource(R.string.festiveSnowDesc),
            checked = state.snowEnabled,
            onCheckedChange = viewModel::setSnow,
            contentPadding = contentPadding,
            itemSpacing = itemSpacing,
            smallSpacing = smallSpacing,
        )
        SettingsSwitchItem(
            title = stringResource(R.string.festiveLights),
            subtitle = stringResource(R.string.festiveLightsDesc),
            checked = state.lightsEnabled,
            onCheckedChange = viewModel::setLights,
            contentPadding = contentPadding,
            itemSpacing = itemSpacing,
            smallSpacing = smallSpacing,
        )
        SettingsSwitchItem(
            title = stringResource(R.string.festiveColors),
            subtitle = stringResource(R.string.festiveColorsDesc),
            checked = state.colorsEnabled,
            onCheckedChange = viewModel::setColors,
            contentPadding = contentPadding,
            itemSpacing = itemSpacing,
            smallSpacing = smallSpacing,
        )
    }
}

/** Material 3 Expressive connected button group: the checked button morphs into a pill. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FestiveModeSelector(
    mode: FestiveMode,
    onSelect: (FestiveMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options =
        listOf(
            Triple(FestiveMode.AUTO, R.string.festiveModeAuto, Icons.Filled.AutoMode),
            Triple(FestiveMode.ALWAYS, R.string.festiveModeOn, Icons.Filled.AcUnit),
            Triple(FestiveMode.OFF, R.string.festiveModeOff, Icons.Filled.Block),
        )
    ConnectedChoiceRow(options = options, selected = mode, onSelect = onSelect, modifier = modifier)
}

/**
 * One of a few options as an M3 Expressive connected button group (a radio group: tapping the selected one keeps
 * it). Each option is (value, label, icon).
 */
@Composable
internal fun <T> ConnectedChoiceRow(
    options: List<Triple<T, Int, ImageVector>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Fits any width (narrow phones, large font or display size, tablets): the icons go when a button gets too
    // narrow to show them with the label, and the label shrinks to the size that fits instead of being cut off.
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val perButton = maxWidth / options.size
        val showIcons = perButton >= MIN_BUTTON_WIDTH_WITH_ICON
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            options.forEachIndexed { index, (value, label, icon: ImageVector) ->
                ToggleButton(
                    checked = selected == value,
                    // A second tap on the checked option keeps it (a radio group, not a toggle).
                    onCheckedChange = { if (it) onSelect(value) },
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    shapes =
                        when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                    contentPadding =
                        androidx.compose.foundation.layout
                            .PaddingValues(horizontal = 8.dp),
                ) {
                    if (showIcons) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
                        androidx.compose.foundation.layout
                            .Spacer(Modifier.size(6.dp))
                    }
                    val style = androidx.compose.material3.LocalTextStyle.current
                    androidx.compose.foundation.text.BasicText(
                        text = stringResource(label),
                        maxLines = 1,
                        // Last resort when even the min size does not fit: an ellipsis, not a word cut mid-letter.
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = style.copy(color = androidx.compose.material3.LocalContentColor.current),
                        autoSize =
                            androidx.compose.foundation.text.TextAutoSize.StepBased(
                                minFontSize = MIN_LABEL_FONT,
                                maxFontSize = style.fontSize,
                            ),
                    )
                }
            }
        }
    }
}

/** Below this per-button width a connected choice keeps only its label. */
private val MIN_BUTTON_WIDTH_WITH_ICON = 128.dp

/** Labels shrink down to this before they would be cut (11 sp still cut "Системная" at font scale 1.3 on 360 dp). */
private val MIN_LABEL_FONT = 8.sp

private fun FestiveSeasonProfile.titleRes(): Int =
    when (this) {
        FestiveSeasonProfile.CIS -> R.string.festiveSeasonCis
        FestiveSeasonProfile.WORLD -> R.string.festiveSeasonWorld
        FestiveSeasonProfile.CHRISTMAS -> R.string.festiveSeasonChristmas
    }

/** "1 дек." / "Dec 1" in the current locale. */
@Composable
private fun FestiveWindow.labels(): Pair<String, String> {
    val locale = LocalConfiguration.current.locales[0]
    val format = DateTimeFormatter.ofPattern(if (locale.language == "ru") "d MMM" else "MMM d", locale)
    return start.format(format) to end.format(format)
}
