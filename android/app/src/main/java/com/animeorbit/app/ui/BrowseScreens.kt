package com.animeorbit.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.FollowedAnime
import com.animeorbit.app.data.LibraryData
import com.animeorbit.app.data.STATUSES
import com.animeorbit.app.site.AnimeCard
import com.animeorbit.app.site.BrowseFilters
import com.animeorbit.app.site.BrowseOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/** The week as last loaded, and when; reloaded after six hours or from the refresh button. */
private var cachedSchedule: Pair<Long, List<List<AnimeCard>>>? = null
private const val SCHEDULE_MAX_AGE_MS = 6 * 60 * 60 * 1000L
private val DAY_NAMES = listOf("الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت")

// ---------------------------------------------------------------- Schedule

@Composable
fun ScheduleScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
    // Today first, then the rest of the week in order.
    val order = remember(today) { (0..6).map { (today + it) % 7 } }
    var refreshes by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Text(uiText("Schedule"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { cachedSchedule = null; refreshes++ }) { Icon(Icons.Filled.Refresh, uiText("Refresh")) }
        }
        Loader(key = "schedule-$refreshes", load = {
            cachedSchedule?.takeIf { System.currentTimeMillis() - it.first < SCHEDULE_MAX_AGE_MS }?.second
                ?: app.pages.schedule().also { cachedSchedule = System.currentTimeMillis() to it }
        },
            placeholder = { PosterGridPlaceholder() }) { week, _ ->
            val pager = rememberPagerState(initialPage = app.ui.scheduleDay.coerceIn(0, 6).takeIf { app.ui.scheduleDay >= 0 } ?: 0) { 7 }
            val scope = rememberCoroutineScope()
            LaunchedEffect(pager.currentPage) { app.ui.scheduleDay = pager.currentPage }
            Column {
                PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 12.dp) {
                    order.forEachIndexed { position, day ->
                        Tab(selected = pager.currentPage == position, onClick = { scope.launch { pager.animateScrollToPage(position) } },
                            text = { Text(if (day == today) "اليوم" else DAY_NAMES[day]) })
                    }
                }
                // Swipe between days; at the last day the swipe continues to the next tab.
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { position ->
                    val cards = week[order[position]]
                    if (cards.isEmpty()) EmptyState(Icons.Filled.SearchOff, "Nothing on this day", "WitAnime lists no anime for ${DAY_NAMES[order[position]]}.")
                    else CardGrid(cards, followed = library.follows.keys, navigator = navigator)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Browse (anime list, movie list, search)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(app: OrbitApp, navigator: Navigator) {
    val memory = app.ui
    val library by rememberLibrary(app) { it }
    var query by remember { mutableStateOf(memory.filters.search) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    suspend fun loadNext() {
        if (loading || memory.endReached) return
        loading = true
        val filters = memory.filters
        runCatching { app.pages.browse(filters, memory.page + 1) }
            .onSuccess { cards ->
                if (filters != memory.filters) return@onSuccess // filters changed meanwhile
                val fresh = cards.filter { c -> memory.results.none { it.slug == c.slug && it.isMovie == c.isMovie } }
                memory.results.addAll(fresh)
                memory.page += 1
                memory.endReached = cards.isEmpty() || fresh.isEmpty()
                memory.loadedFor = filters
                error = null
            }
            .onFailure { error = it.message }
        loading = false
    }

    fun apply(filters: BrowseFilters) {
        memory.filters = filters
        memory.results.clear(); memory.page = 0; memory.endReached = false; memory.loadedFor = null
        scope.launch { grid.scrollToItem(0); loadNext() }
    }

    // Search text waits for typing to pause; the list (and scroll position) survives leaving the tab.
    LaunchedEffect(query) {
        if (query == memory.filters.search) return@LaunchedEffect
        delay(450)
        apply(memory.filters.copy(search = query))
    }
    // First visit, or the list was reset from elsewhere (e.g. Home's "See all").
    LaunchedEffect(memory.loadedFor, memory.results.size) { if (memory.loadedFor == null && memory.results.isEmpty()) loadNext() }
    // Load the next page when the end of the grid comes into view.
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= grid.layoutInfo.totalItemsCount - 6) loadNext() }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(if (memory.filters.movies) "Search movies" else "Search anime") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.weight(1f)
            )
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf(false to "أنمي", true to "أفلام").forEachIndexed { index, (movies, label) ->
                SegmentedButton(selected = memory.filters.movies == movies, onClick = {
                    if (memory.filters.movies != movies) apply(BrowseFilters(movies = movies, search = query, sort = memory.filters.sort))
                }, shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
            }
        }
        FilterBar(memory.filters) { apply(it.copy(search = query)) }
        Box(Modifier.fillMaxSize()) {
            when {
                memory.results.isEmpty() && loading -> PosterGridPlaceholder()
                memory.results.isEmpty() && error != null -> EmptyState(Icons.Filled.SearchOff, "Could not reach WitAnime", error.orEmpty()) {
                    Button(onClick = { scope.launch { loadNext() } }) { Text(uiText("Retry")) }
                }
                memory.results.isEmpty() && memory.endReached -> EmptyState(Icons.Filled.SearchOff, "No results", "Try other words or fewer filters.")
                else -> LazyVerticalGrid(
                    state = grid,
                    columns = GridCells.Adaptive(110.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(memory.results, key = { (if (it.isMovie) "m-" else "a-") + it.slug }) { card ->
                        PosterCard(card.title, card.poster, subtitle = if (card.isMovie) "فيلم" else null,
                            badge = if (card.slug in library.follows) "✓" else card.badge?.takeIf { it.length <= 8 }) {
                            navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
                        }
                    }
                    if (loading) item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                    }
                }
            }
        }
    }

}

