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

package com.jabook.app.jabook.compose.feature.search.rutracker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.navigation.NavigationClickGuard
import com.jabook.app.jabook.compose.core.theme.SurfaceElevationTokens
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.CoverWaterfallPolicy
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.core.util.UiFormatters
import com.jabook.app.jabook.compose.designsystem.component.ErrorScreen
import com.jabook.app.jabook.compose.designsystem.component.JabookModalBottomSheet
import com.jabook.app.jabook.compose.designsystem.component.LoadingScreen
import com.jabook.app.jabook.compose.designsystem.component.RemoteImage
import com.jabook.app.jabook.compose.domain.model.RutrackerSearchResult
import com.jabook.app.jabook.compose.feature.festive.snowy
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * RuTracker search screen.
 *
 * Demonstrates integration of all RuTracker components:
 * - RutrackerSimpleDecoder (simple encoding decoder)
 * - RutrackerParser with cascading selectors
 * - ParsingResult error handling
 * - MirrorManager, proper headers
 *
 * @param initialQuery Optional query pre-filled and searched once on first composition
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
public fun RutrackerSearchScreen(
    onNavigateBack: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNavigateToAuth: () -> Unit = {},
    modifier: Modifier = Modifier,
    initialQuery: String? = null,
    category: String? = null,
    viewModel: RutrackerSearchViewModel = hiltViewModel(),
    indexingViewModel: com.jabook.app.jabook.compose.feature.indexing.IndexingViewModel = hiltViewModel(),
) {
    // Get window size class for adaptive sizing
    val context = androidx.compose.ui.platform.LocalContext.current
    val windowSizeClass = LocalWindowSizeClass.current
    val contentPadding = AdaptiveUtils.getContentPaddingOrDefault(windowSizeClass)
    val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)

    var searchQuery by rememberSaveable { mutableStateOf(initialQuery.orEmpty()) }
    val submit: () -> Unit = {
        if (category != null) viewModel.openCategory(category, searchQuery) else viewModel.search(searchQuery)
    }
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val recentTopics by viewModel.recentTopics.collectAsStateWithLifecycle()
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()

    // Indexing state
    val indexingProgress by indexingViewModel.indexingProgress.collectAsStateWithLifecycle()
    val isIndexing by indexingViewModel.isIndexing.collectAsStateWithLifecycle()
    val indexSize by indexingViewModel.indexSize.collectAsStateWithLifecycle()
    val forumStatuses by indexingViewModel.forumStatuses.collectAsStateWithLifecycle()
    val indexingStartTime by indexingViewModel.indexingStartTime.collectAsStateWithLifecycle()
    val navigationClickGuard = remember { NavigationClickGuard() }
    val safeNavigateBack = dropUnlessResumed { navigationClickGuard.run(onNavigateBack) }
    var showIndexingDialog by rememberSaveable { mutableStateOf(false) }

    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showSortMenu by rememberSaveable { mutableStateOf(false) }
    var indexCheckCompleted by remember { mutableStateOf(false) }

    // Initial index check for UI status; do not auto-open indexing dialog here to avoid
    // false-positive prompts while foreground indexing state is still synchronizing.
    LaunchedEffect(Unit) {
        indexingViewModel.getIndexSize()
        indexCheckCompleted = true
    }

    // Once per ViewModel: coming back from a topic must not replace the user's new query with the initial one.
    LaunchedEffect(Unit) {
        if (!viewModel.consumeInitialRequest()) return@LaunchedEffect
        // A category opens as an offline browse of the index (the query, if any, searches inside it).
        if (category != null) {
            viewModel.openCategory(category, initialQuery.orEmpty())
        } else {
            initialQuery?.takeIf { it.isNotBlank() }?.let(viewModel::search)
        }
    }

    LaunchedEffect(indexSize) {
        if (indexSize > 0) viewModel.loadRecentTopics()
    }

    // Show indexing dialog when indexing is active
    if (showIndexingDialog && indexingProgress !is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.Idle) {
        com.jabook.app.jabook.compose.feature.indexing.IndexingProgressDialog(
            progress = indexingProgress,
            forumStatuses = forumStatuses,
            indexingStartTime = indexingStartTime ?: 0L,
            onDismiss = {
                if (indexingProgress is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.Completed ||
                    indexingProgress is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.Error ||
                    indexingProgress is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.Paused
                ) {
                    showIndexingDialog = false
                }
            },
            onHide = {
                // Hide dialog and start foreground service to continue indexing in background
                showIndexingDialog = false
                indexingViewModel.startIndexingInBackground(context)
            },
            onNavigateToAuth = onNavigateToAuth,
            onPauseIndexing = indexingViewModel::pauseIndexing,
            onResumeIndexing = {
                showIndexingDialog = false
                // Re-enqueues the worker; backfill resumes from persisted cursors
                indexingViewModel.startIndexing(context)
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = category?.let(::shortCategoryName) ?: stringResource(R.string.search_rutracker),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = safeNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    // Sort button with menu
                    Box {
                        IconButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.sort))
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_relevance)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.RELEVANCE)
                                    showSortMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_seeders_desc)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.SEEDERS_DESC)
                                    showSortMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_size_desc)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.SIZE_DESC)
                                    showSortMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_size_asc)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.SIZE_ASC)
                                    showSortMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_title_asc)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.TITLE_ASC)
                                    showSortMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sort_title_desc)) },
                                onClick = {
                                    viewModel.updateSortOrder(RutrackerSortOrder.TITLE_DESC)
                                    showSortMenu = false
                                },
                            )
                        }
                    }

                    // Filter button
                    IconButton(onClick = { showFilters = true }) {
                        androidx.compose.material3.BadgedBox(
                            badge = { if (filters.isActive()) androidx.compose.material3.Badge() },
                        ) {
                            Icon(
                                Icons.Filled.FilterList,
                                contentDescription = stringResource(R.string.filters_and_sort),
                            )
                        }
                    }
                },
            )
        },
        modifier = modifier,
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(contentPadding),
        ) {
            // Search field
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(if (category != null) R.string.searchInCategory else R.string.search_query)) },
                trailingIcon = {
                    IconButton(onClick = { submit() }) {
                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.search))
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
            )

            Spacer(modifier = Modifier.height(itemSpacing))

            // Index status card (render only after initial index check completes); a category is already the index.
            if (indexCheckCompleted && category == null) {
                when {
                    indexCheckCompleted &&
                        indexSize == 0 &&
                        (isIndexing || indexingProgress is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.InProgress) -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = stringResource(R.string.indexingInProgressTitle),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.indexingInProgressDescription),
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                @OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
                                androidx.compose.material3.LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        Spacer(modifier = Modifier.height(itemSpacing))
                    }
                    indexCheckCompleted &&
                        indexSize == 0 &&
                        !isIndexing &&
                        indexingProgress !is com.jabook.app.jabook.compose.data.indexing.IndexingProgress.InProgress -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = stringResource(R.string.indexNotCreatedTitle),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.indexNotCreatedDescriptionShort),
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Button(
                                    onClick = {
                                        showIndexingDialog = true
                                        indexingViewModel.startIndexing(context)
                                    },
                                ) {
                                    Text(stringResource(R.string.startIndexing))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(itemSpacing))
                    }
                    else -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val indexTopicsCount =
                                        pluralStringResource(
                                            R.plurals.indexTopicsCount,
                                            indexSize,
                                            indexSize,
                                        )
                                    Text(
                                        text = stringResource(R.string.indexStatusWithTopics, indexTopicsCount),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = stringResource(R.string.searchWorksOffline),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        showIndexingDialog = true
                                        indexingViewModel.startIndexing(context)
                                    },
                                    // primary text on primaryContainer was ~2:1; use the container's on-colour
                                    colors =
                                        ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                ) {
                                    Text(stringResource(R.string.updateAction))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(itemSpacing))
                    }
                }
            }

            // Results
            when (val state = searchState) {
                is SearchState.Empty -> {
                    if (recentTopics.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.enter_search_query),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        // ponytail: дата индексации, не релиза — см. OfflineSearchDao.getRecentTopics
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(itemSpacing),
                            contentPadding = PaddingValues(vertical = itemSpacing),
                        ) {
                            item {
                                Text(
                                    text = stringResource(R.string.recently_indexed_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            item {
                                Text(
                                    text = stringResource(R.string.recently_indexed_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(recentTopics, key = { it.result.topicId }) { uiModel ->
                                SearchResultCard(
                                    result = uiModel.result,
                                    isInLibrary = uiModel.isInLibrary,
                                    onClick = { onTopicClick(uiModel.result.topicId) },
                                    onCoverNeeded = viewModel::requestCoverLoad,
                                )
                            }
                        }
                    }
                }

                is SearchState.Loading -> {
                    LoadingScreen()
                }

                // Not the recent list: unrelated topics under a query read as wrong results.
                is SearchState.NoResults -> {
                    com.jabook.app.jabook.compose.designsystem.component.EmptyState(
                        message = stringResource(R.string.searchNothingFound, state.query),
                        subtitle =
                            stringResource(
                                if (state.filteredOut) R.string.noResultsForFilters else R.string.searchNothingFoundHint,
                            ),
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                is SearchState.Success -> {
                    val resultsListState = rememberLazyListState()
                    LaunchedEffect(state.results) {
                        snapshotFlow {
                            resultsListState.layoutInfo.visibleItemsInfo
                                .mapNotNull { visibleItem ->
                                    state.results.getOrNull(visibleItem.index)?.result?.let { result ->
                                        result.topicId.takeIf {
                                            it.isNotBlank() && result.coverUrl.isNullOrBlank()
                                        }
                                    }
                                }.filter(String::isNotBlank)
                        }.distinctUntilChanged()
                            .collect(viewModel::requestCoverLoads)
                    }

                    if (category != null) {
                        LaunchedEffect(resultsListState, state.results.size) {
                            snapshotFlow {
                                val last =
                                    resultsListState.layoutInfo.visibleItemsInfo
                                        .lastOrNull()
                                        ?.index ?: 0
                                last >= state.results.size - CATEGORY_PREFETCH
                            }.distinctUntilChanged()
                                .collect { nearEnd -> if (nearEnd) viewModel.loadMoreCategory() }
                        }
                    }
                    LazyColumn(
                        state = resultsListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(itemSpacing),
                        contentPadding = PaddingValues(vertical = itemSpacing),
                    ) {
                        if (state.isCached) {
                            item {
                                OfflineIndicator()
                            }
                        }
                        items(state.results, key = { it.result.topicId }) { uiModel ->
                            SearchResultCard(
                                result = uiModel.result,
                                isInLibrary = uiModel.isInLibrary,
                                onClick = { onTopicClick(uiModel.result.topicId) },
                                onCoverNeeded = viewModel::requestCoverLoad,
                            )
                        }
                    }
                }

                is SearchState.Error -> {
                    ErrorScreen(
                        message = state.message ?: stringResource(R.string.unknownError),
                        onRetry = { submit() },
                    )
                }
            }
        }
    }

    // Show filters modal if enabled
    if (showFilters) {
        FilterBottomSheet(
            filters = filters,
            onDismiss = { showFilters = false },
            onApply = { newFilters ->
                viewModel.updateFilters(newFilters)
            },
            itemSpacing = itemSpacing,
        )
    }
}

/**
 * Filter bottom sheet for RuTracker search.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterBottomSheet(
    filters: RutrackerSearchFilters,
    onDismiss: () -> Unit,
    onApply: (RutrackerSearchFilters) -> Unit,
    itemSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    var tempMinSeeders by remember { mutableIntStateOf(filters.minSeeders ?: 0) }
    var tempMinSizeMb by remember { mutableIntStateOf(filters.minSizeMb ?: 0) }
    var tempMaxSizeMb by remember { mutableIntStateOf(filters.maxSizeMb ?: 0) }
    // min > max would silently return nothing
    val sizeRangeInvalid = tempMinSizeMb > 0 && tempMaxSizeMb > 0 && tempMinSizeMb > tempMaxSizeMb

    JabookModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(16.dp),
        ) {
            Text(
                stringResource(R.string.filters_and_sort),
                style = MaterialTheme.typography.titleLarge,
            )

            Spacer(modifier = Modifier.height(itemSpacing))

            // Min Seeders
            OutlinedTextField(
                value = if (tempMinSeeders == 0) "" else tempMinSeeders.toString(),
                onValueChange = { tempMinSeeders = it.toIntOrNull() ?: 0 },
                label = { Text(stringResource(R.string.min_seeders)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Min Size
            OutlinedTextField(
                value = if (tempMinSizeMb == 0) "" else tempMinSizeMb.toString(),
                onValueChange = { tempMinSizeMb = it.toIntOrNull() ?: 0 },
                label = { Text(stringResource(R.string.min_size_mb)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Max Size
            OutlinedTextField(
                value = if (tempMaxSizeMb == 0) "" else tempMaxSizeMb.toString(),
                onValueChange = { tempMaxSizeMb = it.toIntOrNull() ?: 0 },
                label = { Text(stringResource(R.string.max_size_mb)) },
                isError = sizeRangeInvalid,
                supportingText =
                    if (sizeRangeInvalid) {
                        { Text(stringResource(R.string.sizeRangeInvalid)) }
                    } else {
                        null
                    },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Spacer(modifier = Modifier.height(itemSpacing))

            // Buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Reset button
                TextButton(
                    onClick = {
                        tempMinSeeders = 0
                        tempMinSizeMb = 0
                        tempMaxSizeMb = 0
                        onApply(RutrackerSearchFilters())
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.reset_filters))
                }

                // Apply button
                androidx.compose.material3.Button(
                    onClick = {
                        onApply(
                            RutrackerSearchFilters(
                                minSeeders = tempMinSeeders.takeIf { it > 0 },
                                minSizeMb = tempMinSizeMb.takeIf { it > 0 },
                                maxSizeMb = tempMaxSizeMb.takeIf { it > 0 },
                            ),
                        )
                        onDismiss()
                    },
                    enabled = !sizeRangeInvalid,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.apply_filters))
                }
            }

            Spacer(modifier = Modifier.height(itemSpacing))
        }
    }
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
private fun SearchResultCard(
    result: RutrackerSearchResult,
    isInLibrary: Boolean,
    onClick: () -> Unit,
    onCoverNeeded: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val windowSizeClass = LocalWindowSizeClass.current
    val isCompact = windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Compact

    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .snowy("rt_${result.topicId}", 12.dp)
                .clip(CardDefaults.shape) // keep the ripple inside the rounded card
                .clickable(onClickLabel = stringResource(R.string.open_book), role = Role.Button, onClick = onClick),
        elevation = CardDefaults.cardElevation(defaultElevation = SurfaceElevationTokens.Level2),
    ) {
        // Use adaptive padding and spacing
        val cardPadding = AdaptiveUtils.getCardPaddingOrDefault(windowSizeClass)
        val itemSpacing = AdaptiveUtils.getItemSpacingOrDefault(windowSizeClass)
        Row(
            modifier = Modifier.padding(cardPadding),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            if (result.coverUrl.isNullOrBlank()) {
                LaunchedEffect(result.topicId) {
                    onCoverNeeded(result.topicId)
                }
            }
            // Cover image - adaptive size based on screen size
            // Adaptive cover size: smaller on compact screens
            val coverWidth = if (isCompact) 60.dp else 80.dp
            val coverHeight = if (isCompact) 90.dp else 120.dp
            result.coverUrl?.takeIf { it.isNotBlank() }?.let { coverUrl ->
                val normalizedCoverUrl =
                    (CoverWaterfallPolicy.resolveOnlineUrl(coverUrl)?.data as? String)
                        ?: coverUrl

                RemoteImage(
                    src = normalizedCoverUrl,
                    contentDescription = result.title,
                    modifier =
                        Modifier
                            .width(coverWidth)
                            .height(coverHeight),
                    contentScale = ContentScale.Crop,
                    cornerRadius = 8f,
                )
            } ?: Box(
                modifier =
                    Modifier
                        .width(coverWidth)
                        .height(coverHeight)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Book,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Content
            val titleParts =
                androidx.compose.runtime.remember(result.title, result.author) {
                    com.jabook.app.jabook.compose.domain.model.RutrackerTitleParts
                        .parse(result.title, knownAuthor = result.author)
                }
            Column(
                modifier = Modifier.weight(1f),
            ) {
                // Title
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        titleParts.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    if (isInLibrary) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.in_library),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(20.dp).height(20.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Author: the title's own author beats the uploader/author column
                Text(
                    titleParts.author ?: result.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Narrator · year · bitrate from the [..] block
                if (titleParts.details.isNotEmpty()) {
                    Text(
                        titleParts.details.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Text(
                    result.category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Stats row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Size and when the release appeared on RuTracker (the title's year is the book's own)
                    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                    val added =
                        com.jabook.app.jabook.compose.core.util.UiFormatters
                            .formatDate(result.registeredAtEpochSec, locale)
                    Text(
                        UiFormatters.localizeSizeText(result.size, LocalContext.current.resources).let { size ->
                            if (added != null) "$size · ${stringResource(R.string.addedToRutracker, added)}" else size
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    Spacer(modifier = Modifier.width(16.dp))

                    // Seeders/Leechers
                    SeedersIndicator(
                        seeders = result.seeders,
                        leechers = result.leechers,
                    )
                }
            }
        }
    }
}

@Composable
private fun SeedersIndicator(
    seeders: Int,
    leechers: Int,
    modifier: Modifier = Modifier,
) {
    val seedersColor =
        when {
            seeders >= 20 -> MaterialTheme.colorScheme.tertiary
            seeders >= 5 -> MaterialTheme.colorScheme.primary
            seeders >= 1 -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.error
        }
    Row(modifier = modifier) {
        Text(
            text = "↑ $seeders",
            style = MaterialTheme.typography.bodySmall,
            color = seedersColor,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "↓ $leechers",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OfflineIndicator(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .padding(8.dp)
                    .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier =
                    Modifier
                        .width(16.dp)
                        .height(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.results_from_cache),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** Start loading the next category page this many items before the end. */
private const val CATEGORY_PREFETCH = 15

/**
 * A RuTracker subforum name shortened for titles and chips: the part before the first comma
 * ("Российская фантастика, фэнтези, мистика, ужасы, фанфики" -> "Российская фантастика").
 */
internal fun shortCategoryName(category: String): String = category.substringBefore(',').trim().ifEmpty { category }
