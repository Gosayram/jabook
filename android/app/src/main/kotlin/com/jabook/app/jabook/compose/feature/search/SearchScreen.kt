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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.jabook.app.jabook.compose.feature.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AdaptStrategy
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.rememberSupportingPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.logger.LoggerFactoryImpl
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.data.model.DownloadStatus
import com.jabook.app.jabook.compose.designsystem.component.EmptyState
import com.jabook.app.jabook.compose.designsystem.component.ErrorScreen
import com.jabook.app.jabook.compose.designsystem.component.LoadingScreen
import com.jabook.app.jabook.compose.domain.model.Book
import com.jabook.app.jabook.compose.domain.model.BookActionsProvider
import com.jabook.app.jabook.compose.domain.model.BookDisplayMode
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.domain.model.SearchFilters
import com.jabook.app.jabook.compose.domain.model.SearchHistoryItem
import com.jabook.app.jabook.compose.domain.model.SearchSortOrder
import com.jabook.app.jabook.compose.feature.festive.snowy
import com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel
import com.jabook.app.jabook.compose.feature.library.UnifiedBooksView
import kotlinx.coroutines.launch

/**
 * Logger for SearchScreen Composable functions.
 */
private val searchScreenLogger by lazy { LoggerFactoryImpl().get("SearchScreen") }

