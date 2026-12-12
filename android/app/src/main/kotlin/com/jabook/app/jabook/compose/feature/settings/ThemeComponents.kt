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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.theme.getAllAccentSwatches
import com.jabook.app.jabook.compose.core.util.ContrastPolicy
import com.jabook.app.jabook.compose.data.model.AppTheme

/** One segmented row (like the language picker): the choice applies at once, so the app itself is the preview. */
@Composable
internal fun ThemeSelector(
    selectedTheme: AppTheme,
    onThemeSelected: (AppTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options =
        listOf(
            Triple(AppTheme.SYSTEM, R.string.themeSystemShort, Icons.Filled.BrightnessAuto),
            Triple(AppTheme.LIGHT, R.string.light, Icons.Filled.LightMode),
            Triple(AppTheme.DARK, R.string.dark, Icons.Filled.DarkMode),
            Triple(AppTheme.AMOLED, R.string.themeAmoledShort, Icons.Filled.Contrast),
        )
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth().padding(top = 8.dp)) {
        options.forEachIndexed { index, (theme, labelRes, icon) ->
            val selected = theme == selectedTheme
            SegmentedButton(
                selected = selected,
                onClick = { onThemeSelected(theme) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {
                    SegmentedButtonDefaults.Icon(active = selected) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(SegmentedButtonDefaults.IconSize))
                    }
                },
                label = { Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FontSelector(
    selectedFont: com.jabook.app.jabook.compose.data.model.AppFont,
    onFontSelected: (com.jabook.app.jabook.compose.data.model.AppFont) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val fonts = com.jabook.app.jabook.compose.data.model.AppFont.entries

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = selectedFont.displayName,
            onValueChange = {},
            readOnly = true,
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(
                        type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                        enabled = true,
                    ),
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            fonts.forEach { font ->
                DropdownMenuItem(
                    text = { Text(font.displayName) },
                    modifier = Modifier.semantics { if (selectedFont == font) selected = true },
                    onClick = {
                        onFontSelected(font)
                        expanded = false
                    },
                    leadingIcon =
                        if (selectedFont == font) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                )
                            }
                        } else {
                            null
                        },
                )
            }
        }
    }
}

@Composable
internal fun AccentSwatchSelector(
    selectedIndex: Int,
    onSwatchSelected: (Int) -> Unit,
) {
    // Localized color names for a11y; falls back to the curated English name
    val swatchNames = stringArrayResource(R.array.accentSwatchNames)
    // Index 0 means "flavor branding", not a fixed colour: show the colour the app really uses.
    val context = androidx.compose.ui.platform.LocalContext.current
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val defaultColor =
        com.jabook.app.jabook.ui.theme.brandPrimary(
            isBetaFlavor =
                com.jabook.app.jabook.ui.theme
                    .isBetaFlavorPackage(context.packageName),
            darkTheme = darkTheme,
        )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        getAllAccentSwatches().forEachIndexed { index, swatch ->
            val isSelected = index == selectedIndex
            val swatchColor = if (index == 0) defaultColor else swatch.primary
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .background(
                            color = swatchColor,
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ).then(
                            if (isSelected) {
                                Modifier.border(
                                    width = 3.dp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                )
                            } else {
                                Modifier.border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                )
                            },
                        ).selectable(
                            selected = isSelected,
                            onClick = { onSwatchSelected(index) },
                            role = Role.RadioButton,
                        ).semantics {
                            contentDescription = swatchNames.getOrElse(index) { swatch.name }
                        },
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = ContrastPolicy.preferredOnColor(swatchColor),
                    )
                }
            }
        }
    }
}
