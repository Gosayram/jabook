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

package com.jabook.app.jabook.audio.processors

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.data.local.dao.BooksDao
import com.jabook.app.jabook.compose.data.local.dao.ChaptersDao
import com.jabook.app.jabook.crash.CrashDiagnostics
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.contracts.contract

/**
 * WorkManager-based worker for background loudness analysis of audiobooks.
 *
 * This worker:
 * 1. Reads audio samples from the file via [MediaExtractor]
 * 2. Estimates LUFS using [LufsRmsEstimator]
 * 3. Persists the result via [BooksDao.updateLufsValue]
 *
 * ## Sampling strategy
 *
 * To keep analysis time bounded, the worker reads at most [MAX_SAMPLE_DURATION_MS]
 * of audio data, evenly distributed across the file. This is sufficient for
 * a reliable LUFS estimate of typical audiobook content.
 *
 * ## Scheduling
 *
 * Schedule via WorkManager with unique work name format: `lufs_analysis_{bookId}`.
 */
@HiltWorker
public class LufsAnalysisWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val booksDao: BooksDao,
        private val chaptersDao: ChaptersDao,
        private val loggerFactory: LoggerFactory,
    ) : CoroutineWorker(context, params) {
        private val logger = loggerFactory.get("LufsAnalysisWorker")

        public companion object {
            /** Distinct from IndexingWorker (3104) and LibraryScanWorker (3105) so notifications never race. */
            private const val NOTIFICATION_ID: Int = 3_106
            private const val NOTIFICATION_CHANNEL_ID: String = "lufs_analysis_work"

            /** Input data key for the book ID to analyze. */
            public const val KEY_BOOK_ID: String = "book_id"

            /** Output data key for the computed LUFS value. */
            public const val KEY_LUFS_VALUE: String = "lufs_value"

            /** Output data key for the analyzed file path. */
            public const val KEY_FILE_PATH: String = "file_path"

            /**
             * Sentinel persisted when analysis was attempted and failed permanently.
             *
             * Outside the real LUFS range (~[-70, 0]) and a normal double so SQLite
             * can store it (NaN would silently become NULL). Readers must treat it
             * like null — see [isValidLufs].
             */
            public const val LUFS_ANALYSIS_FAILED: Double = -999.0

            /** True when [lufs] is a usable measurement; null or [LUFS_ANALYSIS_FAILED] mean "no data". */
            @OptIn(kotlin.contracts.ExperimentalContracts::class)
            @Suppress("NOTHING_TO_INLINE")
            public inline fun isValidLufs(lufs: Double?): Boolean {
                contract { returns(true) implies (lufs != null) }
                return lufs != null && lufs != LUFS_ANALYSIS_FAILED
            }

            /**
             * Maximum duration of audio to sample for LUFS estimation, in milliseconds.
             *
             * Reading ~5 minutes of audio distributed across the file provides a
             * reliable estimate for audiobook content while keeping analysis fast.
             */
            internal const val MAX_SAMPLE_DURATION_MS: Long = 5 * 60 * 1000L

            /**
             * Number of sampling windows to distribute across the file.
             * Each window is [MAX_SAMPLE_DURATION_MS] / [SAMPLE_WINDOWS] ms long.
             */
            internal const val SAMPLE_WINDOWS: Int = 10

            /** Target sample count per analysis chunk (roughly 1 second at 44.1kHz). */
            internal const val TARGET_SAMPLES_PER_CHUNK: Int = 44_100

            /** Maximum number of sample data buffers to read per chunk. */
            private const val MAX_BUFFERS_PER_CHUNK: Int = 50

            /** Cap for transient-failure retries before giving up on a book. */
            private const val MAX_ANALYSIS_ATTEMPTS: Int = 3

            /** Supported audio file extensions for LUFS analysis. */
            private val SUPPORTED_EXTENSIONS =
                setOf(
                    "mp3",
                    "m4a",
                    "m4b",
                    "ogg",
                    "opus",
                    "flac",
                    "wav",
                    "aac",
                    "wma",
                )
        }

        override suspend fun getForegroundInfo(): ForegroundInfo {
            createNotificationChannel()
            val notification =
                NotificationCompat
                    .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(com.jabook.app.jabook.R.drawable.ic_notification_logo)
                    .setContentTitle(applicationContext.getString(com.jabook.app.jabook.R.string.indexingNotificationTitle))
                    .setContentText(applicationContext.getString(com.jabook.app.jabook.R.string.indexingNotificationBody))
                    .setOngoing(true)
                    .build()
            return ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                // Local decoding is media processing, not a data sync (Android 15+ type).
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                },
            )
        }

        override suspend fun doWork(): Result {
            val bookId =
                inputData.getString(KEY_BOOK_ID)
                    ?: return Result.failure()

            return try {
                // Minutes-long MediaCodec work — promote to FGS like the other
                // workers; degrade to background if the start is denied.
                try {
                    setForeground(getForegroundInfo())
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    logger.w { "FGS start not allowed for LUFS worker: ${e.message}" }
                }
                val lufsValue =
                    withContext(Dispatchers.IO) {
                        val bookLufs = analyzeBookLoudness(bookId)
                        analyzePerChapterLoudness(bookId)
                        bookLufs
                    }

                if (lufsValue != null) {
                    booksDao.updateLufsValue(bookId, lufsValue)
                    logger.i { "LUFS analysis complete for book=$bookId: $lufsValue LUFS" }
                    Result.success(
                        workDataOf(
                            KEY_BOOK_ID to bookId,
                            KEY_LUFS_VALUE to lufsValue,
                        ),
                    )
                } else {
                    logger.w { "LUFS analysis returned null for book=$bookId (likely unsupported format)" }
                    // Mark permanently failed so the enqueue gate won't re-run this
                    // minutes-long analysis on every play of the book.
                    booksDao.updateLufsValue(bookId, LUFS_ANALYSIS_FAILED)
                    Result.failure(
                        workDataOf(
                            KEY_BOOK_ID to bookId,
                            "error" to "Could not estimate LUFS",
                        ),
                    )
                }
            } catch (e: CancellationException) {
                logger.i { "LUFS analysis cancelled for book=$bookId" }
                throw e
            } catch (e: Exception) {
                // Transient failures (I/O hiccup, one-off decoder error) get a capped
                // retry — a permanent failure here would block the book from ever
                // getting loudness normalization.
                if (runAttemptCount < MAX_ANALYSIS_ATTEMPTS) {
                    logger.w({ "LUFS analysis attempt ${runAttemptCount + 1} failed for book=$bookId, retrying" }, e)
                    return Result.retry()
                }
                logger.e({ "LUFS analysis failed for book=$bookId" }, e)
                CrashDiagnostics.reportNonFatal(
                    tag = "lufs_analysis_failure",
                    throwable = e,
                    attributes =
                        mapOf("book_id" to bookId),
                )
                // Terminal failure: persist the sentinel so the book is not
                // re-analyzed from scratch on every play.
                booksDao.updateLufsValue(bookId, LUFS_ANALYSIS_FAILED)
                Result.failure(
                    workDataOf(
                        KEY_BOOK_ID to bookId,
                        "error" to (e.message ?: "Unknown error"),
                    ),
                )
            }
        }

        /**
         * Analyzes the loudness of the first audio file found in the book's local directory.
         *
         * Uses distributed sampling: divides the file into [SAMPLE_WINDOWS] windows and reads
         * a short chunk from each window, then integrates the LUFS estimates.
         *
         * @return estimated LUFS value, or null if analysis could not be performed
         */
        internal suspend fun analyzeBookLoudness(bookId: String): Double? {
            val localPath = booksDao.getBookLocalPath(bookId) ?: return null
            val audioFile = findFirstAudioFile(localPath) ?: return null

            return estimateLufsForFile(audioFile)
        }

        /**
         * Analyzes per-chapter loudness for all chapters of a book.
         *
         * For each chapter, locates its audio file (via [ChapterEntity.fileUrl]),
         * estimates LUFS using [estimateLufsForFile], and persists the result
         * via [ChaptersDao.updateLufsValue].
         *
         * Deduplicates by file path to avoid redundant analysis of the same file
         * (e.g. when multiple auto-detected chapters share a single audio file).
         * Chapters whose file cannot be located or analyzed keep a null LUFS value.
         */
        internal suspend fun analyzePerChapterLoudness(bookId: String) {
            val chapters = chaptersDao.getChaptersByBookId(bookId)
            if (chapters.isEmpty()) return

            val analyzedPaths = mutableSetOf<String>()

            for (chapter in chapters) {
                val fileUrl = chapter.fileUrl ?: continue
                if (fileUrl in analyzedPaths) continue
                analyzedPaths.add(fileUrl)

                val file = File(fileUrl)
                if (!file.exists() || !isSupportedAudioFile(file)) continue

                val lufs = estimateLufsForFile(file)
                if (lufs != null) {
                    chaptersDao.updateLufsValue(chapter.id, lufs)
                    logger.i { "Chapter LUFS: chapter=${chapter.id}, lufs=$lufs" }
                }
            }
        }

        /**
         * Finds the first supported audio file in the given directory (or the file itself).
         */
        internal fun findFirstAudioFile(path: String): File? {
            val file = File(path)
            if (!file.exists()) return null

            if (file.isFile && isSupportedAudioFile(file)) return file

            if (file.isDirectory) {
                return file
                    .listFiles()
                    ?.filter { isSupportedAudioFile(it) }
                    ?.minByOrNull { it.name }
            }
            return null
        }

        /**
         * Performs distributed LUFS estimation on a single audio file.
         *
         * Reads [SAMPLE_WINDOWS] evenly-spaced chunks and integrates the results
         * using energy-weighted averaging via [LufsRmsEstimator.integrateEstimates].
         *
         * Uses [MediaCodec] to decode compressed audio formats (MP3, AAC, etc.) into
         * PCM before estimating LUFS, ensuring accurate loudness measurement.
         */
        internal fun estimateLufsForFile(audioFile: File): Double? {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            return try {
                extractor.setDataSource(audioFile.absolutePath)
                val audioTrackIndex = findAudioTrackIndex(extractor) ?: return null
                extractor.selectTrack(audioTrackIndex)

                val format = extractor.getTrackFormat(audioTrackIndex)
                val durationUs =
                    runCatching { format.getLong(MediaFormat.KEY_DURATION) }
                        .getOrDefault(0L)
                val sampleRate =
                    runCatching { format.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                        .getOrDefault(0)
                val channels =
                    runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                        .getOrDefault(0)

                if (durationUs <= 0 || sampleRate <= 0 || channels <= 0) return null

                // Create and configure MediaCodec decoder
                codec = createAndConfigureDecoder(format) ?: return null

                val windowSizeUs = durationUs / SAMPLE_WINDOWS
                val estimates = mutableListOf<Double>()

                for (windowIndex in 0 until SAMPLE_WINDOWS) {
                    val seekPositionUs = windowIndex * windowSizeUs
                    extractor.seekTo(seekPositionUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    val pcmSamples = decodeWindow(extractor, codec, channels, TARGET_SAMPLES_PER_CHUNK)

                    // Estimate LUFS for this window
                    if (pcmSamples != null && pcmSamples.size > channels) {
                        val estimate =
                            LufsRmsEstimator.estimateLufsFromPcm16(
                                pcm16Data = pcmSamples,
                                channels = channels,
                            )
                        if (estimate != null) {
                            estimates.add(estimate)
                        }
                    }

                    // Reset codec for next window
                    codec.flush()
                }

                LufsRmsEstimator.integrateEstimates(estimates)
            } catch (e: IOException) {
                logger.w({ "Could not read audio file: ${audioFile.absolutePath}" }, e)
                null
            } catch (e: IllegalArgumentException) {
                logger.w({ "Invalid codec configuration for file: ${audioFile.absolutePath}" }, e)
                null
            } catch (e: MediaCodec.CodecException) {
                logger.w({ "Codec error processing file: ${audioFile.absolutePath}" }, e)
                null
            } finally {
                // stop() throws on a codec in the error state; it must not skip the native releases.
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                extractor.release()
            }
        }

        /**
         * Creates and configures a MediaCodec decoder for the given format.
         *
         * @param format the media format to decode
         * @return configured and started MediaCodec, or null on failure
         */
        private fun createAndConfigureDecoder(format: MediaFormat): MediaCodec? {
            var codec: MediaCodec? = null
            return try {
                val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()
                codec
            } catch (e: IOException) {
                logger.w({ "Failed to create decoder" }, e)
                null
            } catch (e: IllegalArgumentException) {
                logger.w({ "Invalid decoder configuration" }, e)
                // A created but unconfigurable decoder is a native codec instance: release it, one leaked per file.
                runCatching { codec?.release() }
                null
            } catch (e: MediaCodec.CodecException) {
                logger.w({ "Codec exception during decoder creation" }, e)
                runCatching { codec?.release() }
                null
            }
        }

        /**
         * Decodes a window of audio samples from the extractor.
         *
         * Seeks to the window position, feeds input buffers to the codec, and collects
         * PCM samples into a ShortArray.
         *
         * @param extractor the media extractor positioned at the desired track
         * @param codec the configured and started MediaCodec decoder
         * @param channels number of audio channels
         * @param targetSamples target number of samples per channel to decode
         * @return ShortArray of PCM samples, or null if decoding failed
         */
        private fun decodeWindow(
            extractor: MediaExtractor,
            codec: MediaCodec,
            channels: Int,
            targetSamples: Int,
        ): ShortArray? {
            val pcmBuffer = mutableListOf<Short>()
            var buffersProcessed = 0
            val outputBufferInfo = MediaCodec.BufferInfo()

            // Decode samples for this window
            while (pcmBuffer.size < targetSamples * channels && buffersProcessed < MAX_BUFFERS_PER_CHUNK) {
                // Feed input to decoder
                val inputBufferIndex = codec.dequeueInputBuffer(10_000)
                if (inputBufferIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputBufferIndex)
                    if (inputBuffer != null) {
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize >= 0) {
                            val presentationTimeUs = extractor.sampleTime
                            codec.queueInputBuffer(inputBufferIndex, 0, sampleSize, presentationTimeUs, 0)
                            extractor.advance()
                        } else {
                            // End of stream
                            codec.queueInputBuffer(inputBufferIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        }
                    }
                }

                // Get decoded output
                val outputBufferIndex = codec.dequeueOutputBuffer(outputBufferInfo, 10_000)
                if (outputBufferIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputBufferIndex)
                    if (outputBuffer != null && outputBufferInfo.size > 0) {
                        outputBuffer.position(outputBufferInfo.offset)
                        outputBuffer.limit(outputBufferInfo.offset + outputBufferInfo.size)
                        // Convert ByteBuffer to ShortArray (PCM 16-bit)
                        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                        while (outputBuffer.hasRemaining() && pcmBuffer.size < targetSamples * channels) {
                            pcmBuffer.add(outputBuffer.short)
                        }
                    }
                    codec.releaseOutputBuffer(outputBufferIndex, false)
                    buffersProcessed++
                } else if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Output format changed, continue
                }

                if ((outputBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break
                }
            }

            return if (pcmBuffer.isNotEmpty()) pcmBuffer.toShortArray() else null
        }

        private fun createNotificationChannel() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            applicationContext
                .getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(
                        NOTIFICATION_CHANNEL_ID,
                        applicationContext.getString(com.jabook.app.jabook.R.string.notificationChannelLoudness),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
        }

        /**
         * Finds the index of the first audio track in the media file.
         */
        private fun findAudioTrackIndex(extractor: MediaExtractor): Int? {
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) return i
            }
            return null
        }

        /**
         * Checks if the file has a supported audio extension.
         */
        internal fun isSupportedAudioFile(file: File): Boolean {
            val ext = file.extension.lowercase()
            return ext in SUPPORTED_EXTENSIONS
        }
    }
