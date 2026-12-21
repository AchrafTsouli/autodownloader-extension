package com.animeorbit.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.animeorbit.app.data.STATUSES
import com.animeorbit.app.site.AnimeCard
import com.animeorbit.app.site.BrowseFilters
import com.animeorbit.app.site.EpisodeCard
import com.animeorbit.desktop.OrbitDesktop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CELL = 168

@Composable
private fun PosterGrid(content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CELL.dp),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 72.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize(),
        content = content
    )
}

private fun LazyGridScope.header(text: String, trailing: @Composable (() -> Unit)? = null) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
    }
}

private fun LazyGridScope.animeCards(cards: List<AnimeCard>, navigator: Navigator) {
    items(cards, key = { "a:" + it.slug + it.isMovie }) { card ->
        PosterCard(card.title, card.poster, badge = card.badge ?: if (card.isMovie) "Movie" else null) {
            navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
        }
    }
}

private fun LazyGridScope.episodeCards(cards: List<EpisodeCard>, navigator: Navigator, watched: (EpisodeCard) -> Boolean) {
    items(cards, key = { "e:" + it.slug + it.number }) { card ->
        PosterCard(card.title, card.poster, subtitle = "Episode ${card.number}", badge = if (watched(card)) "✓ Watched" else null) {
            navigator.open(Route.Player(card.ref, card.title, card.poster))
        }
    }
}

/** The site's newest episodes, 12 per page, as on its home page. */
@Composable
fun LatestScreen(app: OrbitDesktop, navigator: Navigator) {
    val episodes = remember { mutableStateListOf<EpisodeCard>() }
    var page by remember { mutableIntStateOf(0) }
    var hasOlder by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val watched by rememberLibrary(app.library) { it.watched }
    val scope = rememberCoroutineScope()
    fun more() {
        if (loading || !hasOlder) return
        loading = true; error = null
        scope.launch {
            runCatching { app.pages.newEpisodes(page + 1) }
                .onSuccess { result -> page = result.page.coerceAtLeast(page + 1); hasOlder = result.hasOlder; episodes.addAll(result.episodes.filter { e -> episodes.none { it.slug == e.slug && it.number == e.number } }) }
                .onFailure { error = it.message ?: it.toString() }
            loading = false
        }
    }
    LaunchedEffect(Unit) { if (episodes.isEmpty()) more() }
    PosterGrid {
        header("Latest episodes")
        episodeCards(episodes, navigator) { it.number in watched[it.slug].orEmpty() }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator()
                    error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Could not load: $error", color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { more() }) { Text("Retry") }
                    }
                    hasOlder -> OutlinedButton(onClick = { more() }) { Text("Load older episodes") }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(app: OrbitDesktop, navigator: Navigator, memory: UiMemory) {
    var query by remember { mutableStateOf(memory.searchQuery) }
    var suggestions by remember { mutableStateOf<List<AnimeCard>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The site's own suggestions while typing (also matches English titles).
    LaunchedEffect(query) {
        memory.searchQuery = query
        if (query.trim().length < 2) { suggestions = emptyList(); return@LaunchedEffect }
        delay(300)
        suggestions = runCatching { app.pages.suggest(query.trim()) }.getOrDefault(emptyList())
    }
    fun search() {
        val text = query.trim()
        if (text.length < 2) return
        searching = true; error = null
        scope.launch {
            runCatching { app.pages.search(text) }.onSuccess { memory.searchResults = it }.onFailure { error = it.message }
            searching = false
        }
    }
    val results = memory.searchResults
    PosterGrid {
        item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedTextField(
                query, { query = it }, singleLine = true,
                placeholder = { Text("Search anime and movies (English or romaji), Enter for all results") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = ""; memory.searchResults = null }) { Icon(Icons.Filled.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth().widthIn(max = 900.dp).focusRequester(focus)
                    .onEnter { search() }
            )
        }
        if (searching) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        error?.let { item(span = { GridItemSpan(maxLineSpan) }) { Text("Search failed: $it", color = MaterialTheme.colorScheme.error) } }
        if (results != null && !searching) {
            header("Results for \"${memory.searchQuery}\"")
            if (results.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.size(300.dp)) { EmptyState(Icons.Filled.SearchOff, "No results", "Try a shorter or different title.") } }
            animeCards(results, navigator)
        } else if (suggestions.isNotEmpty()) {
            header("Suggestions")
            animeCards(suggestions, navigator)
        }
    }
}

/** Every movie on the site (the site's /movies list and its sort orders). */
@Composable
fun MoviesScreen(app: OrbitDesktop, navigator: Navigator) {
    PagedCards(app, navigator, "Movies", BrowseFilters(movies = true, sort = "Most Viewed"), sorts = listOf("Most Viewed" to "Most viewed", "Top Rated" to "Top rated", "A-Z" to "A → Z", "Z-A" to "Z → A"))
}

@Composable
private fun PagedCards(app: OrbitDesktop, navigator: Navigator, title: String, initial: BrowseFilters, sorts: List<Pair<String, String>>) {
    var filters by remember { mutableStateOf(initial) }
    val cards = remember { mutableStateListOf<AnimeCard>() }
    var page by remember { mutableIntStateOf(0) }
    var end by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun more() {
        if (loading || end) return
        loading = true; error = null
        val asked = filters
        scope.launch {
            runCatching { app.pages.browse(asked, page + 1) }
                .onSuccess { found -> if (asked == filters) { page++; if (found.isEmpty()) end = true; cards.addAll(found.filter { c -> cards.none { it.slug == c.slug } }) } }
                .onFailure { error = it.message ?: it.toString() }
            loading = false
        }
    }
    LaunchedEffect(filters) { cards.clear(); page = 0; end = false; loading = false; more() }
    PosterGrid {
        header(title) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sorts.forEach { (value, label) -> FilterChip(filters.sort == value, { filters = filters.copy(sort = value) }, { Text(label) }) }
            }
        }
        animeCards(cards, navigator)
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator()
                    error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Could not load: $error", color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { more() }) { Text("Retry") }
                    }
                    !end -> OutlinedButton(onClick = { more() }) { Text("Load more") }
                }
            }
        }
    }
}

