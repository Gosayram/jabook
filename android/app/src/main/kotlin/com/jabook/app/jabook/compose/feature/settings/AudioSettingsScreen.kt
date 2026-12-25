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

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.AudioPlayerService
import com.jabook.app.jabook.audio.processors.DRCLevel
import com.jabook.app.jabook.audio.processors.EqualizerPreset
import com.jabook.app.jabook.audio.processors.NoiseGateLevel
import com.jabook.app.jabook.audio.processors.NoiseReductionLevel
import com.jabook.app.jabook.audio.processors.SpeechCompressorLevel
import com.jabook.app.jabook.audio.processors.VolumeBoostLevel
import com.jabook.app.jabook.audio.processors.labelRes
import com.jabook.app.jabook.compose.core.navigation.NavigationClickGuard
import com.jabook.app.jabook.compose.core.theme.LocalJabookMotionScheme
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.designsystem.component.WavySlider
import java.util.Locale
import kotlin.math.ln

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
public fun AudioSettingsScreen(
    onNavigateUp: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val windowSizeClass = LocalWindowSizeClass.current
    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)
    val smallSpacing = AdaptiveUtils.getSmallSpacingOrDefault(windowSizeClass)

    val protoSettings by viewModel.protoSettings.collectAsStateWithLifecycle()
    val selectedEqPreset =
        remember(protoSettings.equalizerPreset) {
            runCatching {
                EqualizerPreset.valueOf(protoSettings.equalizerPreset.ifBlank { EqualizerPreset.DEFAULT.name })
            }.getOrDefault(EqualizerPreset.DEFAULT)
        }

    val navigationClickGuard = remember { NavigationClickGuard() }
    val safeNavigateUp = dropUnlessResumed { navigationClickGuard.run(onNavigateUp) }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        // TopAppBar applies statusBars insets itself; zeroed to avoid double inset under NavigationSuiteScaffold.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.audioSettingsTitle)) },
                navigationIcon = {
                    IconButton(onClick = { safeNavigateUp() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .verticalScroll(rememberScrollState()),
        ) {
            // Equalizer
            SettingsSection(
                title = stringResource(R.string.equalizer_section_title),
                contentPadding = contentPadding,
                itemSpacing = itemSpacing,
            )

            SettingsItemWithContent(
                title = stringResource(R.string.equalizer_preset_title),
                subtitle = stringResource(R.string.equalizer_preset_desc),
            ) {
                // Wrapped, not scrolled: inside a ListItem the scroll row got its full width and was clipped, never
                // scrolled (10 of 13 presets unreachable, "Aggressive" cut off).
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqualizerPreset.entries.filter { it == it.listed }.forEach { preset ->
                        FilterChip(
                            selected = selectedEqPreset.listed == preset,
                            onClick = { viewModel.updateEqualizerPreset(preset.name) },
                            label = {
                                Text(
                                    text =
                                        stringResource(preset.labelRes),
                                )
                            },
                            modifier =
                                Modifier.semantics {
                                    role = Role.Checkbox
                                    selected = selectedEqPreset.listed == preset
                                },
                        )
                    }
                }
            }

            if (selectedEqPreset == EqualizerPreset.CUSTOM) {
                CustomEqBandsSliders(
                    viewModel = viewModel,
                    contentPadding = contentPadding,
                    itemSpacing = itemSpacing,
                )
            } else {
                EQCurveVisualizer(
                    bands = selectedEqPreset.bandGainsMb,
                    preampDb = selectedEqPreset.effectivePreamp() / 100f,
                    modifier = Modifier.padding(horizontal = contentPadding).padding(bottom = 24.dp),
                )
            }

            // Audio DSP levels
            SettingsSection(
                title = stringResource(R.string.audioEnhancementTitle),
                contentPadding = contentPadding,
                itemSpacing = itemSpacing,
            )

            val selectedVolumeBoost =
                remember(protoSettings.volumeBoostLevel) {
                    runCatching { VolumeBoostLevel.valueOf(protoSettings.volumeBoostLevel) }.getOrDefault(VolumeBoostLevel.Off)
                }
            SettingsItemWithContent(title = stringResource(R.string.volumeBoostTitle)) {
                ChipRow(
                    current = selectedVolumeBoost.name,
                    options =
                        listOf(
                            VolumeBoostLevel.Off.name to stringResource(R.string.audio_level_off),
                            VolumeBoostLevel.Boost50.name to stringResource(R.string.volumeBoostPercent, 50),
                            VolumeBoostLevel.Boost100.name to stringResource(R.string.volumeBoostPercent, 100),
                            VolumeBoostLevel.Boost200.name to stringResource(R.string.volumeBoostPercent, 200),
                            VolumeBoostLevel.Auto.name to stringResource(R.string.autoLabel),
                        ),
                    onSelect = { viewModel.updateAudioSettings(volumeBoost = it) },
                )
            }

            SettingsSwitchItem(
                title = stringResource(R.string.speechEnhancerTitle),
                subtitle = stringResource(R.string.speechEnhancerDescription),
                checked = protoSettings.speechEnhancer,
                onCheckedChange = { viewModel.updateAudioSettings(speechEnhancer = it) },
                contentPadding = contentPadding,
                itemSpacing = itemSpacing,
                smallSpacing = smallSpacing,
            )

            SettingsSwitchItem(
                title = stringResource(R.string.autoVolumeLevelingTitle),
                subtitle = stringResource(R.string.autoVolumeLevelingDescription),
                checked = protoSettings.autoVolumeLeveling,
                onCheckedChange = { viewModel.updateAudioSettings(autoVolumeLeveling = it) },
                contentPadding = contentPadding,
                itemSpacing = itemSpacing,
                smallSpacing = smallSpacing,
            )

            val selectedDrcLevel =
                remember(protoSettings.drcLevel) {
                    runCatching { DRCLevel.valueOf(protoSettings.drcLevel) }.getOrDefault(DRCLevel.Off)
                }
            SettingsItemWithContent(
                title = stringResource(R.string.drcLevelTitle),
                subtitle = stringResource(R.string.drc_level_desc),
            ) {
                LevelChipRow(
                    current = selectedDrcLevel.name,
                    options = DRCLevel.entries.map { it.name },
                    labels =
                        mapOf(
                            "Off" to R.string.audio_level_off,
                            "Gentle" to R.string.audio_level_gentle,
                            "Medium" to R.string.audio_level_medium,
                            "Strong" to R.string.audio_level_strong,
                        ),
                    onSelect = { viewModel.updateAudioSettings(drcLevel = it) },
                )
            }

            val selectedSpeechCompressorLevel =
                remember(protoSettings.speechCompressorLevel) {
                    runCatching { SpeechCompressorLevel.valueOf(protoSettings.speechCompressorLevel) }
                        .getOrDefault(SpeechCompressorLevel.Off)
                }
            SettingsItemWithContent(
                title = stringResource(R.string.speech_compressor_title),
                subtitle = stringResource(R.string.speech_compressor_desc),
            ) {
                LevelChipRow(
                    current = selectedSpeechCompressorLevel.name,
                    options = SpeechCompressorLevel.entries.map { it.name },
                    labels =
                        mapOf(
                            "Off" to R.string.audio_level_off,
                            "Gentle" to R.string.audio_level_gentle,
                            "Moderate" to R.string.audio_level_moderate,
                            "Aggressive" to R.string.audio_level_aggressive,
                        ),
                    onSelect = { viewModel.updateAudioSettings(speechCompressorLevel = it) },
                )
            }

            val selectedNoiseGateLevel =
                remember(protoSettings.noiseGateLevel) {
                    runCatching { NoiseGateLevel.valueOf(protoSettings.noiseGateLevel) }.getOrDefault(NoiseGateLevel.Off)
                }
            SettingsItemWithContent(
                title = stringResource(R.string.noise_gate_title),
                subtitle = stringResource(R.string.noise_gate_desc),
            ) {
                LevelChipRow(
                    current = selectedNoiseGateLevel.name,
                    options = NoiseGateLevel.entries.map { it.name },
                    labels =
                        mapOf(
                            "Off" to R.string.audio_level_off,
                            "Light" to R.string.audio_level_light,
                            "Medium" to R.string.audio_level_medium,
                            "Strong" to R.string.audio_level_strong,
                        ),
                    onSelect = { viewModel.updateAudioSettings(noiseGateLevel = it) },
                )
            }

            val selectedNoiseReduction =
                remember(protoSettings.noiseReductionLevel) {
                    runCatching { NoiseReductionLevel.valueOf(protoSettings.noiseReductionLevel) }
                        .getOrDefault(NoiseReductionLevel.Off)
                }
            SettingsItemWithContent(
                title = stringResource(R.string.noise_reduction_ai_title),
                subtitle = stringResource(R.string.noise_reduction_ai_desc),
            ) {
                LevelChipRow(
                    current = selectedNoiseReduction.name,
                    options = NoiseReductionLevel.entries.map { it.name },
                    labels =
                        mapOf(
                            "Off" to R.string.audio_level_off,
                            "Light" to R.string.audio_level_light,
                            "Strong" to R.string.audio_level_strong,
                        ),
                    onSelect = { viewModel.updateAudioSettings(noiseReductionLevel = it) },
                )
            }

            SettingsSwitchItem(
                title = stringResource(R.string.crossfeed_title),
                subtitle = stringResource(R.string.crossfeed_desc),
                checked = protoSettings.crossfeed,
                onCheckedChange = { viewModel.updateAudioSettings(crossfeed = it) },
                contentPadding = contentPadding,
                itemSpacing = itemSpacing,
                smallSpacing = smallSpacing,
            )

            // The player draws the visualizer on wide screens only
            if (windowSizeClass != null && windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact) {
                VisualizerItem(mode = protoSettings.audioVisualizerMode, onSelect = viewModel::updateVisualizerMode)
            }

            SystemAudioEffectsItem()

            Spacer(modifier = Modifier.padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun LevelChipRow(
    current: String,
    options: List<String>,
    labels: Map<String, Int>,
    onSelect: (String) -> Unit,
) {
    ChipRow(current, options.map { it to stringResource(labels.getValue(it)) }, onSelect)
}

/** The visualizer reads the played sound through the microphone permission, asked for on the first choice. */
@Composable
private fun VisualizerItem(
    mode: Int,
    onSelect: (Int) -> Unit,
) {
    val context = LocalContext.current
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Toast.makeText(context, R.string.audioVisualizerPermissionHint, Toast.LENGTH_LONG).show()
        }
    SettingsItemWithContent(
        title = stringResource(R.string.visualizerStyleTitle),
        subtitle = stringResource(R.string.visualizerStyleDesc),
    ) {
        ChipRow(
            current = mode.toString(),
            // The order is the stored value, see PlayerVisualizerSection
            options =
                listOf(
                    R.string.visualizerWave,
                    R.string.visualizerBars,
                    R.string.visualizerCircle,
                    R.string.visualizerMinimal,
                ).mapIndexed { index, label -> index.toString() to stringResource(label) },
            onSelect = {
                onSelect(it.toInt())
                val permission = Manifest.permission.RECORD_AUDIO
                if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                    permissionLauncher.launch(permission)
                }
            },
        )
    }
}

@Composable
private fun ChipRow(
    current: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (option, label) ->
            FilterChip(
                selected = current == option,
                onClick = { onSelect(option) },
                label = {
                    Text(label)
                },
                modifier =
                    Modifier.semantics {
                        role = Role.Checkbox
                        selected = current == option
                    },
            )
        }
    }
}

