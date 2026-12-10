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

package com.jabook.app.jabook.tv

import android.view.ViewGroup
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.Presenter
import coil3.dispose
import coil3.load
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.domain.model.Book
import java.io.File

/**
 * Presenter for displaying audiobook cards on Android TV.
 *
 * Uses Leanback's ImageCardView for consistent TV UI.
 */
public class TvCardPresenter : Presenter() {
    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val cardView =
            ImageCardView(parent.context).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                // Set card dimensions for TV
                setMainImageDimensions(CARD_WIDTH, CARD_HEIGHT)
                // Set default placeholder
                mainImageView?.setImageResource(R.mipmap.ic_launcher)
            }
        return ViewHolder(cardView)
    }

    override fun onBindViewHolder(
        viewHolder: ViewHolder,
        item: Any?,
    ) {
        val book = item as? Book ?: return
        val cardView = viewHolder.view as ImageCardView

        cardView.titleText = book.title
        cardView.contentText = book.author

        val coverUrl = book.coverUrl
        val cover: Any? =
            when {
                coverUrl.isNullOrBlank() -> null
                coverUrl.startsWith("/") || coverUrl.startsWith("file://") -> File(coverUrl.removePrefix("file://"))
                else -> coverUrl
            }
        // Coil reads the file off the main thread; missing file, failed download or no cover all show the app icon.
        cardView.mainImageView?.load(cover) {
            placeholder(R.mipmap.ic_launcher)
            error(R.mipmap.ic_launcher)
            fallback(R.mipmap.ic_launcher)
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        val cardView = viewHolder.view as ImageCardView
        cardView.mainImageView?.dispose() // a recycled card must not receive the previous book's cover
        cardView.mainImage = null
    }

    private companion object {
        const val CARD_WIDTH = 313
        const val CARD_HEIGHT = 176
    }
}
