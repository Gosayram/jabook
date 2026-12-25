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

package com.jabook.app.jabook.compose

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.jabook.app.jabook.BuildConfig
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.AudioPlayerService
import com.jabook.app.jabook.audio.MediaControllerConstants
import com.jabook.app.jabook.audio.MediaControllerExtensions
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.preferences.SettingsRepository
import com.jabook.app.jabook.compose.data.torrent.MagnetUriValidationPolicy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Main Compose UI Activity.
 *
 * This activity handles deep links:
 * - magnet: links for torrent downloads
 * - jabook:// custom scheme for app navigation
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@AndroidEntryPoint
public class ComposeMainActivity : AppCompatActivity() {
    @Inject
    public lateinit var loggerFactory: LoggerFactory

    @Inject
    public lateinit var settingsRepository: SettingsRepository

    private val logger by lazy { loggerFactory.get("ComposeMainActivity") }

    private var deepLinkIntent by androidx.compose.runtime.mutableStateOf<Intent?>(null)
    private var hasReportedFullyDrawn: Boolean = false
    private var splashScreen: SplashScreen? = null
    private var isPlayerScreenVisible: Boolean = false
    private var autoPipEnabled: Boolean = false

    internal companion object {
        private val TOPIC_PATH = Regex("^/\\d{1,10}$")

        internal val ALLOWED_JABOOK_HOSTS =
            setOf(
                "library",
                "settings",
                "downloads",
                "player",
                "webview",
                "search",
                "favorites",
                "auth",
                "rutracker",
            )
        internal val ALLOWED_JABOOK_PATH_PREFIXES =
            listOf(
                "/library",
                "/settings",
                "/downloads",
                "/player",
                "/webview",
                "/search",
                "/favorites",
                "/auth",
                "/rutracker",
            )

        /** Deep link handled by the Downloads destination (`DownloadsRoute.magnetLink`). */
        internal fun magnetConfirmationDeepLink(magnetUrl: String): Uri =
            Uri
                .parse("jabook://downloads")
                .buildUpon()
                .appendQueryParameter("magnetLink", magnetUrl)
                .build()

        /** Splash must never pin the screen longer than this, whatever the UI gates do. */
        private const val SPLASH_WATCHDOG_TIMEOUT_MS = 2_500L

        internal fun isAllowedJabookDeepLink(
            uri: Uri,
            isDebugBuild: Boolean = BuildConfig.DEBUG,
        ): Boolean {
            if (uri.scheme != "jabook") return false
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path.orEmpty()
            // A release card: "jabook://topic/<numeric id>" only (the id goes into a RuTracker request).
            if (host == "topic") return TOPIC_PATH.matches(path)
            return (isDebugBuild && (host == "debug" || path.startsWith("/debug", ignoreCase = true))) ||
                host in ALLOWED_JABOOK_HOSTS ||
                ALLOWED_JABOOK_PATH_PREFIXES.any { prefix -> path.startsWith(prefix, ignoreCase = true) }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // A configuration change resets the application resources to the system language.
        syncAppResourcesLocale()
    }

    /**
     * Android 12 and older: AppCompat applies the in-app language to activities only, so strings read through the
     * application context (player hints, snackbars from view models, workers, notifications) stayed in the system
     * language after switching it in Settings. Copies this activity's locale to the application resources.
     */
    private fun syncAppResourcesLocale() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        val appResources = applicationContext.resources
        val locales = resources.configuration.locales
        if (appResources.configuration.locales == locales) return
        val config =
            android.content.res
                .Configuration(appResources.configuration)
                .apply { setLocales(locales) }
        @Suppress("DEPRECATION")
        appResources.updateConfiguration(config, appResources.displayMetrics)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Handle splash screen transition
        // This must be called before super.onCreate()
        // Canonical splashscreen idiom: hold the splash until first meaningful content
        // (hasReportedFullyDrawn is set by onFirstMeaningfulContentDrawn) instead of
        // unmounting at the first drawable frame — prevents a blank/flappy first frame.
        splashScreen = installSplashScreen()
        splashScreen?.setKeepOnScreenCondition { !hasReportedFullyDrawn }

        // Enable edge-to-edge display (Android 15+ recommended pattern)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        syncAppResourcesLocale()

        // Handle initial intent only on fresh creation — on recreation
        // (rotation/process death) the original deep link must not re-fire
        if (savedInstanceState == null) {
            deepLinkIntent = sanitizeNavigableIntent(intent)
            handleIntent(intent)
        }
        observeAutoPipSettings()

        setContent {
            // The size the content really got: right after a fold plus a rotation the system still reports the old
            // window size, and with no later change the tablet layout stayed on a phone-sized window.
            var contentSize by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(IntSize.Zero)
            }
            val windowSizeClass =
                if (contentSize == IntSize.Zero) {
                    calculateWindowSizeClass(this)
                } else {
                    with(LocalDensity.current) { WindowSizeClass.calculateFromSize(contentSize.toSize().toDpSize()) }
                }
            // In touch mode nothing should take focus on its own: after a rotation recreated the activity the system
            // focused the first field, the library search, which expands on focus (search open, keyboard up).
            // Focus requested while a touch event is being dispatched (a tap on a text field) is the user's and goes
            // through: cancelling every entry left the Search tab's query field untappable. A time window after the
            // touch was not enough: the filters pane opened by a tap got its field auto-focused (keyboard up) a frame
            // later. Keyboard and D-pad users keep the initial focus.
            val rootView = androidx.compose.ui.platform.LocalView.current
            val inTouchDispatch = androidx.compose.runtime.remember { booleanArrayOf(false) }
            androidx.compose.foundation.layout.Box(
                modifier =
                    androidx.compose.ui.Modifier
                        .onSizeChanged { contentSize = it }
                        .pointerInput(Unit) {
                            // Initial runs before the children handle the event, Final after: in between = dispatching.
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                    inTouchDispatch[0] = true
                                    awaitPointerEvent(PointerEventPass.Final)
                                    inTouchDispatch[0] = false
                                }
                            }
                        }.focusProperties {
                            onEnter = {
                                if (rootView.isInTouchMode && !inTouchDispatch[0]) cancelFocusChange()
                            }
                        },
            ) {
                JabookApp(
                    windowSizeClass = windowSizeClass,
                    intent = deepLinkIntent,
                    onFirstMeaningfulContentDrawn = {
                        if (!hasReportedFullyDrawn) {
                            reportFullyDrawn()
                            hasReportedFullyDrawn = true
                        }
                    },
                    onPlayerScreenVisibilityChanged = { isVisible ->
                        isPlayerScreenVisible = isVisible
                    },
                )
            }
        }

        // Splash watchdog: gates that never reach LibraryScreen (onboarding, permission
        // screen, a hung DataStore read) would otherwise pin the system splash forever.
        lifecycleScope.launch {
            delay(SPLASH_WATCHDOG_TIMEOUT_MS)
            if (!hasReportedFullyDrawn) {
                reportFullyDrawn()
                hasReportedFullyDrawn = true
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        tryEnterPipFromPlayer()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Update state to trigger recomposition in JabookApp
        deepLinkIntent = sanitizeNavigableIntent(intent)
        // Handle intent when activity is already running (singleTop mode)
        handleIntent(intent)
    }

    /**
     * Handles incoming intents, including deep links.
     *
     * Supported schemes:
     * - magnet: - Torrent magnet links (starts download)
     * - jabook: - App-specific navigation (e.g., jabook://library, jabook://player/bookId)
     *
     * @param intent The intent to handle
     */
    private fun handleIntent(intent: Intent?) {
        val externalAudioUris = ExternalAudioIntentPolicy.extractAudioUris(intent)
        if (externalAudioUris.isNotEmpty()) {
            handleExternalAudioIntent(externalAudioUris)
            return
        }

        val data: Uri = intent?.data ?: return

        logger.d { "Handling intent with data: $data, scheme: ${data.scheme}" }

        when (data.scheme) {
            "magnet" -> {
                if (isValidMagnetUri(data)) {
                    handleMagnetLink(data)
                } else {
                    logger.w { "Rejected invalid magnet URI: $data" }
                    Toast.makeText(this, R.string.invalidMagnetLink, Toast.LENGTH_LONG).show()
                }
            }
            "jabook" -> {
                if (isAllowedJabookDeepLink(data)) {
                    handleJabookDeepLink(data)
                } else {
                    logger.w { "Rejected untrusted jabook deep link: $data" }
                }
            }
            else -> {
                logger.w { "Unknown scheme: ${data.scheme}" }
            }
        }
    }

    /**
     * Opens Downloads with the add-torrent confirmation for a magnet: link.
     *
     * Never starts a download directly: the activity is BROWSABLE, so any web page
     * could otherwise make the app join an arbitrary swarm and fill the disk.
     *
     * @param uri The magnet URI
     */
    private fun handleMagnetLink(uri: Uri) {
        logger.d { "Handling magnet link: $uri" }
        deepLinkIntent = Intent(Intent.ACTION_VIEW, magnetConfirmationDeepLink(uri.toString()))
    }

    /**
     * Handles jabook:// deep links for app navigation.
     *
     * Supported paths:
     * - jabook://library - Navigate to library
     * - jabook://settings - Navigate to settings
     * - jabook://player/{bookId} - Navigate to player for specific book
     * - jabook://webview?url={url} - Open WebView with URL
     *
     * @param uri The jabook URI
     */
    private fun handleJabookDeepLink(uri: Uri) {
        val host = uri.host
        val path = uri.path
        logger.d { "Handling jabook deep link - host: $host, path: $path" }

        // Navigation is handled by JabookApp's NavHost which observes deepLinkIntent.
        // This method serves as an interception point for logging or analytics.
    }

    private fun observeAutoPipSettings() {
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                settingsRepository.userPreferences
                    .map { it.autoPipEnabled }
                    .collect { enabled ->
                        autoPipEnabled = enabled
                    }
            }
        }
    }

    private fun tryEnterPipFromPlayer() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!autoPipEnabled || !isPlayerScreenVisible || isInPictureInPictureMode) return
        try {
            val params =
                PictureInPictureParams
                    .Builder()
                    .setActions(buildPipActions())
                    .build()
            enterPictureInPictureMode(params)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            logger.w { "Failed to enter Picture-in-Picture: ${e.message}" }
        }
    }

    private fun buildPipActions(): List<RemoteAction> =
        listOf(
            createPipAction(
                requestCode = 101,
                action = AudioPlayerService.ACTION_REWIND,
                iconRes = R.drawable.ic_rewind,
                title = getString(R.string.rewind),
            ),
            createPipAction(
                requestCode = 102,
                action = AudioPlayerService.ACTION_PLAY_PAUSE,
                iconRes = R.drawable.ic_play,
                title = getString(R.string.play),
            ),
            createPipAction(
                requestCode = 103,
                action = AudioPlayerService.ACTION_FORWARD,
                iconRes = R.drawable.ic_forward,
                title = getString(R.string.forward),
            ),
        )

    private fun createPipAction(
        requestCode: Int,
        action: String,
        iconRes: Int,
        title: String,
    ): RemoteAction {
        val intent =
            Intent(this, AudioPlayerService::class.java).apply {
                this.action = action
            }
        val pendingIntent =
            PendingIntent.getService(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return RemoteAction(
            Icon.createWithResource(this, iconRes),
            title,
            title,
            pendingIntent,
        )
    }

    private fun sanitizeNavigableIntent(intent: Intent?): Intent? {
        val incomingIntent = intent ?: return null
        if (incomingIntent.action != Intent.ACTION_VIEW) {
            return incomingIntent
        }
        val uri = incomingIntent.data ?: return incomingIntent
        return when (uri.scheme) {
            "jabook" -> {
                if (isAllowedJabookDeepLink(uri)) {
                    incomingIntent
                } else {
                    logger.w { "Dropping untrusted jabook navigation intent: $uri" }
                    null
                }
            }
            "magnet" -> {
                if (isValidMagnetUri(uri)) {
                    incomingIntent
                } else {
                    logger.w { "Dropping invalid magnet navigation intent: $uri" }
                    null
                }
            }
            else -> incomingIntent
        }
    }

    private fun isValidMagnetUri(uri: Uri): Boolean = MagnetUriValidationPolicy.isValidMagnetUri(uri)

    private fun handleExternalAudioIntent(audioUris: List<Uri>) {
        val urisAsPaths = audioUris.map { it.toString() }
        val groupPath = ExternalAudioIntentPolicy.buildExternalGroupPath(audioUris)
        logger.i { "Handling external audio intent: uris=${audioUris.size}, groupPath=$groupPath" }

        // Keep playback path unified through AudioPlayerService + MediaController custom command.
        startService(Intent(this, AudioPlayerService::class.java))

        lifecycleScope.launch {
            var controllerFuture: ListenableFuture<MediaController>? = null
            var controller: MediaController? = null
            try {
                val sessionToken =
                    SessionToken(
                        this@ComposeMainActivity,
                        android.content.ComponentName(this@ComposeMainActivity, AudioPlayerService::class.java),
                    )
                controllerFuture =
                    MediaController
                        .Builder(this@ComposeMainActivity, sessionToken)
                        .buildAsync()
                controller =
                    withContext(Dispatchers.IO) {
                        controllerFuture.get(
                            MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS.toLong(),
                            TimeUnit.SECONDS,
                        )
                    }

                // MediaController calls must stay on the main thread (wrong-thread IllegalStateException otherwise);
                // only the wait for the result goes to IO.
                val playlistResultFuture =
                    MediaControllerExtensions.setPlaylist(
                        controller = controller,
                        filePaths = urisAsPaths,
                        initialTrackIndex = 0,
                        initialPosition = 0L,
                        groupPath = groupPath,
                    )
                val result =
                    withContext(Dispatchers.IO) {
                        playlistResultFuture.get(
                            MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS.toLong(),
                            TimeUnit.SECONDS,
                        )
                    }

                if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                    controller.play()
                    Toast
                        .makeText(
                            this@ComposeMainActivity,
                            getString(R.string.playingSharedAudio),
                            Toast.LENGTH_SHORT,
                        ).show()
                } else {
                    logger.e { "Failed to play shared audio: resultCode=${result.resultCode}" }
                    Toast
                        .makeText(
                            this@ComposeMainActivity,
                            getString(R.string.cannotPlaySharedAudio),
                            Toast.LENGTH_SHORT,
                        ).show()
                }
            } catch (t: Throwable) {
                t.rethrowCancellation()
                logger.e(t) { "Failed to handle external audio intent" }
                Toast
                    .makeText(
                        this@ComposeMainActivity,
                        getString(R.string.cannotPlaySharedAudio),
                        Toast.LENGTH_SHORT,
                    ).show()
            } finally {
                controller?.release()
                controllerFuture?.let { MediaController.releaseFuture(it) }
            }
        }
    }
}
