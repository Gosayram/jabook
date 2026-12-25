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

package com.jabook.app.jabook.compose.feature.player.controller

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.jabook.app.jabook.R
import com.jabook.app.jabook.audio.AudioPlayerService
import com.jabook.app.jabook.audio.MediaControllerConstants
import com.jabook.app.jabook.audio.MediaControllerExtensions
import com.jabook.app.jabook.audio.PlaylistItem
import com.jabook.app.jabook.audio.processors.PitchCorrectionPolicy
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Controller to bridge Compose UI with AudioPlayerService via MediaController.
 *
 * Architecture Note:
 * This controller uses MediaController to communicate with AudioPlayerService,
 * replacing the getInstance() anti-pattern. MediaController provides proper Media3 integration
 * and ensures state synchronization through MediaSession.
 *
 * Uses:
 * - MediaController for all player operations (replaces getInstance())
 * - MediaController.Listener for UI state management (StateFlow)
 * - Service layer handles business logic (persistence, notifications, widgets)
 *
 * Inspired by Material-3-Music-Player and Rhythm implementations.
 */
@Singleton
public class AudioPlayerController
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val exoPlayer: ExoPlayer, // Keep for backward compatibility during migration
        private val userPreferencesRepository: com.jabook.app.jabook.compose.data.repository.UserPreferencesRepository,
        private val loggerFactory: LoggerFactory,
        private val activePlayerRef: com.jabook.app.jabook.audio.ActivePlayerRef,
    ) {
        private val logger = loggerFactory.get("AudioPlayerController")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var mediaController: MediaController? = null
        private var mediaControllerFuture: ListenableFuture<MediaController>? = null
        private var mediaControllerConnectionGeneration: Long = 0L
        private var mediaControllerRetryJob: Job? = null
        private var serviceInitRetryJob: Job? = null
        private var loadBookRetryJob: Job? = null
        private var positionUpdateJob: Job? = null
        private var exoFallbackListenerAttached = false
        private val pendingCommands = ArrayDeque<PendingControllerCommand>()
        private var pendingLoadRequest: PendingLoadRequest? = null
        private var pendingChapterSeek: SkipToChapterCommand? = null
        private val maxPendingCommands = 64
        private var loadBookRetryAttempts: Int = 0
        private var nextLoadRequestId: Long = 0L

        // Playback State
        private val _isPlaying = MutableStateFlow(false)
        public val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

        private val _currentPosition = MutableStateFlow(0L)
        public val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

        private val _duration = MutableStateFlow(0L)
        public val duration: StateFlow<Long> = _duration.asStateFlow()

        private val _currentChapterIndex = MutableStateFlow(0)
        public val currentChapterIndex: StateFlow<Int> = _currentChapterIndex.asStateFlow()

        private val _hasNextChapter = MutableStateFlow(false)
        public val hasNextChapter: StateFlow<Boolean> = _hasNextChapter.asStateFlow()

        private val _hasPreviousChapter = MutableStateFlow(false)
        public val hasPreviousChapter: StateFlow<Boolean> = _hasPreviousChapter.asStateFlow()

        // Pitch Correction State
        private val _pitchCorrectionEnabled = MutableStateFlow(true)
        public val pitchCorrectionEnabled: StateFlow<Boolean> = _pitchCorrectionEnabled.asStateFlow()

        // Audio Stats for Nerds
        private val _playerStats =
            MutableStateFlow(
                com.jabook.app.jabook.compose.feature.player
                    .PlayerStats(),
            )
        public val playerStats: StateFlow<com.jabook.app.jabook.compose.feature.player.PlayerStats> =
            _playerStats
                .asStateFlow()

        // Current Book ID for isolation - ensures we don't mix data between books
        private val _currentBookId = MutableStateFlow<String?>(null)
        public val currentBookId: StateFlow<String?> = _currentBookId.asStateFlow()

        // replay=1: a terminal error is the one event whose delivery matters — late
        // subscribers (screen re-entered after crash) must still see it, and a burst
        // of two errors must not drop the second.
        private val _terminalPlaybackErrors = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 1)
        public val terminalPlaybackErrors: SharedFlow<String> = _terminalPlaybackErrors.asSharedFlow()

        // Connection state for debugging - tracks MediaController connection status
        public enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, FAILED_USING_FALLBACK }

        private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        public val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

        // Callback for chapter end handling (e.g., repeat logic)
        private var onChapterEndedCallback: (() -> Boolean)? = null
        private var onChapterRepeatedCallback: (() -> Boolean)? = null
        private var onChapterChangedCallback: (() -> Unit)? = null

        // Audio offload state — updated by both listeners
        private var isAudioOffloaded = false

        private data class PendingLoadRequest(
            val requestId: Long,
            val filePaths: List<String>,
            val playlistItems: List<PlaylistItem>,
            val initialChapterIndex: Int,
            val initialPosition: Long,
            val autoPlay: Boolean,
            val metadata: Map<String, String>?,
            val bookId: String?,
            val retryAttempt: Int = 0,
        )

        private sealed interface PendingControllerCommand {
            fun execute(controller: MediaController)
        }

        private data object PlayCommand : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.prepareAndPlay()
            }
        }

        private data object PauseCommand : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.pause()
            }
        }

        private data class SeekToCommand(
            private val positionMs: Long,
        ) : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.seekTo(positionMs)
            }
        }

        private data object SkipToNextCommand : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.seekToNext()
            }
        }

        private data object SkipToPreviousCommand : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.seekToPrevious()
            }
        }

        private data class SkipToChapterCommand(
            val chapterIndex: Int,
            val positionMs: Long,
        ) : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.seekTo(chapterIndex, positionMs)
            }
        }

        private data class SetPlaybackSpeedCommand(
            private val speed: Float,
            private val pitchCorrectionEnabled: Boolean,
        ) : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.playbackParameters =
                    PitchCorrectionPolicy.buildPlaybackParameters(
                        speed = speed,
                        isPitchCorrectionEnabled = pitchCorrectionEnabled,
                    )
            }
        }

        private data class SetRepeatModeCommand(
            private val repeatMode: Int,
        ) : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                controller.repeatMode = repeatMode
            }
        }

        private data object InitializeVisualizerCommand : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                MediaControllerExtensions.initializeVisualizer(controller)
            }
        }

        private data class SetVisualizerEnabledCommand(
            private val enabled: Boolean,
        ) : PendingControllerCommand {
            override fun execute(controller: MediaController) {
                MediaControllerExtensions.setVisualizerEnabled(controller, enabled)
            }
        }

        /**
         * Set callback to handle chapter end events.
         * Callback should return true if chapter should be repeated, false to continue to next.
         */
        public fun setOnChapterEndedCallback(callback: (() -> Boolean)?) {
            onChapterEndedCallback = callback
        }

        /** Invoked after Media3 repeats the current item; returns whether to keep repeat-one on. */
        public fun setOnChapterRepeatedCallback(callback: (() -> Boolean)?) {
            onChapterRepeatedCallback = callback
        }

        /** Invoked when Media3 advances to a different chapter without repeating it. */
        public fun setOnChapterChangedCallback(callback: (() -> Unit)?) {
            onChapterChangedCallback = callback
        }

        /**
         * MediaController listener for UI state management.
         * Note: This replaces direct ExoPlayer listener. MediaController provides proper
         * state synchronization through MediaSession. Service layer handles business logic.
         */
        private val mediaControllerListener =
            object : Player.Listener, ExoPlayer.AudioOffloadListener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlaybackState(isPlaying)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    val controller = mediaController ?: return
                    _duration.value = controller.duration.coerceAtLeast(0)
                    if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                        publishCurrentPosition(controller.currentPosition, force = true)

                        if (playbackState == Player.STATE_ENDED) {
                            val shouldRepeat = onChapterEndedCallback?.invoke() ?: false
                            if (shouldRepeat) {
                                val currentIndex = controller.currentMediaItemIndex
                                controller.seekTo(currentIndex, 0)
                                if (controller.playWhenReady) {
                                    controller.play()
                                }
                            }
                        }
                    }
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    val controller = mediaController ?: return
                    publishCurrentPosition(controller.currentPosition)
                    _currentChapterIndex.value = controller.currentMediaItemIndex
                    updateChapterNavigation(controller)
                }

                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    val controller = mediaController ?: return
                    when (reason) {
                        Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> {
                            if (onChapterRepeatedCallback?.invoke() != true) {
                                controller.repeatMode = Player.REPEAT_MODE_OFF
                            }
                        }
                        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                        -> onChapterChangedCallback?.invoke()
                        // Playlist changes are not chapter transitions.
                        Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> Unit
                    }
                    _currentChapterIndex.value = controller.currentMediaItemIndex
                    updateChapterNavigation(controller)
                    _duration.value = controller.duration.coerceAtLeast(0)
                    updateStats(controller)
                }

                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int,
                ) {
                    mediaController?.let { controller ->
                        updateChapterNavigation(controller)
                        applyPendingChapterSeekIfAvailable(controller)
                    }
                }

                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                    mediaController?.let(::updateChapterNavigation)
                }

                override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                    val controller = mediaController ?: return
                    updateStats(controller)
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    val controller = mediaController ?: return
                    updateStats(controller)
                }

                override fun onOffloadedPlayback(isOffloadedPlayback: Boolean) {
                    this@AudioPlayerController.isAudioOffloaded = isOffloadedPlayback
                    logger.d { "MediaController audio offload: $isOffloadedPlayback" }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Actual playback failures (decode/codec/IO) surface here — onError is
                    // session-level only and never fires for e.g. an undecodable file.
                    logger.e({ "Playback error: ${error.errorCodeName} - ${error.message}" }, error)
                    _terminalPlaybackErrors.tryEmit(
                        context.getString(
                            when (error.errorCode) {
                                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> R.string.playbackErrorFileNotFound
                                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                                -> R.string.playbackErrorBadFile
                                else -> R.string.playbackErrorFallback
                            },
                        ),
                    )
                }
            }

        private val mediaControllerCallback =
            object : MediaController.Listener {
                override fun onError(
                    controller: MediaController,
                    sessionError: SessionError,
                ) {
                    // The service reports a failed track as ERROR_IO for Android Auto and other controllers;
                    // here onPlayerError has already shown it, in the app language.
                    if (sessionError.code != SessionError.ERROR_IO) {
                        _terminalPlaybackErrors.tryEmit(sessionError.message)
                    }
                }

                override fun onDisconnected(controller: MediaController) {
                    // Service died (swipe, system trim, crash). Reset the controller so the
                    // UI can reconnect on the next command instead of going stale forever.
                    // Also clear the loaded book id: the new controller starts empty, and a
                    // stale id would make callers skip reloading ("already bound" shortcut).
                    logger.w { "MediaController disconnected — resetting for reconnect" }
                    if (mediaController === controller) {
                        mediaController = null
                    }
                    _currentBookId.value = null
                    _connectionState.value = ConnectionState.DISCONNECTED
                    controller.release()
                    mediaControllerFuture?.let { MediaController.releaseFuture(it) }
                    mediaControllerFuture = null
                }
            }

        /**
         * ExoPlayer fallback listener for UI state updates when MediaController is not connected.
         *
         * This listener is attached to the injected ExoPlayer singleton when:
         * - Controller is first initialized (before MediaController connects)
         * - MediaController fails to connect after all retries
         *
         * It is detached when MediaController successfully connects to avoid
         * double-updating the same StateFlows from two different player sources.
         */
        private val exoPlayerFallbackListener =
            object : Player.Listener, ExoPlayer.AudioOffloadListener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlaybackState(isPlaying)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    _duration.value = exoPlayer.duration.coerceAtLeast(0)
                    if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                        publishCurrentPosition(exoPlayer.currentPosition, force = true)
                    }
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    publishCurrentPosition(exoPlayer.currentPosition)
                    _currentChapterIndex.value = exoPlayer.currentMediaItemIndex
                    updateChapterNavigation(exoPlayer)
                }

                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    when (reason) {
                        Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> {
                            if (onChapterRepeatedCallback?.invoke() != true) {
                                exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                            }
                        }
                        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                        -> onChapterChangedCallback?.invoke()
                        // Playlist changes are not chapter transitions.
                        Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> Unit
                    }
                    _currentChapterIndex.value = exoPlayer.currentMediaItemIndex
                    updateChapterNavigation(exoPlayer)
                    _duration.value = exoPlayer.duration.coerceAtLeast(0)
                    updateStats(exoPlayer)
                }

                override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                    updateStats(exoPlayer)
                }

                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int,
                ) {
                    updateChapterNavigation(exoPlayer)
                }

                override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                    updateChapterNavigation(exoPlayer)
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    updateStats(exoPlayer)
                }

                override fun onOffloadedPlayback(isOffloadedPlayback: Boolean) {
                    this@AudioPlayerController.isAudioOffloaded = isOffloadedPlayback
                    logger.d { "ExoPlayer fallback audio offload: $isOffloadedPlayback" }
                }
            }

        private fun attachExoPlayerFallbackListener() {
            if (exoFallbackListenerAttached) return
            exoPlayer.addListener(exoPlayerFallbackListener)
            exoFallbackListenerAttached = true
            logger.d { "ExoPlayer fallback listener attached" }
        }

        private fun detachExoPlayerFallbackListener() {
            if (!exoFallbackListenerAttached) return
            exoPlayer.removeListener(exoPlayerFallbackListener)
            exoFallbackListenerAttached = false
            logger.d { "ExoPlayer fallback listener detached" }
        }

        private fun updateStats(controller: Player = mediaController ?: exoPlayer) {
            // The selected audio Format must come from getCurrentTracks(), which IS
            // forwarded over the MediaController session proxy — unlike ExoPlayer-only
            // getAudioFormat(), which reads null from the idle injected singleton and
            // left the stats overlay permanently "Unknown".
            val format: Format? =
                controller.currentTracks.groups
                    .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected() }
                    ?.let { group ->
                        (0 until group.length)
                            .firstOrNull { group.isTrackSelected(it) }
                            ?.let(group::getTrackFormat)
                    }

            val bufferMs = controller.bufferedPosition - controller.currentPosition

            val channelLayout =
                when (val channelCount = format?.channelCount ?: Format.NO_VALUE) {
                    1 -> context.getString(R.string.statsMono)
                    2 -> context.getString(R.string.statsStereo)
                    6 -> "5.1"
                    8 -> "7.1"
                    else -> if (channelCount > 0) channelCount.toString() else ""
                }

            val isStreaming =
                currentBookId.value?.let { bookId ->
                    // Check if book source is a remote URL vs local file
                    bookId.startsWith("http")
                } ?: false

            _playerStats.value =
                com.jabook.app.jabook.compose.feature.player.PlayerStats(
                    audioFormat = format?.sampleMimeType.orEmpty(),
                    bitrate =
                        format
                            ?.bitrate
                            ?.takeIf { it > 0 }
                            ?.let { context.getString(R.string.statsKbps, it / 1000) }
                            .orEmpty(),
                    sampleRate =
                        format
                            ?.sampleRate
                            ?.takeIf { it > 0 }
                            ?.let { context.getString(R.string.statsKhz, it / 1000f) }
                            .orEmpty(),
                    channelLayout = channelLayout,
                    bufferHealth = context.getString(R.string.statsSeconds, bufferMs / 1000),
                    audioSessionId =
                        if (exoPlayer.audioSessionId !=
                            C.AUDIO_SESSION_ID_UNSET
                        ) {
                            exoPlayer.audioSessionId.toString()
                        } else {
                            ""
                        },
                    decoderName = format?.codecs.orEmpty(),
                    droppedFrames = 0,
                    isStreaming = isStreaming,
                    isAudioOffloaded = isAudioOffloaded,
                    audioQuality = format?.let(com.jabook.app.jabook.audio.AudioQualityInfo::fromFormat),
                )
        }

        init {
            // Attach ExoPlayer fallback listener immediately so UI gets state updates
            // even when MediaController is not yet connected
            attachExoPlayerFallbackListener()

            // Initialize MediaController for proper Media3 integration
            initMediaController()

            // Keep pitch correction toggle restored from persisted user preferences.
            scope.launch {
                userPreferencesRepository.userData.collect { userData ->
                    val targetEnabled = userData.pitchCorrectionEnabled
                    if (_pitchCorrectionEnabled.value != targetEnabled) {
                        _pitchCorrectionEnabled.value = targetEnabled
                    }
                }
            }

            // Observe playback speed and pitch correction; a new connection gets them too
            scope.launch {
                kotlinx.coroutines.flow
                    .combine(
                        userPreferencesRepository.userData,
                        _pitchCorrectionEnabled,
                        _connectionState,
                    ) { userData, pitchCorrection, connection ->
                        Triple(userData.playbackSpeed, pitchCorrection, connection)
                    }.distinctUntilChanged() // other settings must not reset the speed, e.g. during a hold-to-boost
                    .collect { (speed, pitchCorrection) ->
                        mediaController?.applyPlaybackParameters(
                            speed = speed,
                            pitchCorrectionEnabled = pitchCorrection,
                        )
                    }
            }
        }

        /**
         * Initializes MediaController for communication with AudioPlayerService.
         * Replaces getInstance() pattern with proper Media3 integration.
         *
         * Uses retry logic to handle cases when service is not yet ready.
         */
        private fun initMediaController(retryCount: Int = 0) {
            val maxRetries = MediaControllerRetryPolicy.MAX_RETRIES

            if (mediaController != null) {
                _connectionState.value = ConnectionState.CONNECTED
                return
            }
            if (retryCount == 0 &&
                _connectionState.value == ConnectionState.CONNECTING &&
                mediaControllerFuture != null
            ) {
                logger.d { "MediaController initialization already in progress, skipping duplicate init call" }
                return
            }

            logger.d { "initMediaController START (attempt ${retryCount + 1}/$maxRetries)" }
            _connectionState.value = ConnectionState.CONNECTING

            try {
                mediaControllerFuture?.let { future ->
                    MediaController.releaseFuture(future)
                }
                mediaControllerFuture = null
                val connectionGeneration = nextMediaControllerConnectionGeneration()

                val sessionToken =
                    SessionToken(
                        context,
                        ComponentName(context, AudioPlayerService::class.java),
                    )
                logger.d { "SessionToken created: ${sessionToken.packageName}/${sessionToken.serviceName}" }

                val controllerFuture =
                    MediaController
                        .Builder(context, sessionToken)
                        .setApplicationLooper(context.mainLooper)
                        .setListener(mediaControllerCallback)
                        .buildAsync()
                mediaControllerFuture = controllerFuture

                logger.d { "MediaController.Builder.buildAsync() called, waiting for result..." }

                controllerFuture.addListener(
                    {
                        try {
                            // Wait for controller with timeout
                            val controller =
                                controllerFuture.get(
                                    MediaControllerConstants.DEFAULT_TIMEOUT_SECONDS.toLong(),
                                    TimeUnit.SECONDS,
                                )
                            if (!isCurrentMediaControllerConnectionAttempt(connectionGeneration, controllerFuture)) {
                                MediaController.releaseFuture(controllerFuture)
                                logger.d { "Ignoring stale MediaController connection callback" }
                                return@addListener
                            }
                            mediaController?.let { existing ->
                                if (existing !== controller) {
                                    existing.removeListener(mediaControllerListener)
                                    existing.release()
                                }
                            }
                            mediaController = controller
                            // MediaController connected: detach fallback listener to avoid double updates.
                            detachExoPlayerFallbackListener()
                            controller?.addListener(mediaControllerListener)

                            // Initialize state from MediaController
                            controller?.let { ctrl ->
                                updatePlaybackState(ctrl.isPlaying)
                                publishCurrentPosition(ctrl.currentPosition, force = true)
                                _duration.value = ctrl.duration.coerceAtLeast(0)
                                _currentChapterIndex.value = ctrl.currentMediaItemIndex
                                updateChapterNavigation(ctrl)
                                updateStats(ctrl)
                                _connectionState.value = ConnectionState.CONNECTED
                                mediaControllerRetryJob?.cancel()
                                mediaControllerRetryJob = null
                                flushPendingOperations(ctrl)
                                logger.i {
                                    "MediaController CONNECTED! isPlaying=${ctrl.isPlaying}, mediaItemCount=${ctrl.mediaItemCount}"
                                }
                                logger.i { "MediaController initialized successfully" }
                            } ?: run {
                                logger.e { "MediaController is null after get()!" }
                                throw IllegalStateException("MediaController is null after get()")
                            }
                        } catch (e: java.util.concurrent.TimeoutException) {
                            if (!isCurrentMediaControllerConnectionAttempt(connectionGeneration, controllerFuture)) {
                                return@addListener
                            }
                            logger.w {
                                "MediaController initialization timeout, retrying... (attempt $retryCount/$maxRetries)"
                            }
                            scheduleMediaControllerRetry(
                                nextRetryCount = retryCount + 1,
                                maxRetries = maxRetries,
                                reason = "timeout",
                            )
                        } catch (e: Exception) {
                            if (!isCurrentMediaControllerConnectionAttempt(connectionGeneration, controllerFuture)) {
                                return@addListener
                            }
                            logger.e(e) { "Exception in MediaController init: ${e.message}" }
                            logger.e(e) { "Error initializing MediaController" }
                            scheduleMediaControllerRetry(
                                nextRetryCount = retryCount + 1,
                                maxRetries = maxRetries,
                                reason = "exception",
                            )
                        }
                    },
                    ContextCompat.getMainExecutor(context),
                )
            } catch (e: Exception) {
                logger.e(e) { "Failed to create SessionToken/MediaController: ${e.message}" }
                logger.e(e) { "Failed to create MediaController" }
                scheduleMediaControllerRetry(
                    nextRetryCount = retryCount + 1,
                    maxRetries = maxRetries,
                    reason = "token_creation",
                )
            }
        }

        private fun nextMediaControllerConnectionGeneration(): Long {
            mediaControllerConnectionGeneration =
                MediaControllerConnectionAttemptPolicy.nextGeneration(mediaControllerConnectionGeneration)
            return mediaControllerConnectionGeneration
        }

        private fun isCurrentMediaControllerConnectionAttempt(
            connectionGeneration: Long,
            controllerFuture: ListenableFuture<MediaController>,
        ): Boolean =
            MediaControllerConnectionAttemptPolicy.isCurrentAttempt(
                activeGeneration = mediaControllerConnectionGeneration,
                callbackGeneration = connectionGeneration,
            ) &&
                mediaControllerFuture === controllerFuture

        private fun scheduleMediaControllerRetry(
            nextRetryCount: Int,
            maxRetries: Int,
            reason: String,
        ) {
            if (mediaController != null) {
                return
            }
            if (nextRetryCount > maxRetries) {
                logger.e { "FAILED after $maxRetries retries ($reason), retrying controller bootstrap cycle" }
                logger.e {
                    "MediaController initialization failed after $maxRetries retries ($reason), keeping queued commands and restarting retry cycle"
                }
                _connectionState.value = ConnectionState.FAILED_USING_FALLBACK
                // Re-attach ExoPlayer fallback listener so UI continues receiving state updates
                attachExoPlayerFallbackListener()
                mediaControllerRetryJob?.cancel()
                mediaControllerRetryJob =
                    scope.launch {
                        delay(MediaControllerRetryPolicy.delayMs(maxRetries))
                        if (mediaController == null) {
                            initMediaController(retryCount = 0)
                        }
                    }
                return
            }
            mediaControllerRetryJob?.cancel()
            mediaControllerRetryJob =
                scope.launch {
                    delay(MediaControllerRetryPolicy.delayMs(nextRetryCount))
                    initMediaController(nextRetryCount)
                }
        }

        private fun enqueueCommand(
            command: PendingControllerCommand,
            commandName: String,
        ) {
            coalescePendingCommands(command)
            if (command is InitializeVisualizerCommand &&
                pendingCommands.any { it is InitializeVisualizerCommand }
            ) {
                logger.d {
                    "Skip duplicate queued command '$commandName' while MediaController is not ready"
                }
                return
            }
            if (pendingCommands.size >= maxPendingCommands) {
                pendingCommands.removeFirstOrNull()
            }
            pendingCommands.addLast(command)
            logger.w {
                "Queued command '$commandName' while MediaController is not ready (queueSize=${pendingCommands.size})"
            }
        }

        private fun coalescePendingCommands(newCommand: PendingControllerCommand) {
            val incomingType = mapToDeferredCommandType(newCommand)
            pendingCommands.removeAll { existing ->
                val existingType = mapToDeferredCommandType(existing)
                DeferredCommandCoalescingPolicy.shouldRemoveExisting(
                    existing = existingType,
                    incoming = incomingType,
                )
            }
        }

        private fun mapToDeferredCommandType(command: PendingControllerCommand): DeferredCommandType =
            when (command) {
                PlayCommand,
                PauseCommand,
                -> DeferredCommandType.PLAYBACK_TOGGLE

                is SeekToCommand -> DeferredCommandType.SEEK

                SkipToNextCommand,
                SkipToPreviousCommand,
                is SkipToChapterCommand,
                -> DeferredCommandType.SKIP

                is SetPlaybackSpeedCommand -> DeferredCommandType.SPEED

                is SetRepeatModeCommand -> DeferredCommandType.REPEAT_MODE

                is SetVisualizerEnabledCommand -> DeferredCommandType.VISUALIZER_ENABLED

                InitializeVisualizerCommand -> DeferredCommandType.VISUALIZER_INITIALIZE
            }

        private fun flushPendingOperations(controller: MediaController) {
            val pendingLoad = pendingLoadRequest
            if (pendingLoad != null) {
                pendingLoadRequest = null
                loadBookInternal(pendingLoad, resetRetryState = false)
            }

            while (pendingCommands.isNotEmpty()) {
                val command = pendingCommands.removeFirst()
                try {
                    if (command is SkipToChapterCommand) {
                        seekToChapterWhenAvailable(controller, command)
                    } else {
                        command.execute(controller)
                    }
                } catch (e: Exception) {
                    logger.e(e) { "Failed to execute queued MediaController command" }
                }
            }
        }

        private fun seekToChapterWhenAvailable(
            controller: MediaController,
            command: SkipToChapterCommand,
        ) {
            if (ChapterSeekAvailabilityPolicy.isAvailable(command.chapterIndex, controller.mediaItemCount)) {
                pendingChapterSeek = null
                command.execute(controller)
            } else {
                pendingChapterSeek = command
                logger.d {
                    "Deferring chapter ${command.chapterIndex} seek until playlist contains it " +
                        "(items=${controller.mediaItemCount})"
                }
            }
        }

        private fun applyPendingChapterSeekIfAvailable(controller: MediaController) {
            pendingChapterSeek?.let { seekToChapterWhenAvailable(controller, it) }
        }

        private fun executeOrQueue(
            commandName: String,
            pendingCommand: PendingControllerCommand,
            action: (MediaController) -> Unit,
        ) {
            val controller = mediaController
            if (controller != null) {
                action(controller)
                return
            }
            enqueueCommand(pendingCommand, commandName)
            ensureControllerReady()
        }

        private fun MediaController.applyPlaybackParameters(
            speed: Float,
            pitchCorrectionEnabled: Boolean,
        ) {
            playbackParameters =
                PitchCorrectionPolicy.buildPlaybackParameters(
                    speed = speed,
                    isPitchCorrectionEnabled = pitchCorrectionEnabled,
                )
        }

        public fun setPitchCorrectionEnabled(enabled: Boolean) {
            if (_pitchCorrectionEnabled.value == enabled) {
                return
            }
            _pitchCorrectionEnabled.value = enabled
            mediaController?.let { controller ->
                controller.applyPlaybackParameters(
                    speed = controller.playbackParameters.speed,
                    pitchCorrectionEnabled = enabled,
                )
            }
            scope.launch {
                runCatching {
                    userPreferencesRepository.setPitchCorrectionEnabled(enabled)
                }.onFailure { error ->
                    error.rethrowCancellation()
                    logger.w(error) { "Failed to persist pitch correction preference" }
                }
            }
        }

        /**
         * Load and play a book.
         */
        public fun loadBook(
            filePaths: List<String>,
            playlistItems: List<PlaylistItem> = filePaths.map(::PlaylistItem),
            initialChapterIndex: Int = 0,
            initialPosition: Long = 0L,
            autoPlay: Boolean = false,
            metadata: Map<String, String>? = null,
            bookId: String? = null,
        ) {
            pendingChapterSeek = null
            // A new load invalidates queued seeks/skips still targeting the previous
            // book's playlist; otherwise flushPendingOperations replays them into the
            // new book once the MediaController connects.
            pendingCommands.removeAll { command ->
                DeferredCommandCoalescingPolicy.isBookScoped(mapToDeferredCommandType(command))
            }
            val request =
                PendingLoadRequest(
                    requestId = nextRequestId(),
                    filePaths = filePaths,
                    playlistItems = playlistItems,
                    initialChapterIndex = initialChapterIndex,
                    initialPosition = initialPosition,
                    autoPlay = autoPlay,
                    metadata = metadata,
                    bookId = bookId,
                    retryAttempt = 0,
                )
            loadBookInternal(request, resetRetryState = true)
        }

        private fun loadBookInternal(
            request: PendingLoadRequest,
            resetRetryState: Boolean,
        ) {
            if (!isCurrentLoadRequest(request)) {
                logger.d { "Ignoring stale loadBook request ${request.requestId}" }
                return
            }
            if (resetRetryState) {
                // New user-initiated load should invalidate any previously scheduled retry.
                loadBookRetryJob?.cancel()
                loadBookRetryJob = null
                pendingLoadRequest = null
                loadBookRetryAttempts = 0
            }

            startService()

            // CRITICAL: Check if we're switching to a different book
            val previousBookId = _currentBookId.value
            val isBookChanged = request.bookId != null && request.bookId != previousBookId

            if (isBookChanged) {
                logger.i { "Book changed: $previousBookId -> ${request.bookId}. Resetting state." }
                // Reset state to avoid showing old book's data
                publishCurrentPosition(request.initialPosition, force = true)
                _currentChapterIndex.value = request.initialChapterIndex
                _isPlaying.value = false
            }

            // Use MediaController for all operations including setPlaylist
            val controller = mediaController
            if (controller == null) {
                pendingLoadRequest =
                    PendingLoadRequest(
                        requestId = request.requestId,
                        filePaths = request.filePaths,
                        playlistItems = request.playlistItems,
                        initialChapterIndex = request.initialChapterIndex,
                        initialPosition = request.initialPosition,
                        autoPlay = request.autoPlay,
                        metadata = request.metadata,
                        bookId = request.bookId,
                        retryAttempt = request.retryAttempt,
                    )
                logger.w { "Queued loadBook request while MediaController is not ready" }
                loadBookRetryJob?.cancel()
                loadBookRetryJob =
                    scope.launch {
                        delay(1200L)
                        if (mediaController == null) {
                            ensureControllerReady()
                        }
                    }
                ensureControllerReady()
                return
            }

            // Check if we are already playing this book to avoid restarting
            // Use MediaController custom commands to get current state
            scope.launch {
                try {
                    val currentGroupPath = MediaControllerExtensions.getCurrentGroupPath(controller)
                    val currentPaths = MediaControllerExtensions.getCurrentFilePaths(controller)
                    if (!isCurrentLoadRequest(request)) return@launch

                    val isSameBook = request.bookId != null && request.bookId == currentGroupPath
                    // Compare playlists by content, not by reference, to handle sorted paths
                    val isSamePlaylist =
                        currentPaths != null &&
                            currentPaths.size == request.filePaths.size &&
                            currentPaths.toSet() == request.filePaths.toSet()

                    if ((isSameBook || isSamePlaylist) && !isBookChanged) {
                        logger.i {
                            "Book already loaded (groupPath match: $isSameBook, paths match: $isSamePlaylist). Skipping setPlaylist."
                        }

                        // Handle seeking if needed (e.g. user clicked a specific chapter)
                        // Only seek if significantly different to allow resume logic to work
                        val chapterChanged = request.initialChapterIndex != controller.currentMediaItemIndex
                        val positionChanged =
                            request.initialPosition > 0L &&
                                Math.abs(controller.currentPosition - request.initialPosition) > 1000L
                        if (chapterChanged || positionChanged) {
                            controller.seekTo(request.initialChapterIndex, request.initialPosition)
                        }

                        if (request.autoPlay && !controller.isPlaying) {
                            controller.prepareAndPlay()
                        }
                        publishLoadedBook(request.bookId)
                        pendingLoadRequest = null
                        loadBookRetryAttempts = 0
                        return@launch
                    }

                    // Use MediaController custom command for setPlaylist
                    if (!isCurrentLoadRequest(request)) return@launch
                    val future =
                        MediaControllerExtensions.setPlaylist(
                            controller = controller,
                            filePaths = request.filePaths,
                            playlistItems = request.playlistItems,
                            metadata = request.metadata,
                            initialTrackIndex = request.initialChapterIndex,
                            initialPosition = request.initialPosition,
                            groupPath = request.bookId,
                        )

                    // Wait for result without blocking thread (Guava await)
                    val result = future.await()
                    val loaded = result.resultCode == SessionResult.RESULT_SUCCESS
                    if (!LoadBookRequestPolicy.shouldCommitBook(
                            activeRequestId = nextLoadRequestId,
                            requestId = request.requestId,
                            loaded = loaded,
                        )
                    ) {
                        if (!isCurrentLoadRequest(request)) return@launch
                        logger.e {
                            "setPlaylist failed with code: ${result.resultCode}"
                        }
                        scheduleLoadBookRetry(request, "result=${result.resultCode}")
                        return@launch
                    }
                    publishLoadedBook(request.bookId)
                    if (request.autoPlay) {
                        controller.prepareAndPlay()
                    }
                    pendingLoadRequest = null
                    loadBookRetryAttempts = 0
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    logger.e({ "Error in loadBook" }, e)
                    if (isCurrentLoadRequest(request)) {
                        scheduleLoadBookRetry(request, "exception=${e::class.java.simpleName}")
                    }
                }
            }
        }

        private fun scheduleLoadBookRetry(
            request: PendingLoadRequest,
            reason: String,
        ) {
            if (!isCurrentLoadRequest(request)) return
            val nextAttempt = request.retryAttempt + 1
            if (!LoadBookRetryPolicy.shouldRetry(nextAttempt)) {
                logger.e {
                    "loadBook retry limit reached for ${request.bookId ?: "unknown-book"} after ${request.retryAttempt} attempts ($reason)"
                }
                _terminalPlaybackErrors.tryEmit(context.getString(R.string.failedToLoadAudioMessage))
                pendingLoadRequest = null
                loadBookRetryAttempts = request.retryAttempt
                return
            }

            val delayedRequest =
                request.copy(
                    retryAttempt = nextAttempt,
                )
            pendingLoadRequest = delayedRequest
            loadBookRetryAttempts = nextAttempt
            val delayMs = LoadBookRetryPolicy.retryDelayMs(nextAttempt)

            loadBookRetryJob?.cancel()
            loadBookRetryJob =
                scope.launch {
                    delay(delayMs)
                    if (pendingLoadRequest?.requestId != delayedRequest.requestId) {
                        return@launch
                    }
                    pendingLoadRequest = null
                    loadBookInternal(
                        request = delayedRequest,
                        resetRetryState = false,
                    )
                }
            logger.w {
                "Scheduling loadBook retry #$nextAttempt in ${delayMs}ms for ${request.bookId ?: "unknown-book"} ($reason)"
            }
        }

        private fun nextRequestId(): Long {
            nextLoadRequestId += 1L
            return nextLoadRequestId
        }

        private fun isCurrentLoadRequest(request: PendingLoadRequest): Boolean =
            LoadBookRequestPolicy.isCurrent(
                activeRequestId = nextLoadRequestId,
                requestId = request.requestId,
            )

        private fun publishLoadedBook(bookId: String?) {
            _currentBookId.value = bookId
        }

        public fun play() {
            executeOrQueue(
                commandName = "play",
                pendingCommand = PlayCommand,
            ) { controller ->
                controller.prepareAndPlay()
            }
        }

        public fun pause() {
            executeOrQueue(
                commandName = "pause",
                pendingCommand = PauseCommand,
            ) { controller ->
                controller.pause()
            }
        }

        public fun seekTo(positionMs: Long) {
            executeOrQueue(
                commandName = "seekTo",
                pendingCommand = SeekToCommand(positionMs),
            ) { controller ->
                controller.seekTo(positionMs)
            }
        }

        /**
         * Toggles ExoPlayer scrubbing mode (optimizes playback for many frequent seeks).
         *
         * Not routed through MediaController — the scrubbing API only exists on ExoPlayer,
         * so it is applied to the service-side player directly.
         */
        public fun setScrubbingMode(enabled: Boolean) {
            (activePlayerRef.get() ?: exoPlayer).setScrubbingModeEnabled(enabled)
        }

        public fun skipToNext() {
            executeOrQueue(
                commandName = "skipToNext",
                pendingCommand = SkipToNextCommand,
            ) { controller ->
                controller.seekToNext()
            }
        }

        public fun skipToPrevious() {
            executeOrQueue(
                commandName = "skipToPrevious",
                pendingCommand = SkipToPreviousCommand,
            ) { controller ->
                controller.seekToPrevious()
            }
        }

        public fun skipToChapter(
            index: Int,
            positionMs: Long = 0L,
        ) {
            val command = SkipToChapterCommand(index, positionMs)
            executeOrQueue(
                commandName = "skipToChapter",
                pendingCommand = command,
            ) { controller ->
                seekToChapterWhenAvailable(controller, command)
            }
        }

        public fun setPlaybackSpeed(speed: Float) {
            val pitchCorrectionEnabled = _pitchCorrectionEnabled.value
            executeOrQueue(
                commandName = "setPlaybackSpeed",
                pendingCommand =
                    SetPlaybackSpeedCommand(
                        speed = speed,
                        pitchCorrectionEnabled = pitchCorrectionEnabled,
                    ),
            ) { controller ->
                controller.applyPlaybackParameters(
                    speed = speed,
                    pitchCorrectionEnabled = pitchCorrectionEnabled,
                )
            }
        }

        // ponytail: exposed for Compose rememberPlaybackSpeedState(player) — fallback null if not yet connected
        public fun getPlayer(): Player? =
            try {
                mediaController ?: exoPlayer
            } catch (_: Exception) {
                null
            }

        public fun setRepeatMode(repeatMode: Int) {
            executeOrQueue(
                commandName = "setRepeatMode",
                pendingCommand = SetRepeatModeCommand(repeatMode),
            ) { controller ->
                controller.repeatMode = repeatMode
            }
        }

        public fun initializeVisualizer() {
            executeOrQueue(
                commandName = "initializeVisualizer",
                pendingCommand = InitializeVisualizerCommand,
            ) { controller ->
                MediaControllerExtensions.initializeVisualizer(controller)
            }
        }

        public fun setVisualizerEnabled(enabled: Boolean) {
            executeOrQueue(
                commandName = "setVisualizerEnabled",
                pendingCommand = SetVisualizerEnabledCommand(enabled),
            ) { controller ->
                MediaControllerExtensions.setVisualizerEnabled(controller, enabled)
            }
        }

        private fun ensureControllerReady() {
            startService()
            if (mediaController == null && mediaControllerFuture == null) {
                initMediaController()
            }
        }

        private fun publishCurrentPosition(
            positionMs: Long,
            force: Boolean = false,
        ) {
            val sanitizedPositionMs = positionMs.coerceAtLeast(0L)
            if (
                !PositionPublishPolicy.shouldPublish(
                    previousPositionMs = _currentPosition.value,
                    incomingPositionMs = sanitizedPositionMs,
                    force = force,
                    isAudioOffloaded = isAudioOffloaded,
                )
            ) {
                return
            }
            _currentPosition.value = sanitizedPositionMs
        }

        private fun updatePlaybackState(isPlaying: Boolean) {
            val wasPlaying = _isPlaying.value
            _isPlaying.value = isPlaying
            if (isPlaying) {
                startPositionUpdates()
            } else {
                if (wasPlaying) {
                    // Publish the final position so .value readers (snapshots, resume dialogs)
                    // don't observe a stale value after the poll stops.
                    val player = mediaController ?: exoPlayer
                    publishCurrentPosition(player.currentPosition, force = true)
                }
                positionUpdateJob?.cancel()
                positionUpdateJob = null
            }
        }

        private fun updateChapterNavigation(player: Player) {
            _hasNextChapter.value =
                player.hasNextMediaItem() &&
                player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)
            _hasPreviousChapter.value =
                player.hasPreviousMediaItem() &&
                player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)
        }

        private fun startPositionUpdates() {
            if (positionUpdateJob?.isActive == true) return
            positionUpdateJob =
                scope.launch {
                    while (isActive) {
                        val player = mediaController ?: exoPlayer
                        if (!player.isPlaying) {
                            updatePlaybackState(false)
                            // Keep bufferHealth/format stats live even when paused.
                            updateStats(player)
                            break
                        }
                        publishCurrentPosition(player.currentPosition)
                        updateStats(player)
                        delay(POSITION_UPDATE_INTERVAL_MS)
                    }
                }
        }

        private fun startService() {
            try {
                // Check if MediaController is already connected (service is running)
                if (mediaController != null) {
                    logger.d { "MediaController connected, service already running" }
                    return
                }

                logger.i { "Starting AudioPlayerService..." }
                val intent = Intent(context, AudioPlayerService::class.java)
                // Use startService instead of startForegroundService.
                // Since the app is in the foreground, we are allowed to start the service.
                // MediaLibraryService will internally handle promoting it to foreground
                // when playback starts and notification is posted.
                context.startService(intent)

                // Retry MediaController initialization after service start
                serviceInitRetryJob?.cancel()
                serviceInitRetryJob =
                    scope.launch {
                        delay(1000L) // Wait for service to initialize
                        if (mediaController == null) {
                            logger.d { "Retrying MediaController initialization after service start" }
                            initMediaController()
                        }
                    }
            } catch (e: Exception) {
                logger.e(
                    e,
                    { "Failed to start service" },
                )
            }
        }

        /**
         * Releases MediaController resources.
         * Should be called when controller is no longer needed.
         */
        public fun release() {
            nextMediaControllerConnectionGeneration()
            mediaControllerRetryJob?.cancel()
            mediaControllerRetryJob = null
            serviceInitRetryJob?.cancel()
            serviceInitRetryJob = null
            loadBookRetryJob?.cancel()
            loadBookRetryJob = null
            positionUpdateJob?.cancel()
            positionUpdateJob = null
            pendingLoadRequest = null
            pendingChapterSeek = null
            loadBookRetryAttempts = 0
            pendingCommands.clear()

            detachExoPlayerFallbackListener()
            mediaController?.removeListener(mediaControllerListener)
            mediaController?.release()
            mediaController = null
            _hasNextChapter.value = false
            _hasPreviousChapter.value = false
            mediaControllerFuture?.let {
                MediaController.releaseFuture(it)
            }
            mediaControllerFuture = null
            _connectionState.value = ConnectionState.DISCONNECTED
            scope.cancel()
        }

        private companion object {
            const val POSITION_UPDATE_INTERVAL_MS: Long = 250L
        }
    }

private const val BOOK_END_TOLERANCE_MS: Long = 500L

// play() is a no-op on an unprepared/empty player (e.g. fresh after reconnect),
// so prepare first — this resumes via pending load state.
private fun MediaController.prepareAndPlay() {
    if (playbackState == Player.STATE_IDLE || mediaItemCount == 0) prepare()
    // Finished book (ENDED, or paused at the very end of the last chapter by the completion check):
    // play() alone did nothing and the button looked dead. Start the book over.
    val atBookEnd =
        currentMediaItemIndex == mediaItemCount - 1 && duration > 0 && currentPosition >= duration - BOOK_END_TOLERANCE_MS
    if (playbackState == Player.STATE_ENDED || atBookEnd) seekTo(0, 0L)
    play()
}
