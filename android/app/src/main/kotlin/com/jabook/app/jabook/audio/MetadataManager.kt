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

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import com.jabook.app.jabook.compose.core.util.rethrowCancellation
import com.jabook.app.jabook.util.LogUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages metadata operations (update, extract artwork, get info).
 */
internal class MetadataManager(
    private val context: Context,
    private val getActivePlayer: () -> ExoPlayer,
    // getNotificationManager callback removed - MediaSession handles notification updates automatically
    private val getEmbeddedArtworkPath: () -> String?,
    private val setEmbeddedArtworkPath: (String?) -> Unit,
    private val getCurrentMetadata: () -> Map<String, String>?,
    private val setCurrentMetadata: (Map<String, String>?) -> Unit,
) {
    /**
     * Updates metadata for current track.
     *
     * @param metadata Metadata map (title, artist, album)
     * Note: Artwork is automatically extracted from audio file metadata by ExoPlayer
     * We don't update MediaItem here to preserve embedded artwork extracted by ExoPlayer
     */
    public fun updateMetadata(metadata: Map<String, String>) {
        setCurrentMetadata(metadata)
        // MediaSession automatically updates metadata from ExoPlayer
        // Manual notification update removed - no longer needed with MediaLibraryService
    }

    /**
     * Gets information about current media item.
     *
     * @return Map with current media item information, or empty map if no item
     */
    public fun getCurrentMediaItemInfo(): Map<String, Any?> {
        val player = getActivePlayer()
        val currentItem = player.currentMediaItem ?: return emptyMap()
        val metadata = currentItem.mediaMetadata

        // Get artwork path - prefer embedded artwork if available
        val artworkPath =
            getEmbeddedArtworkPath()?.takeIf {
                val file = File(it)
                file.exists() && file.length() > 0
            } ?: metadata.artworkUri?.toString()

        return mapOf(
            "mediaId" to currentItem.mediaId,
            "uri" to currentItem.localConfiguration?.uri?.toString(),
            "title" to (metadata.title?.toString()),
            "artist" to (metadata.artist?.toString()),
            "albumTitle" to (metadata.albumTitle?.toString()),
            "hasArtwork" to (metadata.artworkUri != null || metadata.artworkData != null),
            "artworkPath" to artworkPath, // Path to artwork (embedded or external)
        )
    }

    /**
     * Extracts embedded artwork from audio file metadata using Android MediaMetadataRetriever.
     *
     * This method runs in a background thread to avoid blocking the main thread.
     *
     * @param filePath Path to the audio file
     * @return Path to saved artwork file, or null if no artwork found
     */
    public suspend fun extractArtworkFromFile(filePath: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                val file = File(filePath)
                if (!file.exists()) {
                    LogUtils.w("AudioPlayerService", "File does not exist: $filePath")
                    return@withContext null
                }

                // Use Android MediaMetadataRetriever to extract embedded artwork
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(filePath)

                    // Try to get embedded picture (album art) from ID3 tags
                    // Embedded covers from MP3 files are most reliable source
                    val picture = retriever.embeddedPicture
                    if (picture != null && picture.isNotEmpty()) {
                        // Validate cover data before saving (minimum 1KB to avoid corrupted images)
                        if (picture.size >= 1024) {
                            val artworkFile = writeEmbeddedArtwork(context.cacheDir, picture)
                            LogUtils.i(
                                "AudioPlayerService",
                                "Extracted and saved embedded artwork from ID3 tags: $filePath (${picture.size} bytes) -> ${artworkFile.absolutePath}",
                            )
                            val artworkPath = artworkFile.absolutePath
                            setEmbeddedArtworkPath(artworkPath)
                            return@withContext artworkPath
                        } else {
                            LogUtils.d(
                                "AudioPlayerService",
                                "Skipped small/invalid embedded artwork from $filePath (${picture.size} bytes)",
                            )
                        }
                    }

                    LogUtils.d("AudioPlayerService", "No embedded artwork found in $filePath")
                    null
                } finally {
                    retriever.release()
                }
            } catch (e: Exception) {
                e.rethrowCancellation()
                LogUtils.e("AudioPlayerService", "Failed to extract artwork from $filePath", e)
                null
            }
        }
    }
}

/**
 * Stores embedded artwork under a content-addressed name: the same cover is written once, however often the
 * metadata repeats it (a random name per metadata change left hundreds of identical copies in the cache), and
 * Coil's cache key follows actual artwork changes. Disk I/O: call off the main thread.
 */
internal fun writeEmbeddedArtwork(
    cacheDir: File,
    bytes: ByteArray,
): File {
    val contentKey =
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(bytes)
            .take(8)
            .joinToString("") { byte -> "%02x".format(byte) }
    val artworkFile = File(cacheDir, "embedded_artwork_$contentKey.jpg")
    if (!artworkFile.exists() || artworkFile.length() != bytes.size.toLong()) {
        artworkFile.outputStream().use { it.write(bytes) }
    }
    return artworkFile
}

private val LEGACY_RANDOM_ARTWORK = Regex("embedded_artwork_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg")

/** Deletes the per-change random-named copies older versions left in the cache. Disk I/O: off the main thread. */
internal fun deleteLegacyArtworkCopies(cacheDir: File): Int =
    cacheDir.listFiles { file -> LEGACY_RANDOM_ARTWORK.matches(file.name) }?.count { it.delete() } ?: 0