/**
 * Search screen for finding audiobooks.
 *
 * Features:
 * - Real-time local search with debouncing
 * - Online Rutracker search
 * - Search results in grid layout
 * - Clear search button
 * - Loading and error states
 * - Search history
 *
 * @param onNavigateBack Callback to navigate back
 * @param onBookClick Callback when book is clicked (local Book)
 * @param onOnlineBookClick Callback when online search result is clicked
 * @param onSearchOnline Callback to delegate the query to the dedicated RuTracker search screen
 * @param viewModel ViewModel provided by Hilt
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3AdaptiveApi::class)
@Composable
public fun SearchScreen(
    onNavigateBack: () -> Unit,
    onBookClick: (String) -> Unit,
    onOnlineBookClick: (RutrackerSearchResult) -> Unit,
    onSearchOnline: (String, SearchSortOrder) -> Unit,
    modifier: Modifier = Modifier,
    onOpenCategory: (String, SearchSortOrder) -> Unit = { _, _ -> },
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val localResults by viewModel.localResults.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()

    var showSortMenu by rememberSaveable { mutableStateOf(false) }

    // Navigator for SupportingPaneScaffold — canonical supporting pane per foundations/layout.
    // scaffoldNavigator.scaffoldDirective is the library default: 24dp spacer, 360/412 pane widths.
    // Hide (not reflow) on single-pane widths: otherwise filters stack under the results on phones and stay open.
    val scaffoldNavigator =
        rememberSupportingPaneScaffoldNavigator(
            adaptStrategies =
                SupportingPaneScaffoldDefaults.adaptStrategies(
                    supportingPaneAdaptStrategy = AdaptStrategy.Hide,
                ),
        )
    val scope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler(enabled = scaffoldNavigator.canNavigateBack()) {
        scope.launch { scaffoldNavigator.navigateBack() }
    }

    // Check index status for online search
    val indexingViewModel: IndexingViewModel = hiltViewModel()
    val context = LocalContext.current
    val isIndexing by indexingViewModel.isIndexing.collectAsStateWithLifecycle()
    val indexSize by indexingViewModel.indexSize.collectAsStateWithLifecycle()
    val indexSizeKnown by indexingViewModel.indexSizeKnown.collectAsStateWithLifecycle()
    val popularTopics by viewModel.popularTopics.collectAsStateWithLifecycle()
    // Results as cards (2 columns, full captions) or a dense list (small covers, small type, more per screen).
    // Read off the main thread: getSharedPreferences stats the prefs dir on every call (StrictMode: 65-180 ms per tab entry).
    var savedAsList by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        if (savedAsList == null) {
            savedAsList =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context
                        .getSharedPreferences(
                            SEARCH_UI_PREFS,
                            android.content.Context.MODE_PRIVATE,
                        ).getBoolean(KEY_RESULTS_AS_LIST, false)
                }
        }
    }
    val resultsAsList = savedAsList ?: false
    // A guest's first sync fills the index after this screen opened: fill the shelf then.
    LaunchedEffect(indexSize > 0) {
        if (indexSize > 0 && popularTopics.isEmpty()) viewModel.loadPopularTopics()
    }
    val indexCategories by viewModel.indexCategories.collectAsStateWithLifecycle()
    // Categories follow the index: read when it has topics and again when its size changes (an update).
    LaunchedEffect(indexSize) { if (indexSize > 0) viewModel.loadIndexCategories() }
    val indexingProgress by indexingViewModel.indexingProgress.collectAsStateWithLifecycle()
    // Empty index: fetch the shared snapshot in the background, no button press needed.
    androidx.compose.runtime.LaunchedEffect(Unit) { indexingViewModel.refreshSnapshotIfEmpty() }

    // The adaptive pane moves focus into itself when it appears, and the first focusable is the query field: the
    // keyboard opened every time the Search tab was picked. Typing starts on a tap; a d-pad still reaches the field.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        focusManager.clearFocus()
    }

    // Removed filter sheet - using adaptive pane instead
    // Premium Background Gradient
    val backgroundGradient =
        Brush.verticalGradient(
            colors =
                listOf(
                    MaterialTheme.colorScheme.background,
                    MaterialTheme.colorScheme.surface,
                ),
        )

    // SupportingPaneScaffold for adaptive filter display
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(backgroundGradient),
    ) {
        SupportingPaneScaffold(
            directive = scaffoldNavigator.scaffoldDirective,
            value = scaffoldNavigator.scaffoldValue,
            mainPane = {
                AnimatedPane {
                    Scaffold(
                        // TopAppBar applies statusBars insets itself; zeroed to avoid double inset under NavigationSuiteScaffold.
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        containerColor = Color.Transparent, // Transparent to show gradient
                        topBar = {
                            com.jabook.app.jabook.compose.feature.festive.FestiveTopBar {
                                TopAppBar(
                                    windowInsets =
                                        com.jabook.app.jabook.compose.feature.festive.festiveTopBarInsets(
                                            androidx.compose.material3.TopAppBarDefaults.windowInsets,
                                        ),
                                    title = {
                                        TextField(
                                            value = searchQuery,
                                            onValueChange = { viewModel.onSearchQueryChanged(it) },
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .snowy("search_field", 28.dp)
                                                    .onPreviewKeyEvent { event ->
                                                        // Escape clears the query while the field holds focus (TV/keyboard)
                                                        if (
                                                            event.type == KeyEventType.KeyUp &&
                                                            event.key == Key.Escape &&
                                                            searchQuery.isNotEmpty()
                                                        ) {
                                                            viewModel.clearSearch()
                                                            true
                                                        } else {
                                                            false
                                                        }
                                                    },
                                            // Short and one line: beside three icons on a 360 dp phone "Введите запрос" wrapped or was cut to "Введите …".
                                            placeholder = {
                                                Text(
                                                    stringResource(R.string.search),
                                                    maxLines = 1,
                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                )
                                            },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            // Local results filter as you type; the keyboard's Search key goes on to RuTracker.
                                            keyboardActions =
                                                KeyboardActions(onSearch = {
                                                    if (searchQuery.isNotBlank()) {
                                                        onSearchOnline(
                                                            searchQuery,
                                                            sortOrder,
                                                        )
                                                    } else {
                                                        defaultKeyboardAction(ImeAction.Done)
                                                    }
                                                }),
                                            // Pill like the library search bar, so the tab reads as search at a glance.
                                            shape = CircleShape,
                                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                            colors =
                                                TextFieldDefaults.colors(
                                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    focusedIndicatorColor = Color.Transparent,
                                                    unfocusedIndicatorColor = Color.Transparent,
                                                ),
                                            trailingIcon = {
                                                // Fixed-size slot so the field doesn't shift when the icon appears
                                                Box(
                                                    modifier = Modifier.size(28.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    AnimatedVisibility(
                                                        visible = searchQuery.isNotBlank(),
                                                        enter = fadeIn() + scaleIn(),
                                                        exit = fadeOut() + scaleOut(),
                                                    ) {
                                                        IconButton(onClick = viewModel::clearSearch) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Clear,
                                                                contentDescription = stringResource(R.string.clearSearch),
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    },
                                    // Top-level tab: no up arrow (Material 3); system back still works.
                                    actions = {
                                        IconButton(
                                            onClick = {
                                                val asList = !resultsAsList
                                                savedAsList = asList
                                                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                    context
                                                        .getSharedPreferences(SEARCH_UI_PREFS, android.content.Context.MODE_PRIVATE)
                                                        .edit()
                                                        .putBoolean(KEY_RESULTS_AS_LIST, asList)
                                                        .apply()
                                                }
                                            },
                                        ) {
                                            Icon(
                                                if (resultsAsList) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                                                contentDescription =
                                                    stringResource(if (resultsAsList) R.string.viewModeGrid else R.string.viewModeList),
                                            )
                                        }
                                        // Sort Button
                                        Box {
                                            IconButton(onClick = { showSortMenu = true }) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.Sort,
                                                    contentDescription = stringResource(R.string.sort),
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = showSortMenu,
                                                onDismissRequest = { showSortMenu = false },
                                            ) {
                                                SearchSortOrder.entries.forEach { order ->
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(order.labelRes())) },
                                                        onClick = {
                                                            viewModel.updateSortOrder(order)
                                                            showSortMenu = false
                                                        },
                                                        // Trailing check keeps every label on the same start edge.
                                                        trailingIcon =
                                                            if (order == sortOrder) {
                                                                { Icon(Icons.Filled.Check, contentDescription = null) }
                                                            } else {
                                                                null
                                                            },
                                                    )
                                                }
                                            }
                                        }

                                        // Filter Button - toggles supporting pane
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    if (scaffoldNavigator.canNavigateBack()) {
                                                        scaffoldNavigator.navigateBack()
                                                    } else {
                                                        scaffoldNavigator.navigateTo(SupportingPaneScaffoldRole.Supporting)
                                                    }
                                                }
                                            },
                                        ) {
                                            // Dot = filters are on (otherwise "why so few results?" has no answer on screen)
                                            androidx.compose.material3.BadgedBox(
                                                badge = { if (filters.isActive()) androidx.compose.material3.Badge() },
                                            ) {
                                                Icon(
                                                    Icons.Filled.FilterList,
                                                    contentDescription = stringResource(R.string.filters),
                                                )
                                            }
                                        }
                                    },
                                    colors =
                                        TopAppBarDefaults.topAppBarColors(
                                            containerColor = Color.Transparent,
                                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        ),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { padding ->
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(16.dp)
                                    .then(
                                        run {
                                            val wsc = LocalWindowSizeClass.current
                                            val maxW = wsc?.let { AdaptiveUtils.getMaxContentWidth(it) }
                                            if (maxW != null) Modifier.widthIn(max = maxW) else Modifier
                                        },
                                    ),
                        ) {
                            // Show indexing message if index is empty
                            if (indexSizeKnown && indexSize == 0 && !isIndexing) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors =
                                        CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.indexNotCreatedTitle),
                                            style = MaterialTheme.typography.titleMedium,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = stringResource(R.string.indexNotCreatedDescriptionLong),
                                            style = MaterialTheme.typography.bodySmall,
                                            textAlign = TextAlign.Center,
                                        )
                                        // The last attempt failed: say why instead of silently showing the same card again.
                                        if (indexingProgress is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.Error) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = stringResource(R.string.indexingFailedRetry),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.error,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Button(
                                            onClick = {
                                                indexingViewModel.startIndexing(context)
                                            },
                                        ) {
                                            Text(stringResource(R.string.startIndexing))
                                        }
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                            } else if (indexSizeKnown && indexSize == 0) {
                                // Indexing queued or running: the start banner hid, so show progress instead of nothing
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors =
                                        CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        ),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.indexingInProgressTitle),
                                            style = MaterialTheme.typography.titleSmall,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.indexingInProgressDescription),
                                            style = MaterialTheme.typography.bodySmall,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        androidx.compose.material3.LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                            }

                            // Online search button - only show if index exists
                            if (searchQuery.isNotEmpty()) {
                                if (indexSize > 0) {
                                    Button(
                                        onClick = { onSearchOnline(searchQuery, sortOrder) },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Filled.Search, contentDescription = null)
                                        Spacer(Modifier.padding(4.dp))
                                        Text(stringResource(R.string.searchOnlineRutracker))
                                    }
                                    Spacer(Modifier.height(16.dp))
                                }
                            }

                            // Genre discovery chips (shown when query is empty)
                            if (searchQuery.isEmpty()) {
                                SearchDiscoverySection(
                                    categories = indexCategories,
                                    onCategoryClick = { onOpenCategory(it, sortOrder) },
                                    // No index yet: the old genre shortcuts search the word instead.
                                    onGenreClick = { genre -> onSearchOnline(genre, sortOrder) },
                                )
                                Spacer(Modifier.height(16.dp))
                            }

                            // Content based on UI state
                            when (val state = uiState) {
                                is SearchUiState.Idle ->
                                    if (searchQuery.isEmpty() && (popularTopics.isNotEmpty() || filters.isActive())) {
                                        Column(modifier = Modifier.fillMaxSize()) {
                                            if (searchHistory.isNotEmpty()) {
                                                SearchHistoryList(
                                                    history = searchHistory,
                                                    onItemClick = viewModel::onSearchQueryChanged,
                                                    onItemDelete = { id -> viewModel.deleteSearchHistoryItem(id) },
                                                    onClearHistory = viewModel::clearSearchHistory,
                                                    modifier = Modifier.heightIn(max = 220.dp),
                                                )
                                            }
                                            Text(
                                                text =
                                                    stringResource(
                                                        when (sortOrder) {
                                                            SearchSortOrder.RELEVANCE,
                                                            SearchSortOrder.SEEDERS_DESC,
                                                            -> R.string.searchPopularTitle
                                                            SearchSortOrder.DATE_DESC -> R.string.recently_indexed_title
                                                            else -> sortOrder.labelRes()
                                                        },
                                                    ),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                                            )
                                            if (popularTopics.isEmpty()) {
                                                EmptyState(
                                                    message = stringResource(R.string.noResultsForFilters),
                                                    ctaText = stringResource(R.string.resetFiltersButton),
                                                    onCta = { viewModel.updateFilters(SearchFilters()) },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            } else {
                                                // Another order or filter is another list: start from its top.
                                                key(popularTopics.first().topicId) {
                                                    OnlineSearchResults(
                                                        results = popularTopics,
                                                        favoriteIds = favoriteIds,
                                                        onBookClick = onOnlineBookClick,
                                                        onToggleFavorite = { result -> viewModel.toggleFavorite(result) },
                                                        asList = resultsAsList,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        // Show local results only
                                        LocalSearchResults(
                                            query = searchQuery,
                                            results = localResults,
                                            searchHistory = searchHistory,
                                            onBookClick = onBookClick,
                                            onHistoryItemClick = { query ->
                                                viewModel.onSearchQueryChanged(query)
                                                // Optionally trigger online search automatically or just set query
                                            },
                                            onHistoryItemDelete = { id -> viewModel.deleteSearchHistoryItem(id) },
                                            onClearHistory = viewModel::clearSearchHistory,
                                            asList = resultsAsList,
                                        )
                                    }

                                is SearchUiState.Loading -> {
                                    LoadingScreen()
                                }

                                is SearchUiState.Success -> {
                                    OnlineSearchResults(
                                        results = state.onlineResults,
                                        favoriteIds = favoriteIds,
                                        onBookClick = onOnlineBookClick,
                                        onToggleFavorite = { result -> viewModel.toggleFavorite(result) },
                                        asList = resultsAsList,
                                    )
                                }

                                is SearchUiState.Error -> {
                                    ErrorScreen(
                                        onRetry = viewModel::searchOnline,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            supportingPane = {
                AnimatedPane {
                    // Show filters pane
                    SearchFiltersPane(
                        filters = filters,
                        onApplyFilters = { newFilters ->
                            viewModel.updateFilters(newFilters)
                            // On compact screens, navigate back after applying
                            scope.launch {
                                if (scaffoldNavigator.canNavigateBack()) {
                                    scaffoldNavigator.navigateBack()
                                }
                            }
                        },
                        onReset = {
                            viewModel.updateFilters(SearchFilters())
                        },
                        // Full-screen pane on phones had no way out but the system Back gesture
                        onClose =
                            if (scaffoldNavigator.canNavigateBack()) {
                                { scope.launch { scaffoldNavigator.navigateBack() } }
                            } else {
                                null
                            },
                    )
                }
            },
            modifier = Modifier, // The original modifier is now applied to the Box
        )
    }
}

/**
 * Local search results.
 */