/**
 * One scrollable row of small filter pills. Each opens a short menu (Genres
 * opens a compact sheet); a pill shows its value once set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterBar(filters: BrowseFilters, onChange: (BrowseFilters) -> Unit) {
    var genres by remember { mutableStateOf(false) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp)) {
        if (filters.activeCount > 0) item {
            FilterChip(selected = false, onClick = { onChange(BrowseFilters(movies = filters.movies, search = filters.search)) },
                label = { Text(uiText("Clear")) }, leadingIcon = { Icon(Icons.Filled.Clear, null, Modifier.size(16.dp)) })
        }
        item { MenuPill("Sort", BrowseOptions.sorts[filters.sort]?.takeIf { filters.sort != "A-Z" }, BrowseOptions.sorts) { onChange(filters.copy(sort = it ?: "A-Z")) } }
        item {
            FilterChip(selected = filters.genres.isNotEmpty(), onClick = { genres = true },
                label = {
                    Text(if (filters.genres.isEmpty()) "Genres"
                        else filters.genres.take(2).joinToString("، ") { BrowseOptions.genres[it] ?: it } +
                            (if (filters.genres.size > 2) " +${filters.genres.size - 2}" else ""))
                },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) })
        }
        val years = if (filters.movies) BrowseOptions.movieYears else BrowseOptions.animeYears
        item { MenuPill("Year", filters.year, years.associateWith { it }) { onChange(filters.copy(year = it)) } }
        if (!filters.movies) {
            item { MenuPill("Status", filters.status?.let { BrowseOptions.statuses[it] }, BrowseOptions.statuses) { onChange(filters.copy(status = it)) } }
            item { MenuPill("Type", filters.type, BrowseOptions.types.associateWith { it }) { onChange(filters.copy(type = it)) } }
            item { MenuPill("Season", filters.season?.let { BrowseOptions.seasons[it] }, BrowseOptions.seasons) { onChange(filters.copy(season = it)) } }
        }
        item { MenuPill("Country", filters.country?.let { BrowseOptions.countries[it] }, BrowseOptions.countries) { onChange(filters.copy(country = it)) } }
        item { MenuPill("Version", filters.version?.let { BrowseOptions.versions[it] }, BrowseOptions.versions) { onChange(filters.copy(version = it)) } }
        if (!filters.movies) item { MenuPill("Source", filters.source, BrowseOptions.sources.associateWith { it }) { onChange(filters.copy(source = it)) } }
    }
    if (genres) {
        ModalBottomSheet(onDismissRequest = { genres = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            GenreSheet(filters.genres) { picked -> onChange(filters.copy(genres = picked)); genres = false }
        }
    }
}

/** A pill that opens a menu of [options] (value to label); "Any" clears it. */
@Composable
private fun MenuPill(name: String, selectedLabel: String?, options: Map<String, String>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = selectedLabel != null, onClick = { open = true },
            label = { Text(selectedLabel ?: name) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) })
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 380.dp)) {
            androidx.compose.material3.DropdownMenuItem(text = { Text(uiText("Any"), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { open = false; onPick(null) })
            options.forEach { (value, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Text(label, fontWeight = if (label == selectedLabel) FontWeight.Bold else FontWeight.Normal,
                            color = if (label == selectedLabel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    },
                    onClick = { open = false; onPick(value) })
            }
        }
    }
}

/** Genres as compact chips with a find box. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenreSheet(initial: Set<String>, onApply: (Set<String>) -> Unit) {
    var picked by remember { mutableStateOf(initial) }
    var find by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("Genres"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { picked = emptySet() }) { Text(uiText("Clear")) }
            Button(onClick = { onApply(picked) }) { Text(if (picked.isEmpty()) "Done" else "Show (${picked.size})") }
        }
        OutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, placeholder = { Text(uiText("Find a genre")) },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        val shown = BrowseOptions.genres.filter { (value, label) ->
            find.isBlank() || label.contains(find.trim(), true) || value.contains(find.trim(), true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            shown.forEach { (value, label) ->
                FilterChip(selected = value in picked, onClick = { picked = if (value in picked) picked - value else picked + value },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) })
            }
        }
    }
}

@Composable
private fun CardGrid(cards: List<AnimeCard>, followed: Set<String>, navigator: Navigator) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(cards, key = { (if (it.isMovie) "m-" else "a-") + it.slug }) { card ->
            PosterCard(card.title, card.poster, subtitle = if (card.isMovie) "فيلم" else null,
                badge = if (card.slug in followed) "✓" else card.badge?.takeIf { it.length <= 8 }) {
                navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
            }
        }
    }
}

// ---------------------------------------------------------------- Library

@Composable
fun LibraryScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val filter = app.ui.libraryFilter
    var query by rememberSaveable { mutableStateOf("") }
    var favoriteOnly by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf("Unwatched") }
    var history by remember { mutableStateOf(false) }
    val items by remember(library, filter, query, favoriteOnly, sort) {
        derivedStateOf {
            library.follows.values.filter { f -> (filter == "All" || f.status == filter) && (!favoriteOnly || f.favorite) &&
                    (query.isBlank() || f.title.contains(query, true) || f.tags.any { it.contains(query, true) }) }
                .sortedWith(when (sort) {
                    "Title" -> compareBy<FollowedAnime> { it.title.lowercase() }
                    "Rating" -> compareByDescending<FollowedAnime> { it.rating }.thenBy { it.title }
                    "Recent" -> compareByDescending<FollowedAnime> { f -> library.progress.values.filter { it.slug == f.slug }.maxOfOrNull { it.updatedAt } ?: f.addedAt }
                    else -> compareByDescending<FollowedAnime> { f -> f.knownEpisodes.count { it !in library.watched[f.slug].orEmpty() } }.thenBy { it.title }
                })
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("Library"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { navigator.open(Route.Settings) }) { Icon(Icons.Filled.Settings, "Settings") }
        }
        OutlinedTextField(query, { query = it }, placeholder = { Text(tr(app, "Search titles or tags", "ابحث بالعناوين أو الوسوم")) },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(favoriteOnly, { favoriteOnly = !favoriteOnly }, { Text(tr(app, "Favorites", "المفضلة")) })
            TextButton(onClick = { history = true }) { Text(tr(app, "Watch history", "سجل المشاهدة")) }
        }
        ChoiceRow(listOf("Unwatched", "Title", "Rating", "Recent"), sort, { it }) { sort = it }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All") + STATUSES) { status ->
                val count = if (status == "All") library.follows.size else library.follows.values.count { it.status == status }
                FilterChip(selected = filter == status, onClick = { app.ui.libraryFilter = status }, label = { Text(uiText(status) + " · $count") })
            }
        }
        if (items.isEmpty()) {
            EmptyState(Icons.Filled.Bookmarks,
                if (library.follows.isEmpty()) "Your library is empty" else "Nothing in $filter",
                if (library.follows.isEmpty()) "Open an anime and tap Follow to add it here." else "Change an anime's status from its page.")
        } else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.slug }) { f -> LibraryCard(f, library) { navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster)) } }
        }
    }
    if (history) androidx.compose.material3.AlertDialog(onDismissRequest = { history = false }, title = { Text(tr(app, "Recent viewing history", "سجل المشاهدة الأخير")) }, text = {
        LazyColumn(Modifier.heightIn(max = 400.dp)) {
            items(library.progress.values.sortedByDescending { it.updatedAt }, key = { it.key }) { entry ->
                TextButton(onClick = { history = false; navigator.open(Route.Player(entry.ref, entry.title, entry.poster)) }) {
                    Text(entry.title + (if (entry.number > 0) " · E${entry.number}" else "") + "\n" +
                        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(entry.updatedAt)))
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { history = false }) { Text(tr(app, "Done", "تم")) } })
}

/** Watching shows progress, Dropped / On hold where you stopped, Completed and Planning stay plain. */
@Composable
private fun LibraryCard(f: FollowedAnime, library: LibraryData, onClick: () -> Unit) {
    val watched = library.watched[f.slug].orEmpty()
    val total = f.knownEpisodes.size
    val seen = f.knownEpisodes.count { it in watched }
    val next = f.knownEpisodes.firstOrNull { it > (watched.maxOrNull() ?: 0) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(f.poster, f.title, contentScale = ContentScale.Crop,
            modifier = Modifier.width(64.dp).height(92.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(f.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            val rating = if (f.rating > 0) " · ★ ${f.rating}" else ""
            when (f.status) {
                "Watching", "Rewatching" -> {
                    if (total > 0) {
                        OrbitProgress(seen / total.toFloat(), Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        Text("$seen / $total watched" + (next?.let { " · next E$it" } ?: " · up to date") + rating,
                            style = MaterialTheme.typography.bodySmall, color = muted)
                    } else Text(f.status + rating, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                "Dropped", "On hold" -> {
                    val at = f.stoppedAt ?: watched.maxOrNull() ?: 0
                    val verb = if (f.status == "Dropped") "Dropped" else "Paused"
                    Text((if (at > 0) "$verb at episode $at" + (if (total > 0) " of $total" else "") else "$verb before starting") + rating,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (f.status == "Dropped") MaterialTheme.colorScheme.error else muted)
                }
                "Completed" -> Text("Completed" + (if (total > 0) " · $total episodes" else "") + rating,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                else -> Text("Planning" + (if (total > 0) " · $total episodes" else "") + rating, style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
}

// ---------------------------------------------------------------- Search (from Home: anime and movies together)

@Composable
fun SearchScreen(app: OrbitApp, navigator: Navigator) {
    val memory = app.ui
    val library by rememberLibrary(app) { it }
    var query by remember { mutableStateOf(memory.searchQuery) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }

    LaunchedEffect(Unit) { if (memory.searchResults == null) focus.requestFocus() }
    // Suggestions from the saved catalogue appear as you type, before the site answers.
    var catalogueReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { com.animeorbit.app.site.Catalogue.load(app, app.pages) }; catalogueReady = true }
    val suggestions = remember(query, catalogueReady) {
        if (query.trim() == memory.searchedFor && memory.searchResults != null) emptyList() else com.animeorbit.app.site.Catalogue.suggest(query)
    }
    LaunchedEffect(query) {
        memory.searchQuery = query
        val q = query.trim()
        if (q.length < 2) { if (q.isEmpty()) memory.searchResults = null; return@LaunchedEffect }
        if (q == memory.searchedFor && memory.searchResults != null) return@LaunchedEffect
        delay(400)
        loading = true
        runCatching { app.pages.search(q) }
            .onSuccess { memory.searchResults = it; memory.searchedFor = q; error = null }
            .onFailure { error = it.message }
        loading = false
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navigator.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(uiText("Search anime and movies")) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.weight(1f).focusRequester(focus)
            )
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        // Quick matches as one row of chips; the poster panels below stay visible.
        if (suggestions.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)
        ) {
            items(suggestions.size) { i ->
                val entry = suggestions[i]
                androidx.compose.material3.SuggestionChip(
                    onClick = { navigator.open(Route.Anime(entry.slug, entry.isMovie, entry.title)) },
                    label = { Text(entry.title + if (entry.isMovie) " · فيلم" else "", maxLines = 1) }
                )
            }
        }
        val results = memory.searchResults
        when {
            error != null -> EmptyState(Icons.Filled.SearchOff, "Search failed", error.orEmpty())
            results == null -> EmptyState(Icons.Filled.Search, "Search WitAnime", "Type a title in English or Japanese romaji, at least two letters.")
            results.isEmpty() && !loading -> EmptyState(Icons.Filled.SearchOff, "No results", "Try a shorter or different title.")
            else -> CardGrid(results, followed = library.follows.keys, navigator = navigator)
        }
    }
}
