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

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jabook.app.jabook.R

/**
 * Standard confirmation dialog (title, body text, confirm + cancel buttons).
 *
 * @param title Dialog title
 * @param text Dialog body text
 * @param confirmLabel Label for the confirm button
 * @param onConfirm Called when the confirm button is clicked
 * @param onDismiss Called when the dialog is dismissed or cancel is clicked
 * @param destructive When true, the confirm button is rendered in error color
 * @param extraContent Optional composable rendered below the body text
 */
@Composable
public fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    extraContent: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(text)
                extraContent?.invoke()
            }
        },
        confirmButton = { DialogConfirmButton(text = confirmLabel, onClick = onConfirm, destructive = destructive) },
        dismissButton = { DialogDismissButton(onClick = onDismiss) },
    )
}

/**
 * A dialog's main action as a filled button - primary, or error for destructive actions - so the choice stands out
 * and the dialog reads as the app's own rather than a system prompt with two equal text links.
 */
@Composable
public fun DialogConfirmButton(
    text: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        colors =
            if (destructive) {
                ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
            } else {
                ButtonDefaults.buttonColors()
            },
    ) {
        Text(text)
    }
}

/** A dialog's cancel action (text button, so the main action keeps the weight). */
@Composable
public fun DialogDismissButton(
    onClick: () -> Unit,
    text: String = stringResource(R.string.cancel),
) {
    TextButton(onClick = onClick) { Text(text) }
}
