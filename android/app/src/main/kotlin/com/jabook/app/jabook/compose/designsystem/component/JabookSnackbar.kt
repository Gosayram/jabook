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

package com.jabook.app.jabook.compose.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import kotlinx.coroutines.launch

/**
 * Shows messages on the app-wide host (above navigation) from the app's own scope, so a message survives its screen
 * leaving - e.g. "signed in" right before going back, which a screen scope would cancel with the screen.
 */
public class AppSnackbar(
    private val hostState: SnackbarHostState,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    public fun show(
        message: String,
        isError: Boolean = false,
    ) {
        scope.launch { hostState.showSnackbar(JabookSnackbarVisuals(message = message, isError = isError)) }
    }
}

public val LocalAppSnackbar: androidx.compose.runtime.ProvidableCompositionLocal<AppSnackbar?> =
    staticCompositionLocalOf { null }

/** A message styled as an error (error container and icon); plain [SnackbarHostState.showSnackbar] is neutral. */
public data class JabookSnackbarVisuals(
    override val message: String,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Long,
    val isError: Boolean = false,
) : SnackbarVisuals

/** Snackbar host that draws [JabookSnackbar]. */
@Composable
public fun JabookSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data -> JabookSnackbar(data) }
}

/**
 * The app's snackbar: a tonal card in the current theme (light, dark, AMOLED, wallpaper colors, winter look) with
 * the primary color on its action. The stock one is an inverse-surface bar - a dark slab on a light screen and a
 * light one on a dark screen - that reads as a system message.
 */
@Composable
public fun JabookSnackbar(
    data: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isError = (data.visuals as? JabookSnackbarVisuals)?.isError == true
    val accent = if (isError) colors.error else colors.primary
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isError) colors.errorContainer else colors.surfaceContainerHighest,
        contentColor = if (isError) colors.onErrorContainer else colors.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
        modifier =
            modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.height(IntrinsicSize.Min).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Accent stripe in the theme's primary (error for errors): reads as the app's own, not a system bar.
            Box(
                Modifier
                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
                    .fillMaxHeight()
                    .width(4.dp)
                    .background(accent, RoundedCornerShape(2.dp)),
            )
            Spacer(Modifier.width(12.dp))
            if (isError) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = data.visuals.message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(vertical = 14.dp),
            )
            data.visuals.actionLabel?.let { label ->
                TextButton(onClick = data::performAction) {
                    Text(label, color = accent, style = MaterialTheme.typography.labelLarge)
                }
            }
            if (data.visuals.withDismissAction) {
                IconButton(onClick = data::dismiss) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close))
                }
            }
            Spacer(Modifier.width(if (data.visuals.actionLabel == null && !data.visuals.withDismissAction) 16.dp else 6.dp))
        }
    }
}
