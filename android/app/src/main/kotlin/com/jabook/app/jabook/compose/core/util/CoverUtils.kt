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

package com.jabook.app.jabook.compose.core.util

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import coil3.asImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import com.jabook.app.jabook.compose.domain.model.Book
import java.io.File

/**
 * Utility object for book cover operations.
 */
public object CoverUtils {
    private val placeholderPalette: List<Color> =
        listOf(
            Color(0xFFE3F2FD),
            Color(0xFFE8F5E9),
            Color(0xFFFFF8E1),
            Color(0xFFFBE9E7),
            Color(0xFFF3E5F5),
            Color(0xFFE0F7FA),
            Color(0xFFFFF3E0),
            Color(0xFFEDE7F6),
        )

    /**
     * Gets the cover image file for a book.
     * Returns File pointing to cover.jpg in book's localPath, or null if book has no local path.
     *
     * @param book The book to get cover for
     * @return File pointing to cover.jpg, or null
     */
    public fun getCoverFile(book: Book): File? =
        book.localPath?.let { path ->
            File(path, "cover.jpg")
        }

    /**
     * Gets the cover image model for use with Coil AsyncImage.
     *
     * Delegates to [CoverWaterfallPolicy] for the full waterfall resolution:
     * 1. Embedded covers (ID3 tags extracted during scan)
     * 2. Folder images (cover.jpg, folder.jpg, etc.)
     * 3. Online URL from database
     * 4. Deterministic placeholder (always returns a non-null model)
     *
     * @param book The book to get cover for
     * @param context Android context (needed to access app storage)
     * @return File, URL string, or placeholder key (never null when using policy)
     */
    public fun getCoverModel(
        book: Book,
        context: android.content.Context,
    ): Any? {
        // Composables call this on every recomposition: the waterfall stats files, so the main
        // thread hit the disk (StrictMode) each frame of a list scroll or a player transition.
        // shortcut: only found covers are memoized (a cover extracted later must still be picked up);
        // books without one still stat on each call — move to an async lookup if that shows up.
        val cacheKey = CoverCacheKey(book.id, book.localPath, book.coverUrl)
        resolvedCovers[cacheKey]?.let { return it }
        val coversDir = File(context.filesDir, "covers")
        val result =
            CoverWaterfallPolicy.resolveCover(
                bookId = book.id,
                localPath = book.localPath,
                coverUrl = book.coverUrl,
                coversDir = coversDir,
            )

        // Placeholder source returns a key string — Coil can't load it directly,
        // so we return null to let the caller use fallback/error drawables.
        // The placeholder key is available via result.data if the caller wants custom handling.
        return when (result.source) {
            CoverWaterfallPolicy.CoverSource.PLACEHOLDER -> null
            else -> result.data.also { resolvedCovers[cacheKey] = it }
        }
    }

    private data class CoverCacheKey(
        val bookId: String,
        val localPath: String?,
        val coverUrl: String?,
    )

    private val resolvedCovers = java.util.concurrent.ConcurrentHashMap<CoverCacheKey, Any>()

    /** A memoized cover, without touching the disk (null when not resolved yet or there is none). */
    internal fun cachedCoverModel(book: Book): Any? = resolvedCovers[CoverCacheKey(book.id, book.localPath, book.coverUrl)]

    /** Forgets memoized covers of a book (its cover file was replaced or deleted). */
    public fun invalidateCover(bookId: String) {
        resolvedCovers.keys.removeAll { it.bookId == bookId }
    }

    /**
     * Gets the full waterfall result including source metadata.
     *
     * Use this when the caller needs to know which source matched,
     * or wants access to the deterministic placeholder key.
     *
     * @param book The book to get cover for
     * @param context Android context
     * @return [CoverWaterfallPolicy.CoverWaterfallResult] with source and data
     */
    public fun getCoverWaterfallResult(
        book: Book,
        context: android.content.Context,
    ): CoverWaterfallPolicy.CoverWaterfallResult {
        val coversDir = File(context.filesDir, "covers")
        return CoverWaterfallPolicy.resolveCover(
            bookId = book.id,
            localPath = book.localPath,
            coverUrl = book.coverUrl,
            coversDir = coversDir,
        )
    }