@Composable
private fun EQCurveVisualizer(
    bands: IntArray,
    preampDb: Float,
    modifier: Modifier = Modifier,
) {
    val motionScheme = LocalJabookMotionScheme.current
    val frequencies = remember { floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f) }
    val bandX =
        remember {
            val logs = frequencies.map { ln(it) }
            val lmin = logs.min()
            val lrange = logs.max() - lmin
            logs.map { (it - lmin) / lrange }
        }
    val freqLabels = remember { arrayOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k") }
    val gridDbs = remember { floatArrayOf(-12f, -6f, 0f, 6f, 12f) }

    val targetDbs = remember(bands, preampDb) { bands.map { it / 100f + preampDb } }

    val animatedDbs =
        targetDbs.mapIndexed { i, target ->
            animateFloatAsState(
                targetValue = target,
                animationSpec = motionScheme.defaultEffectsSpec(),
                label = "eq_band_$i",
            ).value
        }

    val accentColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val textMeasurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val tooltipStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onPrimary)
    val onAccentColor = MaterialTheme.colorScheme.onPrimary
    var selectedBand by rememberSaveable { mutableStateOf(-1) }

    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(200.dp)
                .pointerInput(bands) {
                    detectTapGestures { offset ->
                        val pl = 48.dp.toPx()
                        val pr = 16.dp.toPx()
                        val drawW = size.width - pl - pr
                        var nearest = -1
                        var nearestD = Float.MAX_VALUE
                        for (i in bandX.indices) {
                            val x = pl + bandX[i] * drawW
                            val d = kotlin.math.abs(offset.x - x)
                            if (d < nearestD) {
                                nearestD = d
                                nearest = i
                            }
                        }
                        selectedBand = if (nearestD < 30.dp.toPx()) nearest else -1
                    }
                },
    ) {
        val pl = 48.dp.toPx()
        val pr = 16.dp.toPx()
        val pt = 24.dp.toPx()
        val pb = 34.dp.toPx()
        val drawW = size.width - pl - pr
        val drawH = size.height - pt - pb

        for (db in gridDbs) {
            val y = pt + (1f - (db + 12f) / 24f) * drawH
            drawLine(gridColor, Offset(pl, y), Offset(size.width - pr, y), 1f)
            val label = if (db > 0) "+${db.toInt()}" else db.toInt().toString()
            val layout = textMeasurer.measure(label, axisStyle)
            drawText(layout, topLeft = Offset(pl - layout.size.width - 4.dp.toPx(), y - layout.size.height / 2f))
        }

        val zeroY = pt + (1f - (0f + 12f) / 24f) * drawH
        drawLine(gridColor.copy(alpha = 0.6f), Offset(pl, zeroY), Offset(size.width - pr, zeroY), 1.5f)

        for (i in animatedDbs.indices) {
            val x = pl + bandX[i] * drawW
            drawLine(gridColor, Offset(x, pt + drawH), Offset(x, pt + drawH + 4.dp.toPx()), 1f)
            val layout = textMeasurer.measure(freqLabels[i], axisStyle)
            drawText(layout, topLeft = Offset(x - layout.size.width / 2f, pt + drawH + 6.dp.toPx()))
        }

        val points =
            animatedDbs.mapIndexed { i, db ->
                Offset(pl + bandX[i] * drawW, pt + (1f - (db + 12f) / 24f) * drawH)
            }

        if (points.size >= 2) {
            val path = Path()
            path.moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                val cx = (points[i - 1].x + points[i].x) / 2f
                path.cubicTo(cx, points[i - 1].y, cx, points[i].y, points[i].x, points[i].y)
            }
            drawPath(path, accentColor, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }

        for (p in points) drawCircle(accentColor, 3.5.dp.toPx(), p)

        if (selectedBand in points.indices) {
            val pt2 = points[selectedBand]
            val freq = frequencies[selectedBand].toInt()
            val db = animatedDbs[selectedBand]
            val tooltip = "${if (freq >= 1000) "${freq / 1000} kHz" else "$freq Hz"}\n${String.format(Locale.US, "%.1f dB", db)}"
            val tl = textMeasurer.measure(tooltip, tooltipStyle)
            val tw = tl.size.width + 12.dp.toPx()
            val th = tl.size.height + 8.dp.toPx()
            val tx = (pt2.x - tw / 2f).coerceIn(4.dp.toPx(), size.width - tw - 4.dp.toPx())
            val ty = (pt2.y - th - 10.dp.toPx()).coerceAtLeast(4.dp.toPx())
            drawRoundRect(accentColor, Offset(tx, ty), Size(tw, th), CornerRadius(6.dp.toPx()))
            drawText(tl, topLeft = Offset(tx + 6.dp.toPx(), ty + 4.dp.toPx()))
            drawCircle(accentColor, 6.dp.toPx(), pt2)
            drawCircle(onAccentColor, 2.5.dp.toPx(), pt2)
        }
    }
}

