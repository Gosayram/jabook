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

package com.jabook.app.jabook.compose.feature

import androidx.annotation.StringRes
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.domain.model.AppError
import java.io.IOException

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403

/** Text for the user; [AppError.message] is technical English and only for logs. */
@StringRes
internal fun AppError.userMessageRes(): Int =
    when {
        this is AppError.NetworkError.HttpError && (code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN) ->
            R.string.siteRefusedRequest
        this is AppError.NetworkError.HttpError -> R.string.serverError
        this is AppError.NetworkError || cause is IOException -> R.string.networkErrorCheckConnection
        this is AppError.AuthError -> R.string.authorizationRequired
        else -> R.string.failedToLoadData
    }