@Composable
private fun LocalSearchResults(
    query: String,
    results: List<Book>,
    searchHistory: List<SearchHistoryItem>,
    onBookClick: (String) -> Unit,
    onHistoryItemClick: (String) -> Unit,
    onHistoryItemDelete: (Int) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
    asList: Boolean = false,
) {
    // While typing, past searches containing the query act as live suggestions
    val matchingHistory =
        if (query.isNotEmpty()) {
            searchHistory.filter { it.query.contains(query, ignoreCase = true) }
        } else {
            emptyList()
        }

    when {
        query.isEmpty() -> {
            if (searchHistory.isNotEmpty()) {
                SearchHistoryList(
                    history = searchHistory,
                    onItemClick = onHistoryItemClick,
                    onItemDelete = onHistoryItemDelete,
                    onClearHistory = onClearHistory,
                    modifier = modifier,
                )
            }
            // No history: the genre chips above already invite a first search, a second prompt is noise.
        }

        results.isEmpty() -> {
            if (matchingHistory.isNotEmpty()) {
                SearchHistorySuggestions(
                    suggestions = matchingHistory,
                    onItemClick = onHistoryItemClick,
                )
            } else {
                EmptyState(
                    message = stringResource(R.string.noLocalBooksFound, query),
                )
            }
        }

        else -> {
            Column(modifier = modifier.fillMaxSize()) {
                if (matchingHistory.isNotEmpty()) {
                    SearchHistorySuggestions(
                        suggestions = matchingHistory,
                        onItemClick = onHistoryItemClick,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                // Use UnifiedBooksView for local results
                UnifiedBooksView(
                    books = results,
                    displayMode = if (asList) BookDisplayMode.LIST_COMPACT else BookDisplayMode.GRID_COMFORTABLE,
                    actionsProvider =
                        BookActionsProvider(
                            onBookClick = onBookClick,
                            onBookLongPress = {},
                            onToggleFavorite = { _, _ -> },
                            favoriteIds = emptySet(),
                            showProgress = false,
                            showFavoriteButton = false,
                            showFullText = true,
                        ),
                    modifier =
                        Modifier
                            .weight(1f)
                            .edgeToEdgeInScreenPadding()
                            .fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Live search-history suggestions shown while the query is non-empty.
 * Reuses the history section title; tapping a suggestion fills the query
 * (which re-runs that past search).
 */
@Composable
private fun SearchHistorySuggestions(
    suggestions: List<SearchHistoryItem>,
    onItemClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.edgeToEdgeInScreenPadding().fillMaxWidth()) {
        Text(
            text = stringResource(R.string.recentSearches),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        suggestions.forEach { item ->
            ListItem(
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onItemClick(item.query) },
            ) {
                Text(item.query)
            }
        }
    }
}

@Composable
private fun SearchHistoryList(
    history: List<SearchHistoryItem>,
    onItemClick: (String) -> Unit,
    onItemDelete: (Int) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.edgeToEdgeInScreenPadding().fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.recentSearches),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            TextButton(onClick = onClearHistory) {
                Text(stringResource(R.string.clearAll))
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(
                items = history,
                key = { it.id },
                contentType = { "history_item" },
            ) { item ->
                ListItem(
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        IconButton(onClick = { onItemDelete(item.id) }) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.delete),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onItemClick(item.query) },
                ) {
                    Text(item.query)
                }
            }
        }
    }
}

/**
 * Online search results using unified components.
 */
@Composable
private fun OnlineSearchResults(
    results: List<RutrackerSearchResult>,
    favoriteIds: Set<String>,
    onBookClick: (RutrackerSearchResult) -> Unit,
    onToggleFavorite: (RutrackerSearchResult) -> Unit,
    modifier: Modifier = Modifier,
    asList: Boolean = false,
) {
    // Log results for debugging
    LaunchedEffect(results.size) {
        searchScreenLogger.d {
            "OnlineSearchResults: ${results.size} results, ${favoriteIds.size} favorites"
        }
        if (results.isNotEmpty()) {
            val sample = results.take(3)
            sample.forEachIndexed { index, result ->
                searchScreenLogger.d {
                    "  Result[$index]: id='${result.topicId}', " +
                        "title='${result.title.take(40)}', " +
                        "author='${result.author.take(30)}', " +
                        "coverUrl=${if (result.coverUrl.isNullOrBlank()) "null/empty" else "present"}, " +
                        "valid=${result.isValid()}"
                }
            }
            // Check for invalid results
            val invalidResults = results.filter { !it.isValid() }
            if (invalidResults.isNotEmpty()) {
                searchScreenLogger.w {
                    "Found ${invalidResults.size} invalid results out of ${results.size}"
                }
                invalidResults.take(3).forEachIndexed { index, result ->
                    searchScreenLogger.w {
                        "  Invalid[$index]: id='${result.topicId}', " +
                            "title='${result.title.take(30)}', " +
                            "author='${result.author.take(20)}'"
                    }
                }
            }
        }
    }

    if (results.isEmpty()) {
        EmptyState(
            message = stringResource(R.string.noResults),
        )
    } else {
        // Convert SearchResults to Books for unified display
        val booksFromResults =
            remember(results) {
                results.mapIndexed { index, result ->
                    // "Author - Title [Narrator, 2024, MP3]": the card shows the title and narrator, not the whole line.
                    val parts =
                        com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                            .parse(result.title, knownAuthor = result.author)
                    val book =
                        Book(
                            id = result.topicId,
                            title = parts.title.ifBlank { result.title },
                            narrator = parts.details.firstOrNull()?.takeIf { detail -> detail.none(Char::isDigit) },
                            author = result.uploader ?: result.author,
                            coverUrl = result.coverUrl,
                            description = null,
                            totalDuration = kotlin.time.Duration.ZERO,
                            currentPosition = kotlin.time.Duration.ZERO,
                            progress = 0f,
                            currentChapterIndex = 0,
                            downloadStatus = DownloadStatus.NOT_DOWNLOADED,
                            downloadProgress = 0f,
                            localPath = null,
                            addedDate = System.currentTimeMillis(),
                            lastPlayedDate = null,
                            isFavorite = favoriteIds.contains(result.topicId),
                            sourceUrl = result.torrentUrl,
                        )
                    // Log if book has empty/invalid data
                    if (book.title.isBlank() || book.author.isBlank()) {
                        searchScreenLogger.w {
                            "Book[$index] has empty data: id='${book.id}', " +
                                "title='${book.title}', author='${book.author}'"
                        }
                    }
                    book
                }
            }

        searchScreenLogger.d {
            "Converted ${results.size} results to ${booksFromResults.size} books"
        }

        UnifiedBooksView(
            books = booksFromResults,
            displayMode = if (asList) BookDisplayMode.LIST_COMPACT else BookDisplayMode.GRID_COMFORTABLE,
            actionsProvider =
                BookActionsProvider(
                    onBookClick = { bookId ->
                        // Find original SearchResult by topicId
                        results.find { it.topicId == bookId }?.let(onBookClick)
                    },
                    onBookLongPress = {},
                    onToggleFavorite = { bookId, _ ->
                        // Find original SearchResult by topicId
                        results.find { it.topicId == bookId }?.let(onToggleFavorite)
                    },
                    favoriteIds = favoriteIds,
                    showProgress = false,
                    showFavoriteButton = true,
                    showFullText = true,
                ),
            modifier = modifier.edgeToEdgeInScreenPadding().fillMaxSize(),
        )
    }
}

/**
 * Genre discovery section shown when search query is empty.
 * Provides quick-access genre chips for remote search discovery.
 */
@Composable
private fun SearchDiscoverySection(
    categories: List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount>,
    onCategoryClick: (String) -> Unit,
    onGenreClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (categories.isNotEmpty()) {
        IndexCategoriesSection(categories, onCategoryClick, modifier)
        return
    }
    val genres =
        listOf(
            R.string.genreClassics to stringResource(R.string.genreClassics),
            R.string.genreSciFi to stringResource(R.string.genreSciFi),
            R.string.genreDetective to stringResource(R.string.genreDetective),
            R.string.genreHistory to stringResource(R.string.genreHistory),
            R.string.genreBiographies to stringResource(R.string.genreBiographies),
            R.string.genreChildren to stringResource(R.string.genreChildren),
        )

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.searchDiscoveryTitle),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        // Edge to edge like the library's filter chips: the row bleeds through the parent's 16 dp padding and pads
        // its content instead, so the first chip lines up with the title and the row scrolls out at the screen edge
        // (clipped 16 dp short of it, "Исто|" looked cut off).
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.edgeToEdgeInScreenPadding(),
        ) {
            items(genres.size, key = { it }, contentType = { "genre_chip" }) { index ->
                val (_, label) = genres[index]
                // A one-shot query shortcut, not a toggle: suggestion chip, not filter chip.
                androidx.compose.material3.SuggestionChip(
                    onClick = { onGenreClick(label) },
                    label = { Text(label) },
                    modifier = Modifier.snowy("genre_$label", 8.dp, topInset = 8.dp),
                )
            }
        }
    }
}