@Composable
private fun CustomEqBandsSliders(
    viewModel: SettingsViewModel,
    contentPadding: androidx.compose.ui.unit.Dp,
    itemSpacing: androidx.compose.ui.unit.Dp,
) {
    val rawBands by viewModel.customEqBands.collectAsStateWithLifecycle()
    // ponytail: Rhythm legacy 5→10 pad (CSV levels.split migration)
    val customBands = remember(rawBands) { if (rawBands.size == 5) List(10) { i -> if (i < 5) rawBands[i] else 0 } else rawBands }
    val bandFrequencies = remember { listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k") }
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }

    Text(
        text = stringResource(R.string.equalizer_custom_bands_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = contentPadding),
    )

    for ((index, freqLabel) in bandFrequencies.withIndex()) {
        CustomEqSliderRow(
            index = index,
            label = freqLabel,
            bands = customBands,
            onBandChanged = { newMb ->
                val updated =
                    customBands.toMutableList().apply {
                        if (index < size) set(index, newMb) else add(index, newMb)
                    }
                viewModel.updateCustomEqBands(updated)
                viewModel.updateEqualizerPreset(EqualizerPreset.CUSTOM.name)
            },
            contentPadding = contentPadding,
        )
    }

    Spacer(modifier = Modifier.size(itemSpacing))

    Button(
        onClick = { showSaveDialog = true },
        modifier = Modifier.padding(horizontal = contentPadding),
    ) {
        Text(stringResource(R.string.equalizer_save_preset))
    }

    if (showSaveDialog) {
        var presetName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text(stringResource(R.string.equalizer_save_preset_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text(stringResource(R.string.equalizer_save_preset_dialog_hint)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    enabled = presetName.isNotBlank(),
                    onClick = {
                        if (presetName.isNotBlank()) {
                            val bands = customBands.take(10).ifEmpty { List(10) { 0 } }
                            val maxPositive = bands.maxOrNull() ?: 0
                            val preamp = if (maxPositive > 0) -maxPositive else 0
                            viewModel.saveEqPreset(presetName, bands, preamp)
                            showSaveDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.saveButtonText))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

@Composable
private fun CustomEqSliderRow(
    index: Int,
    label: String,
    bands: List<Int>,
    onBandChanged: (Int) -> Unit,
    contentPadding: androidx.compose.ui.unit.Dp,
) {
    val currentDb =
        remember(bands, index) {
            mutableFloatStateOf((bands.getOrNull(index) ?: 0) / 100f)
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label Hz",
            modifier = Modifier.widthIn(min = 56.dp),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            softWrap = false,
        )
        WavySlider(
            value = currentDb.floatValue,
            onValueChange = { newValue ->
                val rounded =
                    (kotlin.math.round(newValue / 0.5f) * 0.5f)
                        .coerceIn(-12f, 12f)
                currentDb.floatValue = rounded
            },
            onValueChangeFinished = {
                val mb = (currentDb.floatValue * 100).toInt()
                onBandChanged(mb)
            },
            valueRange = -12f..12f,
            steps = 23,
            modifier = Modifier.weight(1f),
            // EQ gain is bipolar: the wave grows from 0 dB in the middle.
            waveOrigin = 0f,
        )
        Text(
            text = String.format(Locale.getDefault(), "%.1f dB", currentDb.floatValue),
            modifier = Modifier.widthIn(min = 56.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Opens the device's audio effect panel (Dolby / Dolby Atmos, the vendor equalizer) for our playback session.
 * Hidden when no app on the device offers one.
 */
@Composable
private fun SystemAudioEffectsItem() {
    val context = LocalContext.current
    val intent =
        remember {
            Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_VOICE)
        }
    val available = remember { intent.resolveActivity(context.packageManager) != null }
    if (!available) return
    SettingsItem(
        title = stringResource(R.string.system_audio_effects_title),
        subtitle = stringResource(R.string.system_audio_effects_desc),
        onClick = {
            // The session of the playing book, so the panel adjusts our sound; 0 (global) before playback starts.
            val session = AudioPlayerService.activeAudioSessionId()
            runCatching { context.startActivity(Intent(intent).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)) }
        },
    )
}

/** Presets that sound the same share one chip; the old names stay valid in saved settings. */
private val EqualizerPreset.listed: EqualizerPreset
    get() =
        when (this) {
            EqualizerPreset.FLAT_RAW -> EqualizerPreset.FLAT
            EqualizerPreset.NIGHT_LISTENING -> EqualizerPreset.NIGHT
            else -> this
        }