    /**
     * Creates an ImageRequest for a book cover with placeholder, error, and fallback.
     *
     * @param book The book to get cover for
     * @param context Android context
     * @param placeholderColor Color for placeholder (default: surfaceVariant)
     * @param errorColor Color for error state (default: error)
     * @param fallbackColor Color for fallback when no image available (default: surfaceVariant)
     * @param cornerRadius Kept for API compatibility; ignored. Rounded corners are applied at
     *   call sites via Modifier.clip, which keeps hardware bitmaps and avoids a per-cover
     *   software-bitmap copy. (Previously applied RoundedCornersTransformation here.)
     * @param allowHardware Whether to allow hardware bitmaps for better performance (default: true)
     * @return ImageRequest.Builder ready to build
     */
    public fun createCoverImageRequest(
        book: Book,
        context: Context,
        placeholderColor: Color? = null,
        errorColor: Color = Color(0xFFE0E0E0), // neutral: a missing cover is not an error the user can act on
        fallbackColor: Color? = null,
        @Suppress("UNUSED_PARAMETER") cornerRadius: Float? = 8f,
        allowHardware: Boolean = true,
        // Composables pass rememberCoverModel(book) so the file lookup stays off the main thread.
        coverModel: Any? = getCoverModel(book, context),
    ): ImageRequest.Builder {
        val data = coverModel
        val resolvedPlaceholderColor = placeholderColor ?: getDeterministicPlaceholderColor(book, context)
        val resolvedFallbackColor = fallbackColor ?: resolvedPlaceholderColor

        val builder =
            ImageRequest
                .Builder(context)
                .data(data)
                .crossfade(true)
                .allowHardware(allowHardware)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .placeholder(ColorDrawable(resolvedPlaceholderColor.toArgb()).asImage())
                .error(ColorDrawable(errorColor.toArgb()).asImage())
                .fallback(ColorDrawable(resolvedFallbackColor.toArgb()).asImage())

        // Note: standalone enqueue calls should use .size() on the builder to
        // constrain decode dimensions. AsyncImage resolves size from composition
        // constraints automatically; enqueue does not.

        return builder
    }

    public fun getDeterministicPlaceholderColor(
        book: Book,
        context: Context,
    ): Color {
        val waterfall = getCoverWaterfallResult(book, context)
        val placeholderKey = waterfall.data as? String
        if (waterfall.source != CoverWaterfallPolicy.CoverSource.PLACEHOLDER || placeholderKey.isNullOrBlank()) {
            return Color(0xFFE0E0E0)
        }
        val index = CoverWaterfallPolicy.placeholderColorIndex(placeholderKey)
        return placeholderPalette[index % placeholderPalette.size]
    }
}

/**
 * The cover model for [book], resolved on [Dispatchers.IO]: the waterfall stats files, which
 * must not run on the main thread. A memoized cover is returned at once, so lists don't flash.
 */
@androidx.compose.runtime.Composable
public fun rememberCoverModel(book: Book): Any? {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // shortcut: Dispatchers.IO directly, a composable has no injected AppDispatchers.
    return androidx.compose.runtime
        .produceState(CoverUtils.cachedCoverModel(book), book.id, book.localPath, book.coverUrl) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CoverUtils.getCoverModel(book, context) }
        }.value
}

/** First letters of up to two words of the title, shown where a book has no cover. */
internal fun coverInitials(title: String): String =
    title
        .split(Regex("\\s+"))
        .mapNotNull { word -> word.firstOrNull(Char::isLetterOrDigit)?.uppercaseChar() }
        .take(2)
        .joinToString("")
