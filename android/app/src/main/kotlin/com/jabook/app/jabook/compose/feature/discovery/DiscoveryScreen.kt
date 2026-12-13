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

package com.jabook.app.jabook.compose.feature.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jabook.app.jabook.R
import com.jabook.app.jabook.compose.core.theme.SurfaceElevationTokens
import com.jabook.app.jabook.compose.core.util.AdaptiveUtils
import com.jabook.app.jabook.compose.core.util.ContrastPolicy
import com.jabook.app.jabook.compose.core.util.LocalWindowSizeClass
import com.jabook.app.jabook.compose.domain.model.Book
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import java.time.LocalTime

@Immutable
public data class DiscoveryUiState(
    val continueListening: ImmutableList<Book> = persistentListOf(),
    val trending: ImmutableList<Book> = persistentListOf(),
    val personalized: ImmutableList<Book> = persistentListOf(),
    val genres: ImmutableList<DiscoveryGenre> = persistentListOf(),
)

public enum class ListeningMood(
    // Vector icons, not emoji: emoji glyphs differ per OEM font and ignore the theme.
    public val icon: ImageVector,
    @param:androidx.annotation.StringRes public val labelRes: Int,
) {
    WALKING(Icons.AutoMirrored.Filled.DirectionsWalk, R.string.moodWalking),
    DRIVING(Icons.Filled.DirectionsCar, R.string.moodDriving),
    SLEEPING(Icons.Filled.Bedtime, R.string.moodSleeping),
    WORKOUT(Icons.Filled.FitnessCenter, R.string.moodWorkout),
    RELAXING(Icons.Filled.LocalCafe, R.string.moodRelaxing),
    WORKING(Icons.Filled.Work, R.string.moodWorking),
}

@Immutable
public data class DiscoveryGenre(
    val id: String,
    val title: String,
    val color: Color,
    val coverHints: ImmutableList<String> = persistentListOf(),
)

@Composable
public fun DiscoveryScreen(
    uiState: DiscoveryUiState,
    selectedMood: ListeningMood,
    onMoodChange: (ListeningMood) -> Unit,
    onBookClick: (Book) -> Unit,
    onGenreClick: (DiscoveryGenre) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier =
            modifier.then(
                run {
                    val wsc = LocalWindowSizeClass.current
                    val maxW = wsc?.let { AdaptiveUtils.getMaxContentWidth(it) }
                    if (maxW != null) Modifier.widthIn(max = maxW) else Modifier
                },
            ),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        item {
            GreetingHeader()
        }
        item {
            ListeningMoodChips(
                selectedMood = selectedMood,
                onMoodChange = onMoodChange,
            )
        }
        item {
            DiscoveryShelf(
                title = stringResource(R.string.continueListening),
                books = uiState.continueListening,
                onBookClick = onBookClick,
            )
        }
        item {
            DiscoveryShelf(
                title = stringResource(R.string.discoveryTrending),
                books = uiState.trending,
                onBookClick = onBookClick,
                useCarousel = true,
            )
        }
        item {
            DiscoveryShelf(
                title = stringResource(R.string.discoveryForYou),
                books = uiState.personalized,
                onBookClick = onBookClick,
            )
        }
        if (uiState.genres.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.discoveryGenres),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(uiState.genres, key = { it.id }, contentType = { "genre_tile" }) { genre ->
                GenreTile(
                    genre = genre,
                    modifier =
                        Modifier
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .fillMaxWidth(),
                    onClick = { onGenreClick(genre) },
                )
            }
        }
    }
}

@Composable
private fun ListeningMoodChips(
    selectedMood: ListeningMood,
    onMoodChange: (ListeningMood) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    ) {
        items(ListeningMood.entries, key = { it.name }, contentType = { "mood_chip" }) { mood ->
            FilterChip(
                selected = selectedMood == mood,
                onClick = { onMoodChange(mood) },
                label = { Text(stringResource(mood.labelRes)) },
                // Decorative: the label already names the mood.
                leadingIcon = { Icon(mood.icon, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
                colors =
                    FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
            )
        }
    }
}

@Composable
private fun GreetingHeader() {
    val greeting =
        when (LocalTime.now().hour) {
            in 5..11 -> stringResource(R.string.greetingMorning)
            in 12..17 -> stringResource(R.string.greetingAfternoon)
            in 18..22 -> stringResource(R.string.greetingEvening)
            else -> stringResource(R.string.greetingNight)
        }
    Text(
        text = greeting,
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoveryShelf(
    title: String,
    books: List<Book>,
    onBookClick: (Book) -> Unit,
    useCarousel: Boolean = false,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        modifier =
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { heading() },
    )
    if (useCarousel) {
        HorizontalMultiBrowseCarousel(
            state = rememberCarouselState(itemCount = { books.size }),
            preferredItemWidth = 148.dp,
            itemSpacing = 10.dp,
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) { index ->
            val book = books[index]
            DiscoveryBookCard(
                book = book,
                onClick = { onBookClick(book) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            items(books, key = { it.id }, contentType = { "discovery_book" }) { book ->
                DiscoveryBookCard(
                    book = book,
                    onClick = { onBookClick(book) },
                    modifier = Modifier.width(148.dp),
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
}

@Composable
private fun DiscoveryBookCard(
    book: Book,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.open_book_details), onClick = onClick),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = book.title.take(1).ifBlank { "?" },
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = book.author,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GenreTile(
    genre: DiscoveryGenre,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            modifier
                .heightIn(min = 84.dp)
                .background(genre.color, RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.browse_genre), onClick = onClick),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = genre.title,
                style = MaterialTheme.typography.titleMedium,
                color = ContrastPolicy.preferredOnColor(genre.color),
                fontWeight = FontWeight.Medium,
            )
        }
        GenreTiltedCovers(
            hints = genre.coverHints,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun GenreTiltedCovers(
    hints: List<String>,
    modifier: Modifier = Modifier,
) {
    val cards = if (hints.isNotEmpty()) hints.take(2) else listOf("A", "B")
    Box(modifier = modifier) {
        cards.forEachIndexed { index, hint ->
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = (22 * index).dp, bottom = 4.dp)
                        .width(46.dp)
                        .height(62.dp)
                        .shadow(SurfaceElevationTokens.Level2, RoundedCornerShape(6.dp))
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.92f))
                        .rotate(15f - index * 8f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = hint.take(1).ifBlank { "?" },
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.Black,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { hideFromAccessibility() },
                )
            }
        }
    }
}
