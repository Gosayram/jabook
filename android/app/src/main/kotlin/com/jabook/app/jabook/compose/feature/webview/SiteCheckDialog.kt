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
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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
            viewModel.passSiteCheck(it.awaitForumPage())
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

private const val POLL_MS = 500L
private const val PROBE_TIMEOUT_MS = 3_000L

/**
 * Address of the open page once it is a real one: not Cloudflare's check (it sets _cf_chl_opt), not an error answer
 * (responseStatus needs WebView 109+), and with the links every forum page has.
 */
private const val PAGE_PROBE =
    "(function(){var n=performance.getEntriesByType('navigation')[0];" +
        "return !window._cf_chl_opt&&!(n&&n.responseStatus>=400)&&document.links.length>=10?location.href:''})()"

/**
 * Waits until the check gives way to a forum page and returns its address. The page itself is asked, not the load
 * callbacks: "finished" waits for every picture and may never come, and the check's reload mixes up their order.
 */
private suspend fun WebView.awaitForumPage(): String {
    while (true) {
        delay(POLL_MS)
        // No answer comes when the page is replaced while it is being asked
        val href =
            withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                suspendCancellableCoroutine { answer ->
                    evaluateJavascript(PAGE_PROBE) { if (answer.isActive) answer.resume(it.orEmpty().trim('"')) }
                }
            }
        if (href != null && WebViewViewModel.isSiteCheckPassed(href)) return href
    }
}

private class SiteCheckClient(
    private val isAllowed: (String) -> Boolean,
    private val onLoading: (Boolean) -> Unit,
) : WebViewClient() {
    override fun onPageStarted(
        view: WebView,
        url: String,
        favicon: Bitmap?,
    ) {
        onLoading(true)
        if (!isAllowed(url)) view.stopLoading()
    }

    override fun onPageFinished(
        view: WebView,
        url: String,
    ) {
        onLoading(false)
    }

    // Frames are the check's own (challenges.cloudflare.com, about:blank)
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean = request.isForMainFrame && !isAllowed(request.url.toString())
}
