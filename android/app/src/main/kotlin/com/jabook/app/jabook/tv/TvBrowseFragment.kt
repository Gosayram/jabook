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

import android.os.Bundle
import android.view.View
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.DiffCallback
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.Row
import androidx.leanback.widget.RowPresenter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.data.repository.BooksRepository
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.util.LogUtils
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

/**
 * Main browse fragment for Android TV.
 *
 * Displays audiobook library in a row-based layout optimized for TV.
 * Uses Leanback BrowseSupportFragment for the 10-foot UI experience.
 */
@AndroidEntryPoint
public class TvBrowseFragment : BrowseSupportFragment() {
    @Inject
    public lateinit var booksRepository: BooksRepository

    private lateinit var rowsAdapter: ArrayObjectAdapter

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)

        setupUI()
        loadData()
    }

    private fun setupUI() {
        // Set title and branding
        title = getString(R.string.app_name)
        headersState = HEADERS_ENABLED
        isHeadersTransitionOnBackEnabled = true

        // Row click listener
        onItemViewClickedListener =
            OnItemViewClickedListener { _: Presenter.ViewHolder?, item: Any?, _: RowPresenter.ViewHolder?, _: Row? ->
                if (item is Book) {
                    // Launch player for selected book
                    launchPlayer(item)
                } else if (item === EMPTY_STATE_ITEM) {
                    openMainApp()
                }
            }

        // Initialize rows adapter
        rowsAdapter = ArrayObjectAdapter(ListRowPresenter())
        adapter = rowsAdapter
    }

    private fun loadData() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    booksRepository.getAllBooks().collect { books ->
                        updateRows(books)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    LogUtils.e("TvBrowseFragment", "Error loading books", e)
                    showEmptyState()
                }
            }
        }
    }

    private fun updateRows(books: List<Book>) {
        if (books.isEmpty()) {
            showEmptyState()
            return
        }

        // Create book presenter
        val cardPresenter = TvCardPresenter()

        // Group books by author or show all in one row
        val booksByAuthor: Map<String, List<Book>> = books.groupBy { book -> book.author }

        val newRows = mutableListOf<ListRow>()

        if (booksByAuthor.size > 1) {
            // Multiple authors - show rows per author
            booksByAuthor.forEach { (author: String, authorBooks: List<Book>) ->
                val header = HeaderItem(author)
                val listRowAdapter = ArrayObjectAdapter(cardPresenter)
                authorBooks.forEach { book: Book ->
                    listRowAdapter.add(book)
                }
                newRows.add(ListRow(header, listRowAdapter))
            }
        } else {
            // Single author or all books - show in one row
            val header = HeaderItem(getString(R.string.library))
            val listRowAdapter = ArrayObjectAdapter(cardPresenter)
            books.forEach { book: Book ->
                listRowAdapter.add(book)
            }
            newRows.add(ListRow(header, listRowAdapter))
        }

        // Diff instead of clear()+rebuild so unchanged rows keep their adapters
        // and the d-pad focus survives DB emissions.
        rowsAdapter.setItems(newRows, BookRowDiffCallback())
    }

    private fun showEmptyState() {
        // A focusable message card: an empty row left the d-pad with nothing to land on.
        val header = HeaderItem(getString(R.string.library))
        val emptyAdapter = ArrayObjectAdapter(EmptyStatePresenter())
        emptyAdapter.add(EMPTY_STATE_ITEM)
        rowsAdapter.setItems(listOf(ListRow(header, emptyAdapter)), BookRowDiffCallback())
    }

    /** Opens the full app, where books are searched and downloaded. */
    private fun openMainApp() {
        startActivity(
            android.content.Intent(requireContext(), com.jabook.app.jabook.compose.ComposeMainActivity::class.java),
        )
    }

    private class EmptyStatePresenter : Presenter() {
        override fun onCreateViewHolder(parent: android.view.ViewGroup): ViewHolder {
            val density = parent.resources.displayMetrics.density
            val padding = (24 * density).toInt()
            val view =
                android.widget.TextView(parent.context).apply {
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setPadding(padding, padding, padding, padding)
                    maxWidth = (420 * density).toInt()
                    setTextAppearance(android.R.style.TextAppearance_Material_Medium)
                    setBackgroundResource(R.drawable.tv_empty_card_background)
                }
            return ViewHolder(view)
        }

        override fun onBindViewHolder(
            viewHolder: ViewHolder,
            item: Any?,
        ) {
            (viewHolder.view as android.widget.TextView).setText(R.string.noBooksInLibrary)
        }

        override fun onUnbindViewHolder(viewHolder: ViewHolder) = Unit
    }

    /**
     * Diffs rows by header name. Rows whose books are unchanged keep their existing
     * [ListRow] instance, preserving Spotlight/d-pad focus across library updates.
     */
    internal class BookRowDiffCallback : DiffCallback<ListRow>() {
        override fun areItemsTheSame(
            oldItem: ListRow,
            newItem: ListRow,
        ): Boolean = oldItem.headerItem.name == newItem.headerItem.name

        override fun areContentsTheSame(
            oldItem: ListRow,
            newItem: ListRow,
        ): Boolean {
            val oldBooks = oldItem.adapter.books()
            val newBooks = newItem.adapter.books()
            return oldBooks == newBooks
        }

        private fun androidx.leanback.widget.ObjectAdapter.books(): List<Book> = (0 until size()).mapNotNull { get(it) as? Book }
    }

    private fun launchPlayer(book: Book) {
        // Start TvPlayerActivity with selected book
        val intent =
            android.content.Intent(requireContext(), TvPlayerActivity::class.java).apply {
                putExtra("book_id", book.id)
            }
        startActivity(intent)
    }
}

/** Placeholder row item for the empty library; identity-compared in the click listener. */
private val EMPTY_STATE_ITEM = Any()