internal fun SearchSortOrder.labelRes(): Int =
    when (this) {
        SearchSortOrder.RELEVANCE -> R.string.sort_relevance
        SearchSortOrder.DATE_DESC -> R.string.sortByDateDesc
        SearchSortOrder.DATE_ASC -> R.string.sortByDateAsc
        SearchSortOrder.SIZE_DESC -> R.string.sort_size_desc
        SearchSortOrder.SIZE_ASC -> R.string.sort_size_asc
        SearchSortOrder.SEEDERS_DESC -> R.string.sort_seeders_desc
        SearchSortOrder.TITLE_ASC -> R.string.sort_title_asc
        SearchSortOrder.TITLE_DESC -> R.string.sort_title_desc
    }

/** Undoes the screen's 16 dp side padding for rows and lists that bring the same padding of their own. */
private fun Modifier.edgeToEdgeInScreenPadding(): Modifier =
    layout { measurable, constraints ->
        val bleed = 16.dp.roundToPx()
        val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + 2 * bleed))
        layout(constraints.maxWidth, placeable.height) { placeable.place(-bleed, 0) }
    }

private const val SEARCH_UI_PREFS = "search_ui"
private const val KEY_RESULTS_AS_LIST = "results_as_list"

/**
 * The offline index's categories (RuTracker subforums) as the Search tab's way to browse: the largest ones as chips,
 * and "Все категории" with every category and its release count. A category opens as a browse of the index (most
 * seeded first), not as a text search for its name.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun IndexCategoriesSection(
    categories: List<com.jabook.app.jabook.compose.data.local.dao.IndexCategoryCount>,
    onCategoryClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
        // "All" sits by the title (the usual "see all" spot): at the end of a row of long names it was off screen.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.searchCategoriesTitle),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.TextButton(onClick = { showAll = true }) {
                Text(stringResource(R.string.searchAllCategories, categories.size))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.edgeToEdgeInScreenPadding(),
        ) {
            val top = categories.take(TOP_CATEGORY_CHIPS)
            items(top, key = { it.name }, contentType = { "category_chip" }) { category ->
                androidx.compose.material3.SuggestionChip(
                    onClick = { onCategoryClick(category.name) },
                    label = {
                        Text(
                            com.jabook.app.jabook.compose.feature.search.rutracker
                                .shortCategoryName(category.name),
                        )
                    },
                    modifier = Modifier.snowy("category_${category.name}", 8.dp, topInset = 8.dp),
                )
            }
        }
    }
    if (showAll) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showAll = false }) {
            Text(
                text = stringResource(R.string.searchCategoriesTitle),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            // Clear of the navigation bar: with 3-button navigation the last categories sat under its buttons.
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.navigationBarsPadding(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(categories, key = { it.name }) { category ->
                    androidx.compose.material3.ListItem(
                        trailingContent = {
                            Text(
                                text = category.count.toString(),
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        colors =
                            androidx.compose.material3.ListItemDefaults.colors(
                                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                        modifier =
                            Modifier.clickable {
                                showAll = false
                                onCategoryClick(category.name)
                            },
                    ) {
                        Text(category.name)
                    }
                }
            }
        }
    }
}

/** Categories shown as chips before "all categories". */
private const val TOP_CATEGORY_CHIPS = 8
