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

package com.jabook.app.jabook.compose.data.local.scanner

import android.content.Context
import android.provider.MediaStore
import com.jabook.app.jabook.compose.core.logger.LoggerFactory
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.compose.data.local.parser.AudioMetadataParser
import com.jabook.app.jabook.compose.data.model.ScanProgress
import com.jabook.app.jabook.compose.domain.model.Result
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of LocalBookScanner using MediaStore API.
 *
 * Groups audio files by album tag to identify audiobooks.
 */
@Singleton
public class MediaStoreBookScanner
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val metadataParser: AudioMetadataParser,
        private val scanPathDao: com.jabook.app.jabook.compose.data.local.dao.ScanPathDao,
        private val encodingDetector: com.jabook.app.jabook.compose.data.local.parser.EncodingDetector,
        private val loggerFactory: LoggerFactory,
    ) : LocalBookScanner {
        private val logger = loggerFactory.get("MediaStoreBookScanner")
        private val _scanProgress = kotlinx.coroutines.flow.MutableStateFlow<ScanProgress>(ScanProgress.Idle)
        override val scanProgress: kotlinx.coroutines.flow.StateFlow<ScanProgress> = _scanProgress.asStateFlow()

        override suspend fun scanAudiobooks(
            knownDirectories: Set<String>,
        ): Result<List<ScannedBook>, com.jabook.app.jabook.compose.domain.model.AppError> =
            withContext(Dispatchers.IO) {
                try {
                    _scanProgress.value = ScanProgress.Discovery(0)

                    val allowedPaths = scanPathDao.getAllPathsList().map { it.path }
                    // null = query failed (e.g. permission revoked) — propagate as Error,
                    // empty list legitimately means "no matching files"
                    val audioFiles =
                        queryAudioFiles(allowedPaths)
                            ?: return@withContext Result.Error(
                                com.jabook.app.jabook.compose.domain.model.AppError.DataError
                                    .Generic("MediaStore query failed (storage permission denied?)"),
                            )
                    _scanProgress.value = ScanProgress.Discovery(audioFiles.size)

                    val groupedByAlbum = groupFilesByAlbum(audioFiles)
                    val totalAlbums = groupedByAlbum.size

                    val scannedBooks =
                        groupedByAlbum.entries.mapIndexedNotNull { index, (album, files) ->
                            _scanProgress.value = ScanProgress.Parsing(album, index + 1, totalAlbums)
                            createScannedBook(album, files)
                        }

                    _scanProgress.value = ScanProgress.Saving
                    // NOTE: Completed is emitted by HybridBookScanner after this returns.
                    Result.Success(scannedBooks)
                } catch (e: Exception) {
                    e.rethrowCancellation()
                    logger.e(e) { "Scan failed" }
                    _scanProgress.value = ScanProgress.Error(e.message ?: "Unknown error")
                    Result.Error(
                        com.jabook.app.jabook.compose.domain.model.AppError.DataError
                            .Generic(e.message ?: "Scan failed", e),
                    )
                }
            }

        /** @return files or null when the MediaStore query failed (e.g. permission revoked). */
        private fun queryAudioFiles(allowedPaths: List<String>): List<AudioFileInfo>? {
            val projection =
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.DATA, // file path
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.TITLE,
                )

            val audioFiles = mutableListOf<AudioFileInfo>()

            try {
                context.contentResolver
                    .query(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        projection,
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                        val nameColumn =
                            cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                        val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                        val durationColumn =
                            cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                        val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                        val artistColumn =
                            cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                        val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)

                        // JabookAudio = the app's own torrent download folder; without it finished
                        // downloads never reached the library
                        val defaultFolders = listOf("Audiobooks", "Podcasts", "Books", "JabookAudio")

                        while (cursor.moveToNext()) {
                            val filePath = cursor.getString(pathColumn)
                            // Filter Logic
                            val shouldInclude =
                                if (allowedPaths.isEmpty()) {
                                    // Default: Look for "Audiobooks", "Podcasts", "Books" in path
                                    defaultFolders.any {
                                        filePath.contains(it, ignoreCase = true)
                                    }
                                } else {
                                    // Custom: Must be inside one of the allowed paths
                                    // (trimEnd avoids sibling false positives like /Books vs /BooksBackup)
                                    allowedPaths.any {
                                        val prefix = it.trimEnd('/')
                                        filePath == prefix || filePath.startsWith("$prefix/")
                                    }
                                }

                            // MediaStore keeps rows for files removed outside the app until it rescans; such
                            // stale rows re-added a book right after the scan deleted it for its missing folder.
                            if (shouldInclude && java.io.File(filePath).exists()) {
                                audioFiles.add(
                                    AudioFileInfo(
                                        id = cursor.getLong(idColumn),
                                        displayName = cursor.getString(nameColumn),
                                        filePath = filePath,
                                        duration = cursor.getLong(durationColumn),
                                        album = cursor.getString(albumColumn),
                                        artist = cursor.getString(artistColumn),
                                        title = cursor.getString(titleColumn),
                                    ),
                                )
                            }
                        }
                    }
            } catch (e: SecurityException) {
                // Permission revoked — must not look like "no audiobooks found"
                logger.e(e) { "MediaStore query denied: missing read permission" }
                _scanProgress.value = ScanProgress.Error("Storage permission denied")
                return null
            } catch (e: Exception) {
                logger.e(e) { "Error querying MediaStore" }
                return null
            }

            return audioFiles
        }

        private fun groupFilesByAlbum(files: List<AudioFileInfo>): Map<String, List<AudioFileInfo>> =
            files.groupBy { file ->
                // Multi-disc releases (Book/CD_1, Book/CD_2) carry per-disc album tags and became
                // one book per disc; key them by the book folder, like DirectFileSystemScanner does.
                val parentDir = File(file.filePath).parentFile
                if (parentDir != null && ScanPathValidator.isDiscDirectory(parentDir.name)) {
                    // key doubles as a title candidate, so use the folder name, not the path
                    return@groupBy parentDir.parentFile?.name ?: parentDir.name
                }
                // Fall back to parent-directory name for untagged albums
                val album = file.album?.takeIf { it.isNotBlank() }
                album ?: File(file.filePath)
                    .parent
                    ?.substringAfterLast(File.separator)
                    .orEmpty()
                    .ifBlank { "Unknown Album" }
            }

        internal suspend fun createScannedBook(
            album: String,
            files: List<AudioFileInfo>,
        ): ScannedBook? {
            // Parse metadata from first file for book-level info
            val firstFile = files.firstOrNull() ?: return null
            val metadata = metadataParser.parseMetadata(firstFile.filePath)
            val sanitizedAlbum =
                if (MediaStoreMetadataFallbackPolicy.hasReplacementCharacter(album)) {
                    logger.w { "MediaStore album contains replacement character, preferring parser metadata fallback" }
                    null
                } else {
                    album
                }
            val sanitizedAuthorFromMediaStore =
                if (MediaStoreMetadataFallbackPolicy.hasReplacementCharacter(firstFile.artist)) {
                    logger.w {
                        "MediaStore author contains replacement character for file ${firstFile.filePath}, " +
                            "using parser metadata fallback"
                    }
                    null
                } else {
                    firstFile.artist
                }

            val chapters = mutableListOf<ScannedChapter>()
            files
                .sortedWith(ChapterOrderPolicy.comparatorForAudioFiles { it.displayName })
                .forEachIndexed { index, file ->
                    // Best-candidate selection: garbage MediaStore tags (U+FFFD, mojibake,
                    // track-filenames) lose to parser metadata or the filename fallback
                    // instead of winning by position.
                    val parserTitle =
                        if (file.filePath == firstFile.filePath) {
                            // First file was already parsed for book-level metadata — reuse it.
                            metadata?.title
                        } else {
                            runCatching { metadataParser.parseMetadata(file.filePath)?.title }
                                .onFailure { it.rethrowCancellation() }
                                .getOrNull()
                        }
                    val fileName =
                        File(file.displayName)
                            .nameWithoutExtension
                            .takeIf { it.isNotBlank() }
                    val bestTitle = MetadataQualityPolicy.selectBest(file.title, fileName, parserTitle)

                    if (bestTitle != null &&
                        bestTitle == parserTitle &&
                        file.title != null &&
                        MediaStoreMetadataFallbackPolicy.hasReplacementCharacter(file.title)
                    ) {
                        logger.d {
                            "MediaStore title corrupted for ${file.filePath}, preferring parser title '$bestTitle'"
                        }
                    }

                    val chapterTitle = chapterTitleOrTrackFallback(bestTitle, file.displayName, index)
                    val (fixedTitle, detectedEncoding) = encodingDetector.fixGarbledText(chapterTitle)

                    if (detectedEncoding != null) {
                        logger.d {
                            "Chapter encoding fix: '$chapterTitle' -> '$fixedTitle' ($detectedEncoding)"
                        }
                    }

                    chapters.add(
                        ScannedChapter(
                            filePath = file.filePath,
                            title = fixedTitle,
                            index = index,
                            duration = file.duration,
                        ),
                    )
                }

            val finalChapters = expandEmbeddedChapters(chapters) ?: chapters

            val dirName =
                File(firstFile.filePath)
                    .parent
                    ?.substringAfterLast(File.separator)
                    ?.takeIf { it.isNotBlank() }

            // Disc subfolders (Book/CD_1) collapse to the book folder, matching the grouping above
            val firstDir = File(firstFile.filePath).parentFile
            val bookDir =
                if (firstDir != null && ScanPathValidator.isDiscDirectory(firstDir.name)) firstDir.parent else firstDir?.path
            return ScannedBook(
                directory = bookDir ?: "",
                // Best-wins: qualityScore lets a clean MediaStore album beat a
                // corrupted parser field and vice versa, instead of always trusting the parser.
                title =
                    MetadataQualityPolicy.selectBest(
                        metadata?.album,
                        sanitizedAlbum,
                        dirName,
                    ) ?: "Unknown Album",
                author =
                    MetadataQualityPolicy
                        .selectBest(
                            metadata?.albumArtist,
                            metadata?.artist,
                            sanitizedAuthorFromMediaStore,
                        ).orEmpty(),
                chapters = finalChapters,
                totalDuration = finalChapters.sumOf { it.duration },
                coverArt = metadata?.coverArt,
            )
        }

        /**
         * Turns track-style names ("Track 01", "03") into "Chapter N" titles:
         * the leading number of the file name when present, the position
         * otherwise. Real titles (not null, not a bare track name) win as-is.
         */
        private fun chapterTitleOrTrackFallback(
            best: String?,
            displayName: String,
            index: Int,
        ): String {
            if (best != null && !MetadataQualityPolicy.isLikelyTrackFileName(best)) return best
            val leadingNumber =
                LEADING_NUMBER
                    .find(displayName)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull()
            return "Chapter ${leadingNumber ?: index + 1}"
        }

        /**
         * For a single-file m4b/m4a, tries to parse embedded Nero chapter
         * markers and expand into multiple [ScannedChapter] entries.
         *
         * @return expanded chapters or null when parsing is not applicable
         */
        private fun expandEmbeddedChapters(chapters: List<ScannedChapter>): List<ScannedChapter>? {
            if (chapters.size != 1) return null
            val only = chapters.first()
            val ext = only.filePath.substringAfterLast('.').lowercase()
            if (ext !in EMBEDDED_CHAPTER_EXTENSIONS) return null

            val embedded = M4bChapterParser.parseM4bChapters(only.filePath) ?: return null
            if (embedded.size < 2) return null
            if (only.duration <= embedded.last().startMs) return null

            return embedded.mapIndexed { index, ch ->
                val endMs =
                    if (index < embedded.size - 1) {
                        embedded[index + 1].startMs
                    } else {
                        only.duration
                    }
                ScannedChapter(
                    filePath = only.filePath,
                    title = ch.title,
                    index = index,
                    duration = (endMs - ch.startMs).coerceAtLeast(0),
                    startMs = ch.startMs,
                    endMs = endMs,
                )
            }
        }

        private companion object {
            /** Extensions that may contain embedded Nero chapter atoms. */
            private val EMBEDDED_CHAPTER_EXTENSIONS = setOf("m4b", "m4a")

            /** Leading chapter number in a file name like "03 - The Call.mp3". */
            private val LEADING_NUMBER = Regex("""^\s*(\d+)""")
        }
    }