private val DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

@Composable
fun ScheduleScreen(app: OrbitDesktop, navigator: Navigator, memory: UiMemory) {
    Loader(Unit, { app.pages.schedule() }) { week, _ ->
        val today = java.time.LocalDate.now().dayOfWeek.value % 7
        val day = memory.scheduleDay.takeIf { it in 0..6 } ?: today
        PosterGrid {
            header("Schedule")
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DAYS.forEachIndexed { index, name ->
                        FilterChip(day == index, { memory.scheduleDay = index }, { Text(if (index == today) "$name (today)" else name) })
                    }
                }
            }
            animeCards(week.getOrElse(day) { emptyList() }, navigator)
        }
    }
}

@Composable
fun LibraryScreen(app: OrbitDesktop, navigator: Navigator, memory: UiMemory) {
    val data by rememberLibrary(app.library) { it }
    val filter = memory.libraryFilter
    val follows = data.follows.values.filter { filter == "All" || it.status == filter }.sortedBy { it.title.lowercase() }
    PosterGrid {
        header("My library")
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("All") + STATUSES).forEach { status ->
                    val count = if (status == "All") data.follows.size else data.follows.values.count { it.status == status }
                    FilterChip(filter == status, { memory.libraryFilter = status }, { Text("$status ($count)") })
                }
            }
        }
        if (follows.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().size(320.dp)) {
                EmptyState(Icons.Filled.Collections, "Nothing here yet", "Open an anime and click Follow, or import your phone's backup in Settings.")
            }
        }
        items(follows, key = { it.slug }) { item ->
            val seen = data.watched[item.slug].orEmpty().size
            val subtitle = when {
                item.isMovie -> "Movie"
                item.knownEpisodes.isNotEmpty() -> "$seen / ${item.knownEpisodes.size} watched"
                else -> null
            }
            PosterCard(item.title, item.poster, subtitle = subtitle, badge = if (item.favorite) "★" else null) {
                navigator.open(Route.Anime(item.slug, item.isMovie, item.title, item.poster))
            }
        }
    }
}

/** Everything started recently, newest first. */
@Composable
fun HistoryScreen(app: OrbitDesktop, navigator: Navigator) {
    val history by rememberLibrary(app.library) { data -> data.progress.values.sortedByDescending { it.updatedAt } }
    PosterGrid {
        header("History")
        if (history.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().size(320.dp)) { EmptyState(Icons.Filled.History, "No history yet", "Episodes you watch show up here.") }
        }
        items(history, key = { it.key }) { entry ->
            PosterCard(entry.title, entry.poster, subtitle = if (entry.number > 0) "Episode ${entry.number}" else "Movie", progress = entry.fraction) {
                navigator.open(Route.Player(entry.ref, entry.title, entry.poster))
            }
        }
    }
}

/** Enter in a single-line field (desktop keyboards have no IME action key). */
private fun Modifier.onEnter(action: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) { action(); true } else false
}
