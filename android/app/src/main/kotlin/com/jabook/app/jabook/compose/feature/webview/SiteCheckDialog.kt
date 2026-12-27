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

package com.jabook.app.jabook.compose.feature.webview

import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jabook.app.jabook.R

/**
 * Shows the RuTracker page that asks for a check (Cloudflare, captcha, sign-in) so the user can pass it by hand.
 * It closes by itself as soon as the site gives a normal page.
 */
@Composable
public fun SiteCheckDialog(viewModel: WebViewViewModel = hiltViewModel()) {
    val url by viewModel.siteCheckUrl.collectAsStateWithLifecycle()
    url?.let { key(it) { SiteCheckDialog(it, viewModel) } }
}

@Composable
private fun SiteCheckDialog(
    url: String,
    viewModel: WebViewViewModel,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(webView) {
        webView?.let {
            viewModel.syncCookiesToWebView(url)
            it.loadUrl(url)
        }
    }

    Dialog(
        onDismissRequest = { viewModel.closeSiteCheck() },
        // A tap outside must not lose a half-filled captcha or password
        properties =
            DialogProperties(
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            modifier =
                Modifier
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(16.dp)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(DIALOG_HEIGHT),
        ) {
            Column {
                Text(
                    text = stringResource(R.string.siteCheckTitle),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp),
                )
                Text(
                    text = stringResource(R.string.siteCheckText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                if (isLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    // Keeps the page from jumping when the bar goes away
                    androidx.compose.foundation.layout
                        .Spacer(Modifier.height(4.dp))
                }
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            layoutParams =
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            webViewClient =
                                SiteCheckClient(
                                    isAllowed = viewModel::isAllowedDuringAuth,
                                    onLoading = { isLoading = it },
                                    onPassed = viewModel::passSiteCheck,
                                )
                            settings.apply {
                                javaScriptEnabled = true // the check is a script; only allowlisted hosts load here
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                builtInZoomControls = true
                                displayZoomControls = false
                                // Phone width: the desktop layout made the form and the captcha too small to tap
                                useWideViewPort = false
                                // Same agent as OkHttp: Cloudflare ties its cookie to it
                                userAgentString = WebSettings.getDefaultUserAgent(context)
                            }
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            webView = this
                        }
                    },
                    onRelease = {
                        it.stopLoading()
                        it.destroy()
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                TextButton(
                    onClick = { viewModel.closeSiteCheck() },
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

private const val DIALOG_HEIGHT = 0.85f

private class SiteCheckClient(
    private val isAllowed: (String) -> Boolean,
    private val onLoading: (Boolean) -> Unit,
    private val onPassed: (String) -> Unit,
) : WebViewClient() {
    private var started = false
    private var failed = false

    override fun onPageStarted(
        view: WebView,
        url: String,
        favicon: Bitmap?,
    ) {
        started = true
        onLoading(true)
        if (!isAllowed(url)) view.stopLoading()
    }

    // The check itself is an HTTP 403 page
    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        if (request.isForMainFrame) failed = true
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: android.webkit.WebResourceError,
    ) {
        if (request.isForMainFrame) failed = true
    }

    override fun onPageFinished(
        view: WebView,
        url: String,
    ) {
        // A new WebView may report a finish before the page has started: it closed the dialog at once (Android 17)
        if (!started) return
        val isLoaded = !failed
        started = false
        failed = false
        onLoading(false)
        if (isLoaded && WebViewViewModel.isSiteCheckPassed(url)) onPassed(url)
    }

    // Frames are the check's own (challenges.cloudflare.com, about:blank)
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean = request.isForMainFrame && !isAllowed(request.url.toString())
}
