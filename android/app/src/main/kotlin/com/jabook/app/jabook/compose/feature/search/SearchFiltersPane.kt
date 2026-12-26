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

package com.jabook.app.jabook.compose.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.designsystem.component.WavyRangeSlider
import com.jabook.app.jabook.compose.domain.model.QualityFilter
import com.jabook.app.jabook.compose.domain.model.SearchFilters

/**
 * Side panel component for search filters on wide screens.
 *
 * This component is shown in the supporting pane of SupportingPaneScaffold on medium/expanded screens.
 * It provides filter controls for online search results.
 *
 * @param filters Current filter values
 * @param onApplyFilters Callback when filters are applied
 * @param onReset Callback to reset filters
 * @param onClose Closes the pane when it covers the whole screen (phones); null hides the button
 * @param modifier Modifier for the root composable
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun SearchFiltersPane(
    filters: SearchFilters,
    onApplyFilters: (SearchFilters) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    var minSeeders by remember(filters.minSeeders) { mutableStateOf(filters.minSeeders?.toString() ?: "") }
    val focusManager = LocalFocusManager.current
    var selectedQuality by remember(filters.qualityFilter) { mutableStateOf(filters.qualityFilter) }

    // Size range in MB (0 to 10GB)
    val maxFileSizeMB = 10000f
    var sizeRange by remember(filters.minSize, filters.maxSize) {
        val start = (filters.minSize ?: 0L) / (1024f * 1024f)
        val end = (filters.maxSize ?: (maxFileSizeMB * 1024 * 1024).toLong()) / (1024f * 1024f)
        mutableStateOf(start..end)
    }

    // imePadding: the keyboard covered Reset/Apply while typing the seeders count
    Column(modifier = modifier.fillMaxSize().imePadding()) {
        // Header
        Surface(
            modifier = Modifier.fillMaxWidth(),
            tonalElevation = 1.dp,
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        // full-screen pane on phones: keep the title out of the status bar
                        .statusBarsPadding()
                        .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.filters),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (onClose != null) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close))
                    }
                }
            }
        }

        HorizontalDivider()

        // Filter content
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Minimum Seeders
            Text(
                text = stringResource(R.string.minimumSeeders),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = minSeeders,
                onValueChange = { if (it.all { char -> char.isDigit() }) minSeeders = it },
                label = { Text(stringResource(R.string.count)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(8.dp))

            // Quality Filter
            Text(
                text = stringResource(R.string.searchQualityChipsTitle),
                style = MaterialTheme.typography.titleMedium,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QualityFilter.entries.forEach { quality ->
                    val isSelected = selectedQuality == quality
                    val label =
                        when (quality) {
                            QualityFilter.ALL -> stringResource(R.string.qualityAny)
                            QualityFilter.HIGH -> stringResource(R.string.qualityAtLeastHigh)
                            QualityFilter.STANDARD -> stringResource(R.string.qualityAtLeastStandard)
                            QualityFilter.LOW -> stringResource(R.string.qualityLow)
                        }
                    androidx.compose.material3.FilterChip(
                        selected = isSelected,
                        onClick = { selectedQuality = quality },
                        label = { Text(label) },
                        leadingIcon =
                            if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Size Range
            Text(
                text = stringResource(R.string.sizeRange),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "${formatSize(sizeRange.start)} - ${formatSize(sizeRange.endInclusive)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WavyRangeSlider(
                value = sizeRange,
                onValueChange = { sizeRange = it },
                valueRange = 0f..maxFileSizeMB,
                steps = 100, // Steps of ~100MB
            )
        }

        HorizontalDivider()

        // Action buttons
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    onReset()
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.resetButton))
            }
            Button(
                onClick = {
                    onApplyFilters(
                        SearchFilters(
                            minSeeders = minSeeders.toIntOrNull(),
                            // 0 = no lower bound; a stored 0 made the filter look active forever
                            minSize = (sizeRange.start * 1024 * 1024).toLong().takeIf { it > 0 },
                            maxSize =
                                if (sizeRange.endInclusive >= maxFileSizeMB) {
                                    null
                                } else {
                                    (sizeRange.endInclusive * 1024 * 1024).toLong()
                                },
                            qualityFilter = selectedQuality,
                        ),
                    )
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.applyButton))
            }
        }
    }
}

/** A slider value in MB as a localized size. */
@Composable
private fun formatSize(mb: Float): String = UiFormatters.formatFileSize((mb * 1024 * 1024).toLong(), LocalResources.current)
