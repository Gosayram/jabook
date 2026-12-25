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

package com.jabook.app.jabook.audio

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyEvent.KEYCODE_MEDIA_NEXT
import android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.util.LogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * Callback implementation for Media3 MediaLibraryService session.
 *
 * Handles media library operations such as:
 * - Browsing media items (books, chapters)
 * - Getting item metadata
 * - Subscribing to item changes
 * - Handling media button events
 *
 * @param service The AudioPlayerService instance
 * @param playerPersistenceManager Manages player state persistence
 * @param torrentDownloadRepository Repository for torrent downloads
 * @param mediaButtonHandler Handler for media button events
 * @param getDurationForFile Function to get duration for a file path
 */
public class AudioPlayerLibrarySessionCallback(
    private val service: AudioPlayerService,
    private val playerPersistenceManager: PlayerPersistenceManager,
    private val torrentDownloadRepository: com.jabook.app.jabook.compose.data.torrent.TorrentDownloadRepository,
    private val mediaButtonHandler: MediaButtonHandler?,
    private val getDurationForFile: (String) -> Long?,
    // Room library for car browsing/playback; defaults keep the torrent-only behaviour (tests).
    private val loadLibraryBooks: suspend () -> List<com.jabook.app.jabook.compose.data.local.entity.BookEntity> = { emptyList() },
    private val loadBook: suspend (String) -> com.jabook.app.jabook.compose.data.local.entity.BookEntity? = { null },
    private val loadBookChapters: suspend (String) -> List<com.jabook.app.jabook.compose.data.local.entity.ChapterEntity> = { emptyList() },
) : MediaLibraryService.MediaLibrarySession.Callback {
    private enum class RootBrowseMode {
        ALL,
        RECENT,
        OFFLINE,
        SUGGESTED,
    }

    // Refreshes EXTRAS_KEY_COMPLETION_* on the current item's MediaMetadata. The 5s sessionExtras
    // job lives in AudioPlayerServiceInitializer (untouchable here), so this runs its own loop.
    private var completionExtrasRefreshJob: kotlinx.coroutines.Job? = null

    // Shake-to-extend is off only while the car is connected; without this it stayed off after one Auto session.
    // Session callbacks run on the application thread, so a plain set is enough.
    private val automotiveControllers = mutableSetOf<MediaSession.ControllerInfo>()

    @OptIn(UnstableApi::class)
    override fun onDisconnected(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ) {
        // Off only after the last car controller leaves (Auto can connect more than one).
        if (automotiveControllers.remove(controller) && automotiveControllers.isEmpty()) {
            service.sleepTimerManager?.isAutomotiveActive = false
        }
        super.onDisconnected(session, controller)
    }

    @OptIn(UnstableApi::class)
    override fun onConnectAsync(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.ConnectionResult> {
        ensureCompletionExtrasRefreshJob()

        // Build the accepted result synchronously, but defer returning it until initialization
        // completes so controllers never observe a half-initialized service (nullable delegates gap).
        fun buildResult(): MediaSession.ConnectionResult {
            val isSystemController =
                session.isMediaNotificationController(controller) ||
                    session.isAutomotiveController(controller) ||
                    session.isAutoCompanionController(controller)
            val isAppController = isAppController(controller)

            // ponytail: disable shake-to-extend while Auto is active (bumps false-trigger)
            if (session.isAutomotiveController(controller)) {
                automotiveControllers.add(controller)
                service.sleepTimerManager?.isAutomotiveActive = true
            }

            val availableCommands =
                if (isSystemController) {
                    val includeSleepTimerCommands =
                        !session.isAutomotiveController(controller) && isAppController
                    buildAvailableSessionCommands(
                        controller = controller,
                        includeSleepTimerCommands = includeSleepTimerCommands,
                        includePrivilegedCommands = isAppController,
                    )
                } else {
                    buildAvailableSessionCommands(
                        controller = controller,
                        includeSleepTimerCommands = isAppController,
                        includePrivilegedCommands = isAppController,
                    )
                }
            // NOTE: CustomLayout is NOT set here - it will be set separately after initialization
            // This follows Rhythm pattern to avoid MediaSessionLegacyStub conversion issues
            return MediaSession.ConnectionResult
                .AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(availableCommands)
                .build()
        }

        if (service.isFullyInitialized() || service.initializationCompleteFuture.isDone) {
            return Futures.immediateFuture(buildResult())
        }
        // Legacy MediaBrowser clients (Android Auto, older car/watch hosts) connect through
        // MediaLibraryServiceLegacyStub.onGetRoot, which BLOCKS the main thread until this result
        // arrives — but initialization completes in a coroutine on that same main thread. Deferring
        // here deadlocked a cold start from the car (endless spinner + ANR). Answer them at once.
        if (controller.controllerVersion == MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
            return Futures.immediateFuture(buildResult())
        }
        // Defer until initializationCompleteFuture completes; on init failure reject the controller.
        // ponytail: buildResult() inside transform so post-init state (e.g. sleepTimerManager) is fresh.
        val deferred =
            Futures.transform(
                service.initializationCompleteFuture,
                com.google.common.base
                    .Function<Void, MediaSession.ConnectionResult> { buildResult() },
                com.google.common.util.concurrent.MoreExecutors
                    .directExecutor(),
            )
        return Futures.catching(
            deferred,
            Exception::class.java,
            com.google.common.base.Function<Exception, MediaSession.ConnectionResult> { e ->
                LogUtils.e(
                    "AudioPlayerService",
                    "Initialization failed, rejecting controller ${controller.packageName}",
                    e,
                )
                MediaSession.ConnectionResult.reject()
            },
            com.google.common.util.concurrent.MoreExecutors
                .directExecutor(),
        )
    }

    // NOTE: onConnect is intentionally NOT overridden. In Media3 1.11.0 an onConnect override
    // takes precedence over onConnectAsync, which would defeat the async deferral above.

    /**
     * Handles media button events from physical buttons (e.g., headphones, Bluetooth devices).
     *
     * Inspired by lissen-android implementation for better hardware button support.
     */
    @RequiresApi(android.os.Build.VERSION_CODES.TIRAMISU)
    override fun onMediaButtonEvent(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        intent: Intent,
    ): Boolean {
        LogUtils.d("AudioPlayerService", "Media button event from: $controller")

        val keyEvent =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
            } ?: return super.onMediaButtonEvent(session, controller, intent)

        LogUtils.d("AudioPlayerService", "Got media key event: $keyEvent")

        // Nothing loaded (process was restarted): Media3's own handling asks onPlaybackResumption for the last book,
        // while service.play() on an empty player does nothing.
        val isPlayKey =
            keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
                keyEvent.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                keyEvent.keyCode == KeyEvent.KEYCODE_HEADSETHOOK
        if (isPlayKey && service.getActivePlayer().mediaItemCount == 0) {
            return super.onMediaButtonEvent(session, controller, intent)
        }

        when (keyEvent.keyCode) {
            KEYCODE_MEDIA_NEXT -> {
                // Single-action keys: only handle ACTION_DOWN
                if (keyEvent.action != KeyEvent.ACTION_DOWN) {
                    return super.onMediaButtonEvent(session, controller, intent)
                }
                if (service.headsetButtonsChangeChapter && service.currentFilePaths?.let { it.size > 1 } == true) {
                    // Opt-in (Settings): chapter navigation. Default is the seek below, since
                    // restarting a chapter from a headset/steering wheel is rarely wanted. service.next()
                    // routes through PlaybackController -> player.seekToNextMediaItem() with
                    // track-availability checks. Playlist size comes from currentFilePaths — the
                    // same signal the initializer uses as the authoritative playlist size.
                    service.next()
                    LogUtils.d("AudioPlayerService", "Media button: next chapter")
                } else {
                    // Default, or a single-file book: skip forward by the seek interval.
                    val forwardSeconds = service.mediaSessionManager?.getForwardDuration()?.toInt() ?: 30
                    service.forward(forwardSeconds)
                    LogUtils.d("AudioPlayerService", "Media button: forward ${forwardSeconds}s")
                }
                return true
            }
            KEYCODE_MEDIA_PREVIOUS -> {
                // Single-action keys: only handle ACTION_DOWN
                if (keyEvent.action != KeyEvent.ACTION_DOWN) {
                    return super.onMediaButtonEvent(session, controller, intent)
                }
                if (service.headsetButtonsChangeChapter && service.currentFilePaths?.let { it.size > 1 } == true) {
                    // Opt-in chapter navigation (see NEXT branch above).
                    service.previous()
                    LogUtils.d("AudioPlayerService", "Media button: previous chapter")
                } else {
                    // Default, or a single-file book: skip back by the seek interval.
                    val rewindSeconds = service.mediaSessionManager?.getRewindDuration()?.toInt() ?: 10
                    service.rewind(rewindSeconds)
                    LogUtils.d("AudioPlayerService", "Media button: rewind ${rewindSeconds}s")
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (keyEvent.action == KeyEvent.ACTION_DOWN) {
                    service.play()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (keyEvent.action == KeyEvent.ACTION_DOWN) {
                    service.pause()
                }
                return true
            }
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                val fwdSec = service.mediaSessionManager?.getForwardDuration()?.toInt() ?: 30
                mediaButtonHandler?.onMediaButtonEvent(
                    keyEvent.keyCode,
                    action = keyEvent.action,
                    onSingleClick = {
                        if (service.isPlaying) service.pause() else service.play()
                        LogUtils.d("AudioPlayerService", "Media button: Single click (Play/Pause)")
                    },
                    onDoubleClick = {
                        service.next()
                        LogUtils.d("AudioPlayerService", "Media button: Double click (Next)")
                    },
                    onTripleClick = {
                        service.previous()
                        LogUtils.d("AudioPlayerService", "Media button: Triple click (Previous)")
                    },
                    onLongPress = {
                        service.forward(fwdSec)
                        LogUtils.d("AudioPlayerService", "Media button: Long press (forward ${fwdSec}s)")
                    },
                )
                return true
            }
            else -> return super.onMediaButtonEvent(session, controller, intent)
        }
    }

    /**
     * Periodically refreshes EXTRAS_KEY_COMPLETION_STATUS / EXTRAS_KEY_COMPLETION_PERCENTAGE on the
     * current item's MediaMetadata. Without this the completion extras are frozen at whatever
     * onPlaybackResumption built, so Wear/Auto progress indicators never advance during playback.
     *
     * Started on first controller connect; the loop runs in playerServiceScope (Main dispatcher,
     * required for player getters) and is cancelled with the rest of the scope's children when the
     * service is released (AudioServiceReleaseHandler cancels playerServiceScope children).
     */
    private fun ensureCompletionExtrasRefreshJob() {
        if (completionExtrasRefreshJob != null) return
        completionExtrasRefreshJob =
            service.playerServiceScope.launch {
                var lastPublishedMediaId: String? = null
                var lastPublishedPercentage = -1.0
                while (true) {
                    delay(5_000L)
                    try {
                        val player = service.getActivePlayer()
                        val currentItem = player.currentMediaItem ?: continue
                        val durationMs = player.duration
                        if (durationMs <= 0 || durationMs == C.TIME_UNSET) continue
                        val positionMs = player.currentPosition
                        val percentage =
                            CompletionStatusHelper.calculateCompletionPercentage(positionMs, durationMs)
                        // Track switch always refreshes; otherwise only on a >=1% move so we never
                        // trigger a session broadcast for progress invisible to the second hand.
                        if (currentItem.mediaId == lastPublishedMediaId &&
                            kotlin.math.abs(percentage - lastPublishedPercentage) < 0.01
                        ) {
                            continue
                        }
                        if (refreshCurrentItemCompletionExtras(player, currentItem, positionMs, durationMs)) {
                            lastPublishedMediaId = currentItem.mediaId
                            lastPublishedPercentage = percentage
                        }
                    } catch (e: Exception) {
                        LogUtils.w("AudioPlayerService", "Failed to refresh completion extras", e)
                    }
                }
            }
    }

    /** Replaces the current item with one carrying fresh completion extras; false if skipped. */
    private fun refreshCurrentItemCompletionExtras(
        player: androidx.media3.common.Player,
        item: MediaItem,
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        val currentIndex = player.currentMediaItemIndex
        if (currentIndex < 0) return false
        // Merge into existing extras — playlist items may carry grouping/download keys we must keep.
        val completionExtras = CompletionStatusHelper.createCompletionExtras(positionMs, durationMs)
        val newExtras = Bundle(item.mediaMetadata.extras ?: Bundle.EMPTY)
        newExtras.putAll(completionExtras)
        // createCompletionExtras omits the percentage when not partially played — drop a stale value.
        if (!completionExtras.containsKey(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE)) {
            newExtras.remove(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE)
        }
        val newItem =
            item
                .buildUpon()
                .setMediaMetadata(
                    item.mediaMetadata
                        .buildUpon()
                        .setExtras(newExtras)
                        .build(),
                ).build()
        return try {
            // Same replaceMediaItem pattern as PlayerMetadataHandler's lock-screen artwork update.
            player.replaceMediaItem(currentIndex, newItem)
            true
        } catch (e: Exception) {
            LogUtils.w("AudioPlayerService", "Failed to update completion extras on current item", e)
            false
        }
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: androidx.media3.session.SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val customAction = customCommand.customAction
        if (isPrivilegedCommand(customAction) && !isAppController(controller)) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        if (isAutomotiveSleepTimerCommand(session, controller, customAction)) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }

        return when (customAction) {
            CUSTOM_COMMAND_PREVIOUS_CHAPTER -> {
                service.previous()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_NEXT_CHAPTER -> {
                service.next()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_CYCLE_SPEED -> {
                // One tap = next step; past 2x wraps to 1x. Speeds in between snap to the next step.
                val current = service.getActivePlayer().playbackParameters.speed
                val next = CAR_SPEEDS.firstOrNull { it > current + 0.01f } ?: CAR_SPEEDS.first()
                // The label refreshes from MediaSessionManager's onPlaybackParametersChanged.
                service.playbackController?.setSpeed(next)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_CYCLE_SLEEP_TIMER -> {
                // off → 15 → 30 → 60 min → end of chapter → off
                val minutesLeft = (service.getSleepTimerRemainingSeconds() ?: 0) / 60
                when {
                    service.isSleepTimerEndOfChapter() -> service.cancelSleepTimer()
                    !service.isSleepTimerActive() -> service.setSleepTimerMinutes(15)
                    minutesLeft < 30 -> service.setSleepTimerMinutes(30)
                    minutesLeft < 60 -> service.setSleepTimerMinutes(60)
                    else -> service.setSleepTimerEndOfChapterOrFallback()
                }
                service.mediaSessionLayoutHelper.refresh()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_REWIND -> {
                val rewindSeconds = service.mediaSessionManager?.getRewindDuration()?.toInt() ?: 10
                service.rewind(rewindSeconds)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_FORWARD -> {
                val forwardSeconds = service.mediaSessionManager?.getForwardDuration()?.toInt() ?: 30
                service.forward(forwardSeconds)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_SET_PLAYLIST -> {
                handleSetPlaylistCommand(session = session, controller = controller, args = args)
            }
            CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES -> {
                val minutes = args.getInt(ARG_MINUTES, 0)
                if (minutes > 0) {
                    service.setSleepTimerMinutes(minutes)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else {
                    Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                }
            }
            CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_CHAPTER -> {
                val chapterModeApplied = service.setSleepTimerEndOfChapterOrFallback()
                val resultBundle =
                    Bundle().apply {
                        putBoolean(ARG_RESULT_FALLBACK_TO_TRACK_END, !chapterModeApplied)
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_TRACK -> {
                service.setSleepTimerEndOfTrack()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_CANCEL_SLEEP_TIMER -> {
                service.cancelSleepTimer()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_GET_SLEEP_TIMER_REMAINING -> {
                val remaining = service.getSleepTimerRemainingSeconds()
                val resultBundle =
                    Bundle().apply {
                        if (remaining != null) {
                            putInt(ARG_RESULT_REMAINING, remaining)
                        }
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_IS_SLEEP_TIMER_ACTIVE -> {
                val isActive = service.isSleepTimerActive()
                val resultBundle =
                    Bundle().apply {
                        putBoolean(ARG_RESULT_ACTIVE, isActive)
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_CHAPTER -> {
                val isEndOfChapter = service.isSleepTimerEndOfChapter()
                val resultBundle =
                    Bundle().apply {
                        putBoolean(ARG_RESULT_END_OF_CHAPTER, isEndOfChapter)
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_TRACK -> {
                val isEndOfTrack = service.isSleepTimerEndOfTrack()
                val resultBundle =
                    Bundle().apply {
                        putBoolean(ARG_RESULT_END_OF_TRACK, isEndOfTrack)
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_GET_CURRENT_GROUP_PATH -> {
                val groupPath = service.currentGroupPath
                val resultBundle =
                    Bundle().apply {
                        if (groupPath != null) {
                            putString(ARG_RESULT_GROUP_PATH, groupPath)
                        }
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_GET_CURRENT_FILE_PATHS -> {
                val filePaths = service.currentFilePaths
                val resultBundle =
                    Bundle().apply {
                        if (filePaths != null) {
                            putStringArray(ARG_RESULT_FILE_PATHS, filePaths.toTypedArray())
                        }
                    }
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, resultBundle))
            }
            CUSTOM_COMMAND_INITIALIZE_VISUALIZER -> {
                service.initializeVisualizer()
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            CUSTOM_COMMAND_SET_VISUALIZER_ENABLED -> {
                val enabled = args.getBoolean(ARG_VISUALIZER_ENABLED, false)
                service.setVisualizerEnabled(enabled)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            else -> Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
    }

    /**
     * Handles setPlaylist command with complex parameters.
     * Uses coroutines to handle async callback.
     */
    private fun handleSetPlaylistCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val future =
            service.playerServiceScope.future {
                try {
                    val parsedArgs = SetPlaylistCommandArgsParser.parse(args)
                    if (parsedArgs == null) {
                        return@future SetPlaylistCommandResultPolicy.badValue()
                    }

                    // Use CompletableDeferred to wait for callback
                    val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()

                    service.setPlaylist(
                        filePaths = parsedArgs.filePaths,
                        playlistItems = parsedArgs.playlistItems,
                        metadata = parsedArgs.metadata,
                        initialTrackIndex = parsedArgs.initialTrackIndex,
                        initialPosition = parsedArgs.initialPositionMs,
                        groupPath = parsedArgs.groupPath,
                        callback = { success, exception ->
                            if (exception != null) {
                                LogUtils.e("AudioPlayerService", "setPlaylist failed", exception)
                            }
                            if (!deferred.isCompleted) {
                                deferred.complete(success)
                            }
                        },
                    )

                    // Wait for callback with timeout
                    val result =
                        try {
                            val success =
                                withTimeout(30000) {
                                    // 30 seconds timeout
                                    deferred.await()
                                }
                            if (success) {
                                SetPlaylistCommandResultPolicy.success()
                            } else {
                                SetPlaylistCommandResultPolicy.callbackFailed()
                            }
                        } catch (e: TimeoutCancellationException) {
                            LogUtils.e("AudioPlayerService", "setPlaylist timeout", e)
                            SetPlaylistCommandResultPolicy.timeout()
                        }

                    if (result.resultCode == SessionResult.RESULT_SUCCESS) {
                        // Notify connected browsers that root children changed after playlist update.
                        notifyLibraryRootsChanged(session)
                    }
                    result
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    LogUtils.e("AudioPlayerService", "Error in handleSetPlaylistCommand", e)
                    SetPlaylistCommandResultPolicy.exception(e)
                }
            }
        return future
    }

    private fun buildAvailableSessionCommands(
        controller: MediaSession.ControllerInfo,
        includeSleepTimerCommands: Boolean,
        includePrivilegedCommands: Boolean,
    ): androidx.media3.session.SessionCommands {
        val builder =
            (
                if (controller.isTrusted) {
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                } else {
                    MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_AND_LIBRARY_COMMANDS
                }
            ).buildUpon()

        // Keep Media3's read-only contract for untrusted controllers. System media controllers
        // are trusted and still receive these actions.
        if (controller.isTrusted) {
            builder
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_REWIND, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_FORWARD, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_PREVIOUS_CHAPTER, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_NEXT_CHAPTER, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_CYCLE_SPEED, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_CYCLE_SLEEP_TIMER, Bundle.EMPTY))
        }

        if (includePrivilegedCommands) {
            builder
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_SET_PLAYLIST, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_GET_CURRENT_GROUP_PATH, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_GET_CURRENT_FILE_PATHS, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_INITIALIZE_VISUALIZER, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_SET_VISUALIZER_ENABLED, Bundle.EMPTY))
        }

        if (includeSleepTimerCommands) {
            builder
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES, Bundle.EMPTY))
                .add(
                    androidx.media3.session.SessionCommand(CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_CHAPTER, Bundle.EMPTY),
                ).add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_TRACK, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_CANCEL_SLEEP_TIMER, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_GET_SLEEP_TIMER_REMAINING, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_IS_SLEEP_TIMER_ACTIVE, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_CHAPTER, Bundle.EMPTY))
                .add(androidx.media3.session.SessionCommand(CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_TRACK, Bundle.EMPTY))
        }
        return builder.build()
    }

    private fun isAppController(controller: MediaSession.ControllerInfo): Boolean =
        controller.isTrusted && controller.packageName == service.packageName

    private fun isPrivilegedCommand(action: String): Boolean =
        action == CUSTOM_COMMAND_SET_PLAYLIST ||
            action == CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES ||
            action == CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_CHAPTER ||
            action == CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_TRACK ||
            action == CUSTOM_COMMAND_CANCEL_SLEEP_TIMER ||
            action == CUSTOM_COMMAND_GET_SLEEP_TIMER_REMAINING ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_ACTIVE ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_CHAPTER ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_TRACK ||
            action == CUSTOM_COMMAND_GET_CURRENT_GROUP_PATH ||
            action == CUSTOM_COMMAND_GET_CURRENT_FILE_PATHS ||
            action == CUSTOM_COMMAND_INITIALIZE_VISUALIZER ||
            action == CUSTOM_COMMAND_SET_VISUALIZER_ENABLED

    private fun isAutomotiveSleepTimerCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        action: String,
    ): Boolean {
        if (!session.isAutomotiveController(controller)) {
            return false
        }
        return action == CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES ||
            action == CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_CHAPTER ||
            action == CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_TRACK ||
            action == CUSTOM_COMMAND_CANCEL_SLEEP_TIMER ||
            action == CUSTOM_COMMAND_GET_SLEEP_TIMER_REMAINING ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_ACTIVE ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_CHAPTER ||
            action == CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_TRACK
    }

    private suspend fun notifyLibraryRootsChanged(session: MediaSession) {
        val librarySession = session as? MediaLibraryService.MediaLibrarySession ?: return
        val rootCount = estimateRootChildrenCount()
        librarySession.notifyChildrenChanged(ROOT_ID_LIBRARY, rootCount, null)
        librarySession.notifyChildrenChanged(ROOT_ID_RECENT, rootCount.coerceAtMost(1), null)
        librarySession.notifyChildrenChanged(ROOT_ID_OFFLINE, rootCount, null)
        librarySession.notifyChildrenChanged(ROOT_ID_SUGGESTED, rootCount, null)
    }

    private suspend fun estimateRootChildrenCount(): Int {
        val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
        val persistedGroupPath = persistedState?.groupPath
        val downloads = torrentDownloadRepository.getAllFlow().firstOrNull() ?: emptyList()
        val hasPersisted = persistedGroupPath != null
        val dedupedDownloadsCount =
            downloads.count { download ->
                !hasPersisted || download.hash != persistedGroupPath
            }
        return dedupedDownloadsCount + if (hasPersisted) 1 else 0
    }

    public companion object {
        public const val CUSTOM_COMMAND_REWIND: String = "com.jabook.app.jabook.rewind"
        public const val CUSTOM_COMMAND_FORWARD: String = "com.jabook.app.jabook.forward"
        public const val CUSTOM_COMMAND_PREVIOUS_CHAPTER: String = "com.jabook.app.jabook.previousChapter"
        public const val CUSTOM_COMMAND_NEXT_CHAPTER: String = "com.jabook.app.jabook.nextChapter"
        public const val CUSTOM_COMMAND_CYCLE_SPEED: String = "com.jabook.app.jabook.cycleSpeed"
        public const val CUSTOM_COMMAND_CYCLE_SLEEP_TIMER: String = "com.jabook.app.jabook.cycleSleepTimer"
        private val CAR_SPEEDS = floatArrayOf(1f, 1.25f, 1.5f, 1.75f, 2f)

        // Playlist management commands
        public const val CUSTOM_COMMAND_SET_PLAYLIST: String = "com.jabook.app.jabook.setPlaylist"

        // Sleep timer commands
        public const val CUSTOM_COMMAND_SET_SLEEP_TIMER_MINUTES: String = "com.jabook.app.jabook.setSleepTimerMinutes"
        public const val CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_CHAPTER: String = "com.jabook.app.jabook.setSleepTimerEndOfChapter"
        public const val CUSTOM_COMMAND_SET_SLEEP_TIMER_END_OF_TRACK: String = "com.jabook.app.jabook.setSleepTimerEndOfTrack"
        public const val CUSTOM_COMMAND_CANCEL_SLEEP_TIMER: String = "com.jabook.app.jabook.cancelSleepTimer"
        public const val CUSTOM_COMMAND_GET_SLEEP_TIMER_REMAINING: String = "com.jabook.app.jabook.getSleepTimerRemaining"
        public const val CUSTOM_COMMAND_IS_SLEEP_TIMER_ACTIVE: String = "com.jabook.app.jabook.isSleepTimerActive"
        public const val CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_CHAPTER: String = "com.jabook.app.jabook.isSleepTimerEndOfChapter"
        public const val CUSTOM_COMMAND_IS_SLEEP_TIMER_END_OF_TRACK: String = "com.jabook.app.jabook.isSleepTimerEndOfTrack"

        // Service state commands
        public const val CUSTOM_COMMAND_GET_CURRENT_GROUP_PATH: String = "com.jabook.app.jabook.getCurrentGroupPath"
        public const val CUSTOM_COMMAND_GET_CURRENT_FILE_PATHS: String = "com.jabook.app.jabook.getCurrentFilePaths"
        public const val CUSTOM_COMMAND_INITIALIZE_VISUALIZER: String = "com.jabook.app.jabook.initializeVisualizer"
        public const val CUSTOM_COMMAND_SET_VISUALIZER_ENABLED: String = "com.jabook.app.jabook.setVisualizerEnabled"

        // Bundle keys for command arguments
        public const val ARG_FILE_PATHS: String = "filePaths"
        public const val ARG_MEDIA_IDS: String = "mediaIds"
        public const val ARG_CLIP_STARTS_MS: String = "clipStartsMs"
        public const val ARG_CLIP_ENDS_MS: String = "clipEndsMs"
        public const val ARG_METADATA: String = "metadata"
        public const val ARG_INITIAL_TRACK_INDEX: String = "initialTrackIndex"
        public const val ARG_INITIAL_POSITION: String = "initialPosition"
        public const val ARG_GROUP_PATH: String = "groupPath"
        public const val ARG_MINUTES: String = "minutes"
        public const val ARG_VISUALIZER_ENABLED: String = "visualizerEnabled"
        public const val ARG_RESULT_REMAINING: String = "remaining"
        public const val ARG_RESULT_ACTIVE: String = "active"
        public const val ARG_RESULT_END_OF_CHAPTER: String = "endOfChapter"
        public const val ARG_RESULT_END_OF_TRACK: String = "endOfTrack"
        public const val ARG_RESULT_FALLBACK_TO_TRACK_END: String = "fallbackToTrackEnd"
        public const val ARG_RESULT_GROUP_PATH: String = "groupPath"
        public const val ARG_RESULT_FILE_PATHS: String = "filePaths"

        public const val ROOT_ID: String = "root"
        public const val ROOT_ID_RECENT: String = "root_recent"
        public const val ROOT_ID_OFFLINE: String = "root_offline"
        public const val ROOT_ID_SUGGESTED: String = "root_suggested"

        /** "Library" tab under [ROOT_ID]: all books (browse mode ALL). */
        public const val ROOT_ID_LIBRARY: String = "root_library"

        /** Car item id of an app-library book: "book:<bookId>". */
        public const val BOOK_ID_PREFIX: String = "book:"
        private const val RECENT_BOOKS_LIMIT = 10
    }

    // Minimal implementation for library operations (required by MediaLibrarySession.Callback)
    // These are not used in our case, but must be implemented
    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        // Synchronous on purpose: legacy browsers (Android Auto) reach this through
        // MediaLibraryServiceLegacyStub.onGetRoot, which blocks the main thread while Media3 delivers
        // the result via that same thread — an async future here deadlocked the car (spinner + ANR).
        // Building the root is cheap: no IO.
        Futures.immediateFuture(
            run {
                val browseMode = resolveBrowseModeFromParams(params)
                val rootMediaId = rootIdForBrowseMode(browseMode)

                // Log recommended media art size for optimization (Android Auto provides size hints)
                val recommendedArtSize = MediaMetadataExtrasHelper.getRecommendedArtSize(params)
                LogUtils.d(
                    "LibrarySession",
                    "Recommended media art size: ${recommendedArtSize}px (from Android Auto/browser)",
                )

                // Create content style preferences for Android Auto
                val rootExtras =
                    MediaMetadataExtrasHelper
                        .createRootExtras()
                        .apply {
                            putString("jabook.library.root_mode", browseMode.name)
                        }

                val rootItem =
                    MediaItem
                        .Builder()
                        .setMediaId(rootMediaId)
                        .setMediaMetadata(
                            MediaMetadata
                                .Builder()
                                .setTitle(service.getString(com.jabook.app.jabook.R.string.media3_library_root_title))
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                                .setExtras(rootExtras)
                                .build(),
                        ).build()

                // Return root with style preferences in params too
                val resultParams =
                    MediaLibraryService.LibraryParams
                        .Builder()
                        .setExtras(rootExtras)
                        .build()

                LibraryResult.ofItem(rootItem, resultParams)
            },
        )

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        service.playerServiceScope.future(Dispatchers.IO) {
            if (isRootId(mediaId)) {
                val rootItem =
                    MediaItem
                        .Builder()
                        .setMediaId(mediaId)
                        .setMediaMetadata(
                            MediaMetadata
                                .Builder()
                                .setTitle(service.getString(com.jabook.app.jabook.R.string.media3_library_root_title))
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                                .build(),
                        ).build()
                return@future LibraryResult.ofItem(rootItem, null)
            }

            // 1. Check Persisted State (Last Played) - Fast Path
            val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
            if (persistedState != null) {
                if (mediaId == persistedState.groupPath) {
                    val bookTitle = persistedState.metadata?.get("title") ?: "Last Played"
                    val metadataBuilder =
                        MediaMetadata
                            .Builder()
                            .setTitle(bookTitle)
                            .setIsBrowsable(true)
                            .setIsPlayable(false)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)

                    persistedState.metadata?.get("artist")?.let { metadataBuilder.setArtist(it) }
                    persistedState.metadata?.get("coverPath")?.let { coverPath ->
                        if (coverPath.isNotEmpty()) {
                            val artworkFile = File(coverPath)
                            if (artworkFile.exists()) {
                                metadataBuilder.setArtworkUri(ArtworkContentProvider.uriFor(service, artworkFile))
                            }
                        }
                    }

                    val bookItem =
                        MediaItem
                            .Builder()
                            .setMediaId(persistedState.groupPath)
                            .setMediaMetadata(metadataBuilder.build())
                            .build()
                    return@future LibraryResult.ofItem(bookItem, null)
                }
            }

            // 2. Check Repository for Download (Album/Book)
            val download = torrentDownloadRepository.getByHash(mediaId)
            if (download != null) {
                // Contract (MediaLibraryService.java:163-165): every returned item must
                // specify BOTH isBrowsable and isPlayable.
                @Suppress("DEPRECATION")
                val metadataBuilder =
                    MediaMetadata
                        .Builder()
                        .setTitle(download.name)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setFolderType(MediaMetadata.FOLDER_TYPE_ALBUMS)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)

                // Add extras if needed (download status etc.)
                val extras =
                    Bundle().apply {
                        val isDownloaded =
                            download.state == com.jabook.app.jabook.compose.data.torrent.TorrentState.COMPLETED ||
                                download.state == com.jabook.app.jabook.compose.data.torrent.TorrentState.SEEDING
                        MediaMetadataExtrasHelper.run { addDownloadStatus(isDownloaded) }
                    }
                metadataBuilder.setExtras(extras)

                val item =
                    LibraryResult.ofItem(
                        MediaItem
                            .Builder()
                            .setMediaId(download.hash)
                            .setMediaMetadata(metadataBuilder.build())
                            .build(),
                        null,
                    )
                return@future item
            }

            // 3. Check for File (Chapter/Track)
            // This covers files in persisted state AND generic files from repository
            val file = File(mediaId)
            if (file.exists() && file.isFile) {
                val chapterMetadata =
                    MediaMetadata
                        .Builder()
                        .setTitle(file.nameWithoutExtension)
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                        .build()

                val item =
                    LibraryResult.ofItem(
                        MediaItem
                            .Builder()
                            .setMediaId(mediaId)
                            .setUri(android.net.Uri.fromFile(file))
                            .setMediaMetadata(chapterMetadata)
                            .build(),
                        null,
                    )
                return@future item
            }

            LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        service.playerServiceScope.future(Dispatchers.IO) {
            // Car hosts render the root's children as tabs (browsable only, usually max 4), so the
            // main root lists tabs, not books — listing books there showed at most 4 in the car.
            if (parentId == ROOT_ID) {
                return@future LibraryResult.ofItemList(ImmutableList.copyOf(rootTabs()), params)
            }
            val browseMode = resolveBrowseMode(parentId = parentId, params = params)
            // The app's own library (Room) is the source of truth: books from user folders were
            // invisible in the car when this listed torrent downloads only. Torrent/persisted
            // fallbacks below stay for an empty library.
            if (isRootId(parentId)) {
                val books = libraryBookItems(browseMode)
                if (books.isNotEmpty()) {
                    return@future LibraryResult.ofItemList(ImmutableList.copyOf(books.paginate(page, pageSize)), params)
                }
            }
            val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
            val items = mutableListOf<MediaItem>()

            // 1. "Last Played" Item
            if (isRootId(parentId) && persistedState != null) {
                val isPersistedStateOffline = persistedState.filePaths.all { File(it).isFile }
                val shouldIncludeLastPlayed =
                    when (browseMode) {
                        RootBrowseMode.ALL -> true
                        RootBrowseMode.RECENT -> true
                        RootBrowseMode.SUGGESTED -> true
                        RootBrowseMode.OFFLINE -> isPersistedStateOffline
                    }
                if (shouldIncludeLastPlayed) {
                    val bookTitle = persistedState.metadata?.get("title") ?: "Last Played"
                    val metadataBuilder =
                        MediaMetadata
                            .Builder()
                            .setTitle(bookTitle)
                            .setIsBrowsable(true)
                            .setIsPlayable(false)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)

                    persistedState.metadata?.get("artist")?.let { metadataBuilder.setArtist(it) }
                    persistedState.metadata?.get("coverPath")?.let { coverPath ->
                        if (coverPath.isNotEmpty()) {
                            val artworkFile = File(coverPath)
                            if (artworkFile.exists()) {
                                metadataBuilder.setArtworkUri(ArtworkContentProvider.uriFor(service, artworkFile))
                            }
                        }
                    }

                    // Create comprehensive metadata extras (completion, download status, grouping, etc.)
                    val totalDuration = persistedState.filePaths.sumOf { getDurationForFile(it) ?: 0L }
                    val metadataExtras =
                        CompletionStatusHelper
                            .createCompletionExtras(
                                positionMs = persistedState.currentPosition,
                                durationMs = totalDuration,
                            ).apply {
                                // Download status: check if files exist locally
                                val isDownloaded = persistedState.filePaths.all { File(it).isFile }
                                MediaMetadataExtrasHelper.run { addDownloadStatus(isDownloaded) }

                                // Content grouping for series
                                persistedState.metadata?.get("series")?.let { series ->
                                    MediaMetadataExtrasHelper.run { addContentGroup(series) }
                                }

                                // Explicit content flag
                                val isExplicit = persistedState.metadata?.get("isExplicit")?.toBoolean() ?: false
                                MediaMetadataExtrasHelper.run { addExplicitFlag(isExplicit) }

                                // Grid view for books with cover art
                                MediaMetadataExtrasHelper.run {
                                    addPlayableStyle(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                                }
                            }
                    metadataBuilder.setExtras(metadataExtras)
                    // ponytail: browse items carry no MediaItem duration; controllers render
                    // "0:00" rows without it — use the persisted/cache-derived total.
                    if (totalDuration > 0) metadataBuilder.setDurationMs(totalDuration)

                    items.add(
                        MediaItem
                            .Builder()
                            .setMediaId(persistedState.groupPath)
                            .setMediaMetadata(metadataBuilder.build())
                            .build(),
                    )
                }
            }

            // 2. All Downloads from Repository
            if (isRootId(parentId)) {
                try {
                    val downloads = torrentDownloadRepository.getAllFlow().firstOrNull() ?: emptyList()
                    val filteredDownloads =
                        downloads
                            .asSequence()
                            .filter { download ->
                                // Skip if it's the same as Last Played to avoid duplicates
                                persistedState == null || download.hash != persistedState.groupPath
                            }.filter { download ->
                                when (browseMode) {
                                    RootBrowseMode.ALL -> true
                                    RootBrowseMode.RECENT -> false
                                    RootBrowseMode.OFFLINE -> isDownloadOffline(download)
                                    RootBrowseMode.SUGGESTED -> isDownloadOffline(download)
                                }
                            }.let { sequence ->
                                if (browseMode == RootBrowseMode.SUGGESTED) {
                                    sequence.take(10)
                                } else {
                                    sequence
                                }
                            }.toList()

                    for (download in filteredDownloads) {
                        val metadataBuilder =
                            MediaMetadata
                                .Builder()
                                .setTitle(download.name)
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)

                        // Set cover if available (assuming cover path might be in download path or handled elsewhere)
                        // For now we don't have direct cover path in TorrentDownload model easily accessible without parsing
                        // But if we did, we would set it here.

                        val extras =
                            Bundle().apply {
                                // Download status
                                val isDownloaded =
                                    download.state == com.jabook.app.jabook.compose.data.torrent.TorrentState.COMPLETED ||
                                        download.state ==
                                        com.jabook.app.jabook.compose.data.torrent.TorrentState.SEEDING
                                MediaMetadataExtrasHelper.run { addDownloadStatus(isDownloaded) }

                                MediaMetadataExtrasHelper.run {
                                    addPlayableStyle(MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                                }
                            }
                        metadataBuilder.setExtras(extras)

                        items.add(
                            MediaItem
                                .Builder()
                                .setMediaId(download.hash)
                                .setMediaMetadata(metadataBuilder.build())
                                .build(),
                        )
                    }
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    LogUtils.e("LibrarySession", "Failed to load downloads", e)
                }
            } else if (!isRootId(parentId)) {
                // 3. Browse specific book (by Hash)
                val download = torrentDownloadRepository.getByHash(parentId)
                if (download != null) {
                    val sortedFiles = download.files.sortedBy { it.path }
                    for (file in sortedFiles) {
                        val f = File(file.path)
                        if (!f.isFile) continue
                        val chapterMetadata =
                            MediaMetadata
                                .Builder()
                                .setTitle(f.name)
                                .setIsBrowsable(false)
                                .setIsPlayable(true)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                                .build()

                        items.add(
                            MediaItem
                                .Builder()
                                .setMediaId(file.path)
                                .setUri(android.net.Uri.fromFile(f))
                                .setMediaMetadata(chapterMetadata)
                                .build(),
                        )
                    }
                } else if (persistedState != null && parentId == persistedState.groupPath) {
                    // Fallback to persisted state
                    for (filePath in persistedState.filePaths) {
                        val file = File(filePath)
                        if (file.isFile) {
                            val chapterMetadata =
                                MediaMetadata
                                    .Builder()
                                    .setTitle(file.nameWithoutExtension)
                                    .setIsBrowsable(false)
                                    .setIsPlayable(true)
                                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                                    .build()

                            items.add(
                                MediaItem
                                    .Builder()
                                    .setMediaId(filePath)
                                    .setUri(android.net.Uri.fromFile(file))
                                    .setMediaMetadata(chapterMetadata)
                                    .build(),
                            )
                        }
                    }
                }
            }

            LibraryResult.ofItemList(ImmutableList.copyOf(items.paginate(page, pageSize)), params)
        }

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> =
        service.playerServiceScope.future(Dispatchers.IO) {
            val libraryHits = searchLibraryBooks(query)
            if (libraryHits.isNotEmpty()) {
                session.notifySearchResultChanged(browser, query, libraryHits.size, params)
                return@future LibraryResult.ofVoid(params)
            }
            val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
            var count = 0
            if (persistedState != null) {
                val title = persistedState.metadata?.get("title") ?: ""
                // Simple search implementation checking title
                if (title.contains(query, ignoreCase = true)) {
                    count = 1
                }
            }

            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid(params)
        }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        service.playerServiceScope.future(Dispatchers.IO) {
            val libraryHits = searchLibraryBooks(query)
            if (libraryHits.isNotEmpty()) {
                return@future LibraryResult.ofItemList(ImmutableList.copyOf(libraryHits.paginate(page, pageSize)), params)
            }
            val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
            val items = mutableListOf<MediaItem>()

            if (persistedState != null) {
                val title = persistedState.metadata?.get("title") ?: ""
                if (title.contains(query, ignoreCase = true)) {
                    val bookTitle = persistedState.metadata?.get("title") ?: "Last Played"
                    val metadataBuilder =
                        MediaMetadata
                            .Builder()
                            .setTitle(bookTitle)
                            .setIsBrowsable(true)
                            .setIsPlayable(false)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)

                    persistedState.metadata?.get("artist")?.let { metadataBuilder.setArtist(it) }
                    persistedState.metadata?.get("coverPath")?.let { coverPath ->
                        if (coverPath.isNotEmpty()) {
                            val artworkFile = File(coverPath)
                            if (artworkFile.exists()) {
                                metadataBuilder.setArtworkUri(ArtworkContentProvider.uriFor(service, artworkFile))
                            }
                        }
                    }

                    // Add comprehensive metadata for search results
                    val totalDuration = persistedState.filePaths.sumOf { getDurationForFile(it) ?: 0L }
                    val metadataExtras =
                        CompletionStatusHelper
                            .createCompletionExtras(
                                positionMs = persistedState.currentPosition,
                                durationMs = totalDuration,
                            ).apply {
                                val isDownloaded = persistedState.filePaths.all { File(it).exists() }
                                MediaMetadataExtrasHelper.run { addDownloadStatus(isDownloaded) }
                                persistedState.metadata
                                    ?.get(
                                        "series",
                                    )?.let { MediaMetadataExtrasHelper.run { addContentGroup(it) } }
                                val isExplicit = persistedState.metadata?.get("isExplicit")?.toBoolean() ?: false
                                MediaMetadataExtrasHelper.run { addExplicitFlag(isExplicit) }
                            }
                    metadataBuilder.setExtras(metadataExtras)
                    // ponytail: same as onGetChildren — search rows need a duration to render
                    if (totalDuration > 0) metadataBuilder.setDurationMs(totalDuration)

                    items.add(
                        MediaItem
                            .Builder()
                            .setMediaId(persistedState.groupPath)
                            .setMediaMetadata(metadataBuilder.build())
                            .build(),
                    )
                }
            }

            LibraryResult.ofItemList(ImmutableList.copyOf(items.paginate(page, pageSize)), params)
        }

    /**
     * Handles playback resumption when user taps on media item in Quick Settings carousel.
     *
     * This is called by the system when user wants to resume playback from a previous session.
     * Based on Media3 DemoMediaLibrarySessionCallback example.
     */
    private suspend fun lastSavedPosition(
        groupPath: String,
    ): com.jabook.app.jabook.audio.data.local.database.entity.PlaybackPositionEntity? {
        if (!service.isPlaybackPositionRepositoryInitialized()) return null
        val result =
            service.playbackPositionRepository
                .getPosition(groupPath)
                .firstOrNull { it !is com.jabook.app.jabook.audio.core.result.Result.Loading }
        return (result as? com.jabook.app.jabook.audio.core.result.Result.Success)?.data
    }

    @OptIn(UnstableApi::class) // onPlaybackResumption callback + MediaItemsWithStartPosition
    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        service.playerServiceScope.future(Dispatchers.IO) {
            // Check if book is completed - don't resume completed books
            if (service.isBookCompleted) {
                LogUtils.d(
                    "AudioPlayerService",
                    "Book is completed, skipping playback resumption",
                )
                return@future MediaSession.MediaItemsWithStartPosition(
                    emptyList(),
                    0,
                    0L,
                )
            }

            // Try to load full playlist state first (New Logic)
            val persistedState = playerPersistenceManager.retrievePersistedPlayerState()

            if (persistedState != null && persistedState.filePaths.isNotEmpty()) {
                LogUtils.d(
                    "AudioPlayerService",
                    "Resuming playback from persisted full state: group=${persistedState.groupPath}, " +
                        "tracks=${persistedState.filePaths.size}, index=${persistedState.currentIndex}",
                )

                // The snapshot is written once per setPlaylist; Room holds the live progress.
                val saved = lastSavedPosition(persistedState.groupPath)
                val resumeIndex = saved?.trackIndex ?: persistedState.currentIndex
                var resumePosition = saved?.position ?: persistedState.currentPosition

                val playlist = mutableListOf<MediaItem>()
                val keptItems = mutableListOf<PlaylistItem>()
                for ((index, item) in persistedState.playlistItems.withIndex()) {
                    val filePath = item.path
                    val file = File(filePath)
                    if (file.isFile) {
                        val uri = android.net.Uri.fromFile(file)
                        val metadataBuilder = MediaMetadata.Builder()

                        // Use filename as default title
                        metadataBuilder.setTitle(file.nameWithoutExtension)

                        // If this is the current item, add extra metadata if available
                        if (index == resumeIndex) {
                            // Add completion extras
                            val durationMs = getDurationForFile(filePath) ?: 0L
                            if (durationMs > 0) {
                                val extras = Bundle()
                                extras.putInt(
                                    MediaConstants.EXTRAS_KEY_COMPLETION_STATUS,
                                    MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED,
                                )
                                val completionPercentage =
                                    kotlin.math.max(
                                        0.0,
                                        kotlin.math.min(
                                            1.0,
                                            resumePosition.toDouble() / durationMs,
                                        ),
                                    )
                                extras.putDouble(
                                    MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE,
                                    completionPercentage,
                                )
                                metadataBuilder.setExtras(extras)

                                LogUtils.d(
                                    "AudioPlayerService",
                                    "Added completion extras: ${completionPercentage * 100}%",
                                )
                            }
                        }

                        // Every chapter carries the book's title, author and cover (same shape as the app's own
                        // queue): with only the current one filled in, the next chapter showed a bare file name.
                        val artist = persistedState.metadata?.get("artist")?.takeIf { it.isNotEmpty() }
                        artist?.let(metadataBuilder::setArtist)
                        persistedState.metadata?.get("title")?.takeIf { it.isNotEmpty() }?.let {
                            metadataBuilder.setTitle(it).setDisplayTitle(it)
                        }
                        val chapterTitle =
                            com.jabook.app.jabook.compose.core.util.ChapterUtils.displayTitle(
                                item.title ?: file.nameWithoutExtension,
                                index,
                                service.getString(com.jabook.app.jabook.R.string.chapter_prefix),
                            )
                        metadataBuilder.setSubtitle(listOfNotNull(chapterTitle, artist).joinToString(" · "))
                        persistedState.metadata?.get("coverPath")?.takeIf { it.isNotEmpty() }?.let { coverPath ->
                            val artworkFile = File(coverPath)
                            if (artworkFile.exists()) {
                                metadataBuilder.setArtworkUri(ArtworkContentProvider.uriFor(service, artworkFile))
                            }
                        }

                        keptItems.add(item)
                        playlist.add(
                            MediaItem
                                .Builder()
                                .setUri(uri)
                                .setMediaId(item.mediaId)
                                .setMediaMetadata(metadataBuilder.build())
                                .apply {
                                    if (item.clipStartPositionMs != null || item.clipEndPositionMs != null) {
                                        setClippingConfiguration(
                                            MediaItem.ClippingConfiguration
                                                .Builder()
                                                .apply {
                                                    item.clipStartPositionMs?.let(::setStartPositionMs)
                                                    item.clipEndPositionMs?.let(::setEndPositionMs)
                                                }.build(),
                                        )
                                    }
                                }.build(),
                        )
                    } else {
                        LogUtils.w(
                            "AudioPlayerService",
                            "Skipping missing file in restored playlist: $filePath",
                        )
                    }
                }

                if (playlist.isNotEmpty()) {
                    var correctedIndex = resumeIndex
                    if (resumeIndex in persistedState.playlistItems.indices) {
                        val currentMediaId = persistedState.playlistItems[resumeIndex].mediaId
                        val newIndex = playlist.indexOfFirst { it.mediaId == currentMediaId }
                        correctedIndex = newIndex
                    } else {
                        correctedIndex = -1
                    }
                    if (correctedIndex < 0) {
                        // The saved position belongs to the chapter that is gone.
                        correctedIndex = 0
                        resumePosition = 0L
                    }

                    correctedIndex = correctedIndex.coerceIn(0, playlist.size - 1)

                    LogUtils.i(
                        "AudioPlayerService",
                        "Restoring full playlist: ${playlist.size} items, index=$correctedIndex",
                    )

                    if (!isForPlayback) {
                        return@future MediaSession.MediaItemsWithStartPosition(
                            listOf(playlist[correctedIndex]),
                            0,
                            resumePosition,
                        )
                    }

                    // Restore persisted playback speed: after reboot the player is rebuilt
                    // with the Media3 default (1.0x), so reapply the user's last speed
                    // before the system controller starts playback.
                    val speed = persistedState.speed
                    if (speed != PlayerPersistenceManager.DEFAULT_PLAYBACK_SPEED) {
                        // The player throws when it is touched off its own thread.
                        withContext(Dispatchers.Main) { service.playbackController?.setSpeed(speed) }
                        LogUtils.d(
                            "AudioPlayerService",
                            "Restored playback speed ${speed}x on resumption",
                        )
                    }

                    // Rebind the session's book so position savers (keyed by currentGroupPath) work
                    // for this resumed session; items mirror the restored queue (missing files skipped).
                    if (persistedState.groupPath.isNotBlank() && persistedState.groupPath != service.currentGroupPath) {
                        service.bindBookLoudness(persistedState.groupPath)
                    }
                    service.playlistManager?.apply {
                        currentFilePaths = keptItems.map(PlaylistItem::path)
                        currentPlaylistItems = keptItems
                        currentMetadata = persistedState.metadata
                        currentGroupPath = persistedState.groupPath
                        actualTrackIndex = correctedIndex
                    }

                    return@future MediaSession.MediaItemsWithStartPosition(
                        playlist,
                        correctedIndex,
                        resumePosition,
                    )
                }
            }

            val storedData = playerPersistenceManager.retrieveLastStoredMediaItem()
            if (storedData == null) {
                LogUtils.d(
                    "AudioPlayerService",
                    "No stored media item found for playback resumption, returning empty list",
                )
                return@future MediaSession.MediaItemsWithStartPosition(
                    emptyList(),
                    0,
                    0L,
                )
            }

            val filePath =
                storedData["filePath"] as? String
                    ?: run {
                        LogUtils.w("AudioPlayerService", "Stored file path is null, returning empty resumption")
                        return@future MediaSession.MediaItemsWithStartPosition(
                            emptyList(),
                            0,
                            0L,
                        )
                    }
            val positionMs = storedData["positionMs"] as? Long ?: 0L
            val durationMs = storedData["durationMs"] as? Long ?: 0L
            val artworkPath = storedData["artworkPath"] as? String ?: ""
            val title = storedData["title"] as? String ?: ""
            val artist = storedData["artist"] as? String ?: ""
            val groupPath = storedData["groupPath"] as? String ?: ""

            LogUtils.d(
                "AudioPlayerService",
                "Resuming playback (fallback): filePath=$filePath, position=${positionMs}ms, duration=${durationMs}ms",
            )

            // Create extras for completion status
            var extras: Bundle? = null
            if (durationMs != C.TIME_UNSET && durationMs > 0) {
                extras = Bundle()
                extras.putInt(
                    MediaConstants.EXTRAS_KEY_COMPLETION_STATUS,
                    MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED,
                )
                val completionPercentage =
                    kotlin.math.max(
                        0.0,
                        kotlin.math.min(1.0, positionMs.toDouble() / durationMs),
                    )
                extras.putDouble(
                    MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE,
                    completionPercentage,
                )
            }

            // Create MediaMetadata with artwork and completion info
            val metadataBuilder =
                MediaMetadata
                    .Builder()
                    .setTitle(title.takeIf { it.isNotEmpty() } ?: File(filePath).nameWithoutExtension)
                    .setArtist(artist.takeIf { it.isNotEmpty() })

            // Set artwork if available
            if (artworkPath.isNotEmpty()) {
                try {
                    val artworkUri = android.net.Uri.parse(artworkPath)
                    if (artworkUri.scheme != null) {
                        metadataBuilder.setArtworkUri(artworkUri)
                    } else {
                        // Local file path
                        val artworkFile = File(artworkPath)
                        if (artworkFile.exists()) {
                            metadataBuilder.setArtworkUri(ArtworkContentProvider.uriFor(service, artworkFile))
                        }
                    }
                } catch (e: Exception) {
                    LogUtils.w("AudioPlayerService", "Failed to parse artwork path: $artworkPath", e)
                }
            }

            if (extras != null) {
                metadataBuilder.setExtras(extras)
            }

            // Create MediaItem from file path
            val file = File(filePath)
            if (!file.isFile) {
                LogUtils.w("AudioPlayerService", "Stored file does not exist: $filePath, returning empty resumption")
                return@future MediaSession.MediaItemsWithStartPosition(
                    emptyList(),
                    0,
                    0L,
                )
            }

            val uri = android.net.Uri.fromFile(file)
            val mediaItem =
                MediaItem
                    .Builder()
                    .setUri(uri)
                    .setMediaId(filePath) // Use file path as media ID
                    .setMediaMetadata(metadataBuilder.build())
                    .build()

            // Return MediaItemsWithStartPosition with single item and saved position
            MediaSession.MediaItemsWithStartPosition(
                listOf(mediaItem),
                0,
                positionMs,
            )
        }

    /**
     * Handles mediaId-only playback requests from system controllers (Assistant "play X",
     * legacy playFromMediaId). The default implementation rejects items without a
     * LocalConfiguration, which would break Assistant/Auto playback of browsed content.
     *
     * Resolution order mirrors [onGetItem]: real URI items pass through unchanged, an
     * existing file path maps to that file, a book id (persisted group path or torrent
     * hash) expands to its chapter items.
     */
    @OptIn(UnstableApi::class) // MediaItem.LocalConfiguration access
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val resolutionFuture =
            service.playerServiceScope.future(Dispatchers.IO) {
                mediaItems.map { item ->
                    // Defensive: one malformed request item must never crash the service.
                    runCatching { resolveMediaItemsForAdd(item) }
                        .onFailure {
                            it.rethrowCancellation()
                            LogUtils.w(
                                "LibrarySession",
                                "Failed to resolve media item ${item.mediaId}",
                                it,
                            )
                        }.getOrDefault(emptyList())
                }
            }
        // Media3 contract: fail the whole request when any item cannot be resolved.
        return Futures.transform(
            resolutionFuture,
            com.google.common.base
                .Function<List<List<MediaItem>>, MutableList<MediaItem>> { perItem ->
                    if (perItem.any(List<MediaItem>::isEmpty)) {
                        throw UnsupportedOperationException(
                            "Cannot resolve media items for playback request: " +
                                mediaItems.joinToString { it.mediaId },
                        )
                    }
                    perItem.flatten().toMutableList()
                },
            MoreExecutors.directExecutor(),
        )
    }

    /** Resolves a single request item to playable items; empty list means unresolvable. */
    private suspend fun resolveMediaItemsForAdd(item: MediaItem): List<MediaItem> {
        // Item already carries a playable URI — nothing to resolve.
        if (item.localConfiguration != null) return listOf(item)

        val mediaId = item.mediaId
        if (mediaId.isEmpty() || isRootId(mediaId)) return emptyList()

        // 1. Absolute path of an existing file (chapter)
        val file = File(mediaId)
        if (file.isFile) {
            return listOf(
                item
                    .buildUpon()
                    .setUri(android.net.Uri.fromFile(file))
                    .build(),
            )
        }

        // 2. Book id from persisted "last played" state (same id onGetItem serves)
        val persistedState = playerPersistenceManager.retrievePersistedPlayerState()
        if (persistedState != null && mediaId == persistedState.groupPath) {
            val chapters =
                persistedState.playlistItems.mapNotNull { buildChapterMediaItem(it.path) }
            if (chapters.isNotEmpty()) return chapters
        }

        // 3. Download hash (mirrors onGetChildren chapter expansion)
        val download = torrentDownloadRepository.getByHash(mediaId)
        if (download != null) {
            val chapters =
                download.files
                    .sortedBy { it.path }
                    .mapNotNull { buildChapterMediaItem(it.path) }
            if (chapters.isNotEmpty()) return chapters
        }

        return emptyList()
    }

    private fun buildChapterMediaItem(path: String): MediaItem? {
        val file = File(path)
        if (!file.isFile) return null
        return MediaItem
            .Builder()
            .setUri(android.net.Uri.fromFile(file))
            .setMediaId(path)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(file.nameWithoutExtension)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build(),
            ).build()
    }

    private fun resolveBrowseMode(
        parentId: String,
        params: MediaLibraryService.LibraryParams?,
    ): RootBrowseMode {
        if (!isRootId(parentId)) {
            return RootBrowseMode.ALL
        }
        return when (parentId) {
            ROOT_ID_RECENT -> RootBrowseMode.RECENT
            ROOT_ID_OFFLINE -> RootBrowseMode.OFFLINE
            ROOT_ID_SUGGESTED -> RootBrowseMode.SUGGESTED
            else -> resolveBrowseModeFromParams(params)
        }
    }

    private fun resolveBrowseModeFromParams(params: MediaLibraryService.LibraryParams?): RootBrowseMode =
        when {
            params?.isRecent == true -> RootBrowseMode.RECENT
            params?.isOffline == true -> RootBrowseMode.OFFLINE
            params?.isSuggested == true -> RootBrowseMode.SUGGESTED
            else -> RootBrowseMode.ALL
        }

    private fun rootIdForBrowseMode(mode: RootBrowseMode): String =
        when (mode) {
            RootBrowseMode.ALL -> ROOT_ID
            RootBrowseMode.RECENT -> ROOT_ID_RECENT
            RootBrowseMode.OFFLINE -> ROOT_ID_OFFLINE
            RootBrowseMode.SUGGESTED -> ROOT_ID_SUGGESTED
        }

    /**
     * Books from the app library as playable car items ("book:<id>"): a tap plays the whole book
     * from its saved chapter/position (see [onSetMediaItems]). "Continue listening" = started books,
     * most recent first; the other tabs = every book.
     */
    private suspend fun libraryBookItems(mode: RootBrowseMode): List<MediaItem> {
        val books = loadLibraryBooks()
        val selected =
            when (mode) {
                RootBrowseMode.RECENT ->
                    books
                        .filter { it.lastPlayedDate != null || it.currentPosition > 0L }
                        .sortedByDescending { it.lastPlayedDate ?: 0L }
                        .take(RECENT_BOOKS_LIMIT)
                RootBrowseMode.OFFLINE -> books.filter { it.isDownloaded }
                RootBrowseMode.SUGGESTED -> books.sortedByDescending { it.lastPlayedDate ?: it.addedDate }.take(RECENT_BOOKS_LIMIT)
                RootBrowseMode.ALL -> books.sortedByDescending { it.lastPlayedDate ?: it.addedDate }
            }
        return selected.map(::bookItem)
    }

    /** Car/voice search over the app library: every word must appear in the title or author. */
    private suspend fun searchLibraryBooks(query: String): List<MediaItem> {
        val words =
            query
                .trim()
                .lowercase()
                .split(Regex("\\s+"))
                .filter(String::isNotEmpty)
        if (words.isEmpty()) return emptyList()
        return loadLibraryBooks()
            .filter { book ->
                val haystack = "${book.title} ${book.author}".lowercase()
                words.all(haystack::contains)
            }.sortedByDescending { it.lastPlayedDate ?: it.addedDate }
            .map(::bookItem)
    }

    private fun bookItem(book: com.jabook.app.jabook.compose.data.local.entity.BookEntity): MediaItem {
        val listenedMs = (book.totalProgress.coerceIn(0f, 1f) * book.totalDuration).toLong()
        val extras =
            CompletionStatusHelper.createCompletionExtras(positionMs = listenedMs, durationMs = book.totalDuration).apply {
                MediaMetadataExtrasHelper.run { addDownloadStatus(book.isDownloaded) }
            }
        return MediaItem
            .Builder()
            .setMediaId(BOOK_ID_PREFIX + book.id)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(book.title)
                    .setArtist(book.author)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .setDurationMs(book.totalDuration.takeIf { it > 0 })
                    .apply { coverFile(book)?.let { setArtworkUri(ArtworkContentProvider.uriFor(service, it)) } }
                    .setExtras(extras)
                    .build(),
            ).build()
    }

    private fun coverFile(book: com.jabook.app.jabook.compose.data.local.entity.BookEntity): File? {
        val embeddedScheme = com.jabook.app.jabook.compose.core.util.EmbeddedArtworkFetcher.SCHEME
        book.coverUrl?.takeIf { it.startsWith(embeddedScheme) }?.let { marker ->
            return embeddedCoverFile(book.id, File(marker.removePrefix(embeddedScheme)))
        }
        return sequenceOf(book.coverPath, book.coverUrl?.takeUnless { it.startsWith("http") })
            .filterNotNull()
            .map { File(it.removePrefix("file://")) }
            .firstOrNull { it.isFile }
    }

    /** Cover embedded in the audio file (scanned books: "audio-artwork://<path>"), cached as a file the car can read. */
    private fun embeddedCoverFile(
        bookId: String,
        audio: File,
    ): File? {
        val cached = File(service.cacheDir, "car-artwork/${bookId.hashCode().toUInt()}.jpg")
        if (cached.isFile) return cached
        if (!audio.isFile) return null
        val picture =
            runCatching {
                android.media.MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(audio.absolutePath)
                    retriever.embeddedPicture
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            cached.parentFile?.mkdirs()
            cached.writeBytes(picture)
            cached
        }.getOrNull()
    }

    /**
     * The whole book as the player queue, like the app's own loader (one item per chapter, M4B
     * chapters as clip windows), starting at the saved chapter/position. Rebinds the service to the
     * book so periodic saves land on it. Null if the book has no playable files.
     */
    private suspend fun buildBookQueue(bookId: String): MediaSession.MediaItemsWithStartPosition? {
        val book = loadBook(bookId) ?: return null
        val chapters = loadBookChapters(bookId).sortedBy { it.chapterIndex }.filter { it.fileUrl?.let { p -> File(p).isFile } == true }
        if (chapters.isEmpty()) return null
        val cover = coverFile(book)?.let { ArtworkContentProvider.uriFor(service, it) }
        val playlistItems =
            chapters.map { PlaylistItem(checkNotNull(it.fileUrl), it.id, it.startPositionMs, it.endPositionMs, it.title) }
        val chapterPrefix = service.getString(com.jabook.app.jabook.R.string.chapter_prefix)
        val mediaItems =
            chapters.zip(playlistItems).mapIndexed { index, (chapter, item) ->
                MediaItem
                    .Builder()
                    .setUri(android.net.Uri.fromFile(File(item.path)))
                    .setMediaId(item.mediaId)
                    .setMediaMetadata(
                        MediaMetadata
                            .Builder()
                            // Same shape as the app's own queue: book / readable chapter / author.
                            .setTitle(book.title)
                            .setDisplayTitle(book.title)
                            .setSubtitle(
                                com.jabook.app.jabook.compose.core.util.ChapterUtils
                                    .displayTitle(chapter.title, index, chapterPrefix) + " · " + book.author,
                            ).setArtist(book.author)
                            .setAlbumTitle(book.title)
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                            .apply { cover?.let(::setArtworkUri) }
                            .build(),
                    ).apply {
                        if (item.clipStartPositionMs != null || item.clipEndPositionMs != null) {
                            setClippingConfiguration(
                                MediaItem.ClippingConfiguration
                                    .Builder()
                                    .apply {
                                        item.clipStartPositionMs?.let(::setStartPositionMs)
                                        item.clipEndPositionMs?.let(::setEndPositionMs)
                                    }.build(),
                            )
                        }
                    }.build()
            }
        val startIndex = book.currentChapterIndex.coerceIn(0, mediaItems.size - 1)
        val startPosition = if (startIndex == book.currentChapterIndex) book.currentPosition.coerceAtLeast(0L) else 0L
        if (bookId != service.currentGroupPath) service.bindBookLoudness(bookId)
        service.playlistManager?.apply {
            currentFilePaths = playlistItems.map(PlaylistItem::path)
            currentPlaylistItems = playlistItems
            currentMetadata = mapOf("title" to book.title, "author" to book.author, "artist" to book.author)
            currentGroupPath = bookId
            actualTrackIndex = startIndex
        }
        LogUtils.i("LibrarySession", "Car plays book $bookId from chapter $startIndex at ${startPosition}ms")
        return MediaSession.MediaItemsWithStartPosition(mediaItems, startIndex, startPosition)
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val request = mediaItems.singleOrNull()
        val bookId = request?.mediaId?.takeIf { it.startsWith(BOOK_ID_PREFIX) }?.removePrefix(BOOK_ID_PREFIX)
        // Voice ("play <book> on JaBook"): Media3 passes the spoken text as searchQuery with no mediaId.
        val voiceQuery = request?.requestMetadata?.searchQuery?.takeIf { request.mediaId.isEmpty() }
        if (bookId == null && voiceQuery == null) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
        return service.playerServiceScope.future(Dispatchers.IO) {
            val targetId =
                bookId
                    ?: searchLibraryBooks(voiceQuery.orEmpty()).firstOrNull()?.mediaId?.removePrefix(BOOK_ID_PREFIX)
                    // Empty/unmatched query: guidelines ask to play something sensible — the latest book.
                    ?: loadLibraryBooks().maxByOrNull { it.lastPlayedDate ?: it.addedDate }?.id
                    ?: throw UnsupportedOperationException("No book for voice query '$voiceQuery'")
            buildBookQueue(targetId) ?: throw UnsupportedOperationException("Book $targetId has no playable files")
        }
    }

    private fun rootTabs(): List<MediaItem> =
        listOf(
            Triple(ROOT_ID_RECENT, com.jabook.app.jabook.R.string.continueListening, com.jabook.app.jabook.R.drawable.ic_auto_tab_continue),
            Triple(
                ROOT_ID_LIBRARY,
                com.jabook.app.jabook.R.string.media3_library_root_title,
                com.jabook.app.jabook.R.drawable.ic_auto_tab_library,
            ),
        ).map { (id, titleRes, iconRes) ->
            MediaItem
                .Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle(service.getString(titleRes))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .setArtworkUri(
                            android.net.Uri.parse("android.resource://${service.packageName}/$iconRes"),
                        ).build(),
                ).build()
        }

    private fun isRootId(parentId: String): Boolean =
        parentId == ROOT_ID ||
            parentId == ROOT_ID_LIBRARY ||
            parentId == ROOT_ID_RECENT ||
            parentId == ROOT_ID_OFFLINE ||
            parentId == ROOT_ID_SUGGESTED

    private fun isDownloadOffline(download: com.jabook.app.jabook.compose.data.torrent.TorrentDownload): Boolean =
        download.state == com.jabook.app.jabook.compose.data.torrent.TorrentState.COMPLETED ||
            download.state == com.jabook.app.jabook.compose.data.torrent.TorrentState.SEEDING

    private fun List<MediaItem>.paginate(
        page: Int,
        pageSize: Int,
    ): List<MediaItem> {
        if (page < 0 || pageSize <= 0) return emptyList()
        val start = page.toLong() * pageSize
        if (start >= size) return emptyList()
        val end = (start + pageSize).coerceAtMost(size.toLong()).toInt()
        return subList(start.toInt(), end)
    }
}
