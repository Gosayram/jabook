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

package com.jabook.app.jabook.compose.feature.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.data.model.DownloadStatus
import com.jabook.app.jabook.compose.domain.model.Book
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration

@RunWith(RobolectricTestRunner::class)
class LibraryGenreFilterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `genre tile title finds books whose genre came from the description`() {
        val detective = book("1", description = "Классический детектив")
        val other = book("2", description = "Сборник")
        val books = listOf(detective, other)

        assertEquals(listOf(detective), books.filterByQuery(context.getString(R.string.genreDetective), context))
        // "Misc" holds every book no rule matched — it used to be always empty.
        assertEquals(listOf(other), books.filterByQuery(context.getString(R.string.genreMisc), context))
    }

    private fun book(
        id: String,
        description: String,
    ) = Book(
        id = id,
        title = "Книга $id",
        author = "Автор",
        coverUrl = null,
        description = description,
        totalDuration = Duration.ZERO,
        currentPosition = Duration.ZERO,
        progress = 0f,
        currentChapterIndex = 0,
        downloadStatus = DownloadStatus.NOT_DOWNLOADED,
        downloadProgress = 0f,
        localPath = null,
        addedDate = 0L,
        lastPlayedDate = null,
        isFavorite = false,
        sourceUrl = null,
    )
}
