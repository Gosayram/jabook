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
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.jabook.app.jabook.R

private val audioReadPermission: String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun hasAudioReadAccess(context: Context): Boolean =
    Environment.isExternalStorageManager() ||
        context.checkSelfPermission(audioReadPermission) == PackageManager.PERMISSION_GRANTED

/**
 * Runs a library scan action only with audio read access. The scanner reads folders by path, and
 * without READ_MEDIA_AUDIO (or "all files") the system hides every audio file, so a scan
 * silently found 0 books. Missing access is requested first (from this user action); on denial
 * the action still runs (app-owned files stay visible) and a toast explains the empty result.
 */
@Composable
internal fun rememberWithAudioReadAccess(): (action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<() -> Unit>(1) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(context, R.string.storagePermissionRequired, Toast.LENGTH_LONG).show()
            }
            pending[0]?.invoke()
            pending[0] = null
        }
    return remember(context) {
        { action ->
            if (hasAudioReadAccess(context)) {
                action()
            } else {
                pending[0] = action
                launcher.launch(audioReadPermission)
            }
        }
    }
}
