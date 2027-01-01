package com.animeorbit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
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

private var scheduleRefreshDone = 0
private val DAY_NAMES_AR = listOf("أحد", "إثنين", "ثلاثاء", "أربعاء", "خميس", "جمعة", "سبت")
private val DAY_NAMES_EN = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

// ---------------------------------------------------------------- Schedule (Celestial Timeline)

@Composable
fun ScheduleScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
    val order = remember(today) { (0..6).map { (today + it) % 7 } }
    val refreshes = app.ui.scheduleRefresh
    val isAr = LocalOrbitLanguage.current == "ar"
    val dayLabels = if (isAr) DAY_NAMES_AR else DAY_NAMES_EN

    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(220.dp), intensity = 0.24f)
        Column(Modifier.fillMaxSize()) {
            Loader(key = "schedule-$refreshes", load = {
                val force = refreshes > scheduleRefreshDone
                scheduleRefreshDone = refreshes
                SiteLists.schedule(app, force)
            }, placeholder = { PosterGridPlaceholder() }) { week, _ ->
                val pager = rememberPagerState(initialPage = app.ui.scheduleDay.coerceIn(0, 6).takeIf { app.ui.scheduleDay >= 0 } ?: 0) { 7 }
                val scope = rememberCoroutineScope()
                LaunchedEffect(pager.currentPage) { app.ui.scheduleDay = pager.currentPage }
                Column(Modifier.fillMaxSize()) {
                    // 7-Day Glowing Orbital Day Ribbon
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        order.forEachIndexed { position, day ->
                            val selected = pager.currentPage == position
                            val count = week[day].size
                            val hasFollowed = week[day].any { it.slug in library.follows }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) Brush.verticalGradient(listOf(Celestial.Violet, Celestial.Violet.copy(alpha = 0.72f)))
                                        else Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainer))
                                    )
                                    .border(1.dp, if (selected) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(16.dp))
                                    .clickable { scope.launch { pager.animateScrollToPage(position) } }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    if (day == today) (if (isAr) "اليوم" else "Now") else dayLabels[day],
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (selected) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.72f),
                                    maxLines = 1
                                )
                                Box(
                                    Modifier.size(6.dp).clip(CircleShape).background(
                                        when {
                                            selected -> Celestial.OnViolet
                                            hasFollowed -> Celestial.Aurora
                                            count > 0 -> Celestial.Ink.copy(alpha = 0.25f)
                                            else -> Color.Transparent
                                        }
                                    )
                                )
                            }
                        }
                    }

                    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { position ->
                        val cards = week[order[position]]
                        if (cards.isEmpty()) EmptyState(Icons.Filled.SearchOff, uiText("Nothing on this day"), "WitAnime lists no anime for ${dayLabels[order[position]]}.")
                        else LazyColumn(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(cards, key = { (if (it.isMovie) "m-" else "a-") + it.slug }) { card ->
                                val followed = card.slug in library.follows
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .celestialCard(
                                            RoundedCornerShape(18.dp),
                                            borderColor = if (followed) Celestial.Violet.copy(alpha = 0.55f) else Celestial.CardBorder
                                        )
                                        .clickable { navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster)) }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    AsyncImage(card.poster, card.title, contentScale = ContentScale.Crop,
                                        modifier = Modifier.width(58.dp).height(80.dp).clip(RoundedCornerShape(12.dp)))
                                    Column(Modifier.weight(1f)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (followed) {
                                                Text(
                                                    tr(app, "IN ORBIT", "متابَع"),
                                                    fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet,
                                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Celestial.Aurora).padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                            card.badge?.takeIf { it.length <= 14 }?.let { b ->
                                                Text(b, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Celestial.Violet)
                                            }
                                        }
                                        Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 4.dp))
                                    }
                                    Box(
                                        Modifier.size(34.dp).clip(CircleShape)
                                            .background(if (followed) Celestial.Violet.copy(alpha = 0.2f) else Celestial.GlassLight),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(if (followed) "✓" else "→", fontWeight = FontWeight.Bold, color = if (followed) Celestial.Violet else Celestial.Ink.copy(alpha = 0.7f))
                                    }
                                }
                            }
                        }
                    }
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

    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(210.dp), intensity = 0.22f)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(if (memory.filters.movies) tr(app, "Search movies", "ابحث في الأفلام") else tr(app, "Search anime", "ابحث في الأنمي")) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = Celestial.Violet) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.weight(1f)
                )
            }
            // Celestial glass Anime / Movies capsule switcher
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .celestialCard(RoundedCornerShape(50))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(false to tr(app, "Anime", "أنمي"), true to tr(app, "Movies", "أفلام")).forEach { (movies, label) ->
                    val active = memory.filters.movies == movies
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Celestial.Violet else Color.Transparent)
                            .clickable {
                                if (memory.filters.movies != movies) apply(BrowseFilters(movies = movies, search = query, sort = memory.filters.sort))
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                            color = if (active) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.72f))
                    }
                }
            }
            FilterBar(memory.filters) { apply(it.copy(search = query)) }
            Box(Modifier.fillMaxSize()) {
                when {
                    memory.results.isEmpty() && loading -> PosterGridPlaceholder()
                    memory.results.isEmpty() && error != null -> EmptyState(Icons.Filled.SearchOff, uiText("Could not reach WitAnime"), error.orEmpty()) {
                        Button(onClick = { scope.launch { loadNext() } }, shape = RoundedCornerShape(50)) { Text(uiText("Retry")) }
                    }
                    memory.results.isEmpty() && memory.endReached -> EmptyState(Icons.Filled.SearchOff, uiText("No results"), tr(app, "Try other words or fewer filters.", "جرّب كلمات أخرى أو تصفية أقل."))
                    else -> LazyVerticalGrid(
                        state = grid,
                        columns = GridCells.Adaptive(110.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 120.dp),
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
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), color = Celestial.Violet) }
                        }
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
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)) {
        if (filters.activeCount > 0) item {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Celestial.Rose.copy(alpha = 0.16f))
                    .border(1.dp, Celestial.Rose.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .clickable { onChange(BrowseFilters(movies = filters.movies, search = filters.search)) }
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Filled.Clear, null, tint = Celestial.Rose, modifier = Modifier.size(15.dp))
                Text(uiText("Clear"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Celestial.Rose)
            }
        }
        item { MenuPill("Sort", BrowseOptions.sorts[filters.sort]?.takeIf { filters.sort != "A-Z" }, BrowseOptions.sorts) { onChange(filters.copy(sort = it ?: "A-Z")) } }
        item {
            val active = filters.genres.isNotEmpty()
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) Celestial.Violet.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, if (active) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(50))
                    .clickable { genres = true }
                    .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (filters.genres.isEmpty()) uiText("Genres")
                    else filters.genres.take(2).joinToString("، ") { BrowseOptions.genres[it] ?: it } +
                        (if (filters.genres.size > 2) " +${filters.genres.size - 2}" else ""),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Celestial.Violet else Celestial.Ink.copy(alpha = 0.82f)
                )
                Icon(Icons.Filled.ArrowDropDown, null, tint = if (active) Celestial.Violet else Celestial.Ink.copy(alpha = 0.65f), modifier = Modifier.size(18.dp))
            }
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
        ModalBottomSheet(
            onDismissRequest = { genres = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            GenreSheet(filters.genres) { picked -> onChange(filters.copy(genres = picked)); genres = false }
        }
    }
}

/** A Celestial glass pill that opens a menu of [options] (value to label); "Any" clears it. */
@Composable
private fun MenuPill(name: String, selectedLabel: String?, options: Map<String, String>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selected = selectedLabel != null
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (selected) Celestial.Violet.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, if (selected) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(50))
                .clickable { open = true }
                .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                selectedLabel ?: uiText(name),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Celestial.Violet else Celestial.Ink.copy(alpha = 0.82f)
            )
            Icon(Icons.Filled.ArrowDropDown, null, tint = if (selected) Celestial.Violet else Celestial.Ink.copy(alpha = 0.65f), modifier = Modifier.size(18.dp))
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.heightIn(max = 380.dp)
        ) {
            androidx.compose.material3.DropdownMenuItem(text = { Text(uiText("Any"), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { open = false; onPick(null) })
            options.forEach { (value, label) ->
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Text(label, fontWeight = if (label == selectedLabel) FontWeight.Bold else FontWeight.Normal,
                            color = if (label == selectedLabel) Celestial.Violet else MaterialTheme.colorScheme.onSurface)
                    },
                    onClick = { open = false; onPick(value) })
            }
        }
    }
}

/** Genres as glowing Celestial pills with a find box. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenreSheet(initial: Set<String>, onApply: (Set<String>) -> Unit) {
    var picked by remember { mutableStateOf(initial) }
    var find by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("Genres"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { picked = emptySet() }) { Text(uiText("Clear")) }
            Button(onClick = { onApply(picked) }, shape = RoundedCornerShape(50)) { Text(if (picked.isEmpty()) uiText("Done") else "${uiText("Show")} (${picked.size})") }
        }
        OutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, placeholder = { Text(uiText("Find a genre")) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Celestial.Violet) }, shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        val shown = BrowseOptions.genres.filter { (value, label) ->
            find.isBlank() || label.contains(find.trim(), true) || value.contains(find.trim(), true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            shown.forEach { (value, label) ->
                val active = value in picked
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.84f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) Celestial.Violet else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, if (active) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(50))
                        .clickable { picked = if (active) picked - value else picked + value }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun CardGrid(cards: List<AnimeCard>, followed: Set<String>, navigator: Navigator) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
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

// ---------------------------------------------------------------- Library (Your Constellation)

private const val OFFLINE_VAULT = "Offline"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val filter = app.ui.libraryFilter
    val favoriteOnly = filter == FAVORITES
    val offlineOnly = filter == OFFLINE_VAULT
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("Unwatched") }
    var showStats by remember { mutableStateOf(false) }

    val offlineBySlug = remember(library.downloads) {
        library.downloads.filter { it.state == "done" || !it.isStream }.groupBy { it.slug }
    }
    val totalWatched = remember(library.watched) { library.watched.values.sumOf { it.size } }
    val totalOfflineBytes = remember(library.downloads) { library.downloads.filter { it.state == "done" || !it.isStream }.sumOf { it.bytes } }

    val items by remember(library, filter, query, sort, offlineBySlug) {
        derivedStateOf {
            library.follows.values.filter { f ->
                val matchesStatus = when {
                    filter == "All" -> true
                    favoriteOnly -> f.favorite
                    offlineOnly -> offlineBySlug[f.slug].orEmpty().isNotEmpty()
                    else -> f.status == filter
                }
                matchesStatus && (query.isBlank() || f.title.contains(query, true) || f.tags.any { it.contains(query, true) })
            }.sortedWith(when (sort) {
                "Title" -> compareBy<FollowedAnime> { it.title.lowercase() }
                "Rating" -> compareByDescending<FollowedAnime> { it.rating }.thenBy { it.title }
                "Recent" -> compareByDescending<FollowedAnime> { f -> library.progress.values.filter { it.slug == f.slug }.maxOfOrNull { it.updatedAt } ?: f.addedAt }
                else -> compareByDescending<FollowedAnime> { f -> f.knownEpisodes.count { it !in library.watched[f.slug].orEmpty() } }.thenBy { it.title }
            })
        }
    }

    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(200.dp), intensity = 0.22f)
        Column(Modifier.fillMaxSize()) {
            // Orbit Insights Bento (3 live stat cards — tap any card for full Orbit Stats!)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InsightCard(tr(app, "In Orbit", "في المدار"), "${library.follows.size}", Celestial.Violet, Modifier.weight(1f).clickable { showStats = true })
                InsightCard(tr(app, "Watched", "مشاهدة"), "$totalWatched", Celestial.Amber, Modifier.weight(1f).clickable { showStats = true })
                InsightCard(
                    tr(app, "Offline Vault", "المحملة"),
                    if (totalOfflineBytes > 0) formatBytes(totalOfflineBytes) else "${offlineBySlug.values.sumOf { it.size }}",
                    Celestial.Aurora,
                    Modifier.weight(1f).clickable { navigator.open(Route.Downloads) }
                )
            }

            OutlinedTextField(
                query, { query = it },
                placeholder = { Text(tr(app, "Search titles or tags", "ابحث بالعناوين أو الوسوم")) },
                leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, null) } },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(listOf("All", "Watching", OFFLINE_VAULT, FAVORITES) + STATUSES.filter { it != "Watching" }) { status ->
                    val count = when (status) {
                        "All" -> library.follows.size
                        FAVORITES -> library.follows.values.count { it.favorite }
                        OFFLINE_VAULT -> library.follows.values.count { offlineBySlug[it.slug].orEmpty().isNotEmpty() }
                        else -> library.follows.values.count { it.status == status }
                    }
                    val selected = filter == status
                    val label = when (status) {
                        FAVORITES -> tr(app, "Favorites", "المفضلة")
                        OFFLINE_VAULT -> tr(app, "Offline", "محلياً")
                        else -> uiText(status)
                    }
                    Text(
                        "$label · $count",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (selected) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.78f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) Celestial.Violet else MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, if (selected) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(50))
                            .clickable { app.ui.libraryFilter = status }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    )
                }
            }

            Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                val sortLabels = mapOf(
                    "Unwatched" to uiText("Unwatched"),
                    "Title" to uiText("Title"),
                    "Rating" to uiText("Rating"),
                    "Recent" to uiText("Recent")
                )
                ChoiceRow(listOf("Unwatched", "Title", "Rating", "Recent"), sort, { sortLabels[it] ?: it }) { sort = it }
            }

            if (items.isEmpty()) {
                EmptyState(
                    Icons.Filled.Bookmarks,
                    if (library.follows.isEmpty()) uiText("Your library is empty") else tr(app, "Nothing in $filter", "لا يوجد شيء في ${uiText(filter)}"),
                    if (library.follows.isEmpty()) uiText("Open an anime and tap Follow to add it here.") else tr(app, "Change an anime's status from its page.", "يمكنك تغيير حالة الأنمي من صفحته.")
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.slug }) { f ->
                        LibraryCard(f, library, offlineBySlug[f.slug].orEmpty().size) {
                            navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster))
                        }
                    }
                }
            }
        }
    }
    if (showStats) OrbitStatsSheet(app, library, navigator) { showStats = false }
}

@Composable
private fun InsightCard(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier.celestialCard(RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, fontSize = 10.sp, color = Celestial.Ink.copy(alpha = 0.6f), maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = tint, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Constellation Library Card with linear OrbitalBar + circular OrbitalProgressRing. */
@Composable
private fun LibraryCard(f: FollowedAnime, library: LibraryData, offlineCount: Int, onClick: () -> Unit) {
    val watched = library.watched[f.slug].orEmpty()
    val total = f.knownEpisodes.size
    val seen = f.knownEpisodes.count { it in watched }
    val next = f.knownEpisodes.firstOrNull { it > (watched.maxOrNull() ?: 0) }
    val fraction = if (total > 0) seen / total.toFloat() else if (f.status == "Completed") 1f else 0f

    Row(
        Modifier
            .fillMaxWidth()
            .celestialCard(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.width(58.dp).height(82.dp).clip(RoundedCornerShape(12.dp))) {
            AsyncImage(f.poster, f.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (offlineCount > 0) {
                Text(
                    "↓$offlineCount",
                    fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet,
                    modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Celestial.Aurora).padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(f.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            val rating = if (f.rating > 0) " · ★ ${f.rating}" else ""
            when (f.status) {
                "Watching", "Rewatching" -> {
                    Text(
                        (next?.let { "Next E$it" } ?: "Up to date") + rating,
                        style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.padding(top = 3.dp)
                    )
                    if (total > 0) {
                        OrbitalBar(fraction, Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp))
                    }
                }
                "Dropped", "On hold" -> {
                    val at = f.stoppedAt ?: watched.maxOrNull() ?: 0
                    val verb = if (f.status == "Dropped") uiText("Dropped") else uiText("On hold")
                    Text(
                        (if (at > 0) "$verb · E$at" + (if (total > 0) "/$total" else "") else verb) + rating,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (f.status == "Dropped") Celestial.Rose else muted,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                "Completed" -> Text(
                    uiText("Completed") + (if (total > 0) " · $total EP" else "") + rating,
                    style = MaterialTheme.typography.labelSmall, color = Celestial.Aurora, modifier = Modifier.padding(top = 3.dp)
                )
                else -> Text(
                    uiText("Planning") + (if (total > 0) " · $total EP" else "") + rating,
                    style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
        if (total > 0) {
            OrbitalProgressRing(
                fraction = fraction,
                label = "$seen/$total",
                primary = if (f.status == "Completed") Celestial.Aurora else Celestial.Violet,
                secondary = Celestial.Amber
            )
        }
    }
}

/** Tappable Orbit Insights Stats Sheet: watch hours, streak, completion rate, status bars & top rated. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitStatsSheet(app: OrbitApp, library: LibraryData, navigator: Navigator, dismiss: () -> Unit) {
    val follows = library.follows.values
    val totalWatched = library.watched.values.sumOf { it.size }
    val estHours = (totalWatched * 24) / 60
    val rated = follows.filter { it.rating in 1..10 }
    val avgRating = if (rated.isNotEmpty()) "%.1f".format(rated.map { it.rating }.average()) else "—"
    val completedCount = follows.count { it.status == "Completed" }
    val completionPct = if (follows.isNotEmpty()) (completedCount * 100 / follows.size) else 0
    val weekAgo = System.currentTimeMillis() - 7L * 24 * 3_600_000L
    val recentEntries = library.progress.values.filter { it.updatedAt >= weekAgo }
    val activeDays = recentEntries.map { it.updatedAt / (24 * 3_600_000L) }.distinct().size
    val topRated = follows.filter { it.rating > 0 }.sortedByDescending { it.rating }.take(4)

    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(tr(app, "Orbit Insights", "إحصائيات مدارك"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InsightCard(tr(app, "Watch Hours", "ساعات المشاهدة"), "${estHours}h", Celestial.Violet, Modifier.weight(1f))
                InsightCard(tr(app, "Avg Score", "متوسط التقييم"), "★ $avgRating", Celestial.Amber, Modifier.weight(1f))
                InsightCard(tr(app, "Completion", "نسبة الإكمال"), "$completionPct%", Celestial.Aurora, Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(16.dp), borderColor = Celestial.Violet.copy(alpha = 0.3f)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(tr(app, "Last 7 days", "آخر 7 أيام"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Celestial.Violet)
                    Text(
                        tr(app, "${recentEntries.size} episodes · $activeDays active day${if (activeDays != 1) "s" else ""}",
                            "${recentEntries.size} حلقات · $activeDays أيام نشاط"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("$totalWatched EP", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = Celestial.Aurora)
            }
            // Status distribution bars
            if (follows.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(18.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(app, "Library breakdown", "توزيع المكتبة"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    val totalF = follows.size.toFloat()
                    listOf(
                        "Watching" to Celestial.Violet,
                        "Completed" to Celestial.Aurora,
                        "Planning" to Celestial.Amber,
                        "On hold" to MaterialTheme.colorScheme.onSurfaceVariant,
                        "Dropped" to Celestial.Rose
                    ).forEach { (st, color) ->
                        val count = follows.count { it.status == st }
                        if (count > 0) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(uiText(st), style = MaterialTheme.typography.labelMedium)
                                    Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color)
                                }
                                OrbitalBar(fraction = count / totalF, modifier = Modifier.fillMaxWidth().height(5.dp), primary = color, secondary = color.copy(alpha = 0.7f))
                            }
                        }
                    }
                }
            }
            if (topRated.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(app, "Top rated in your orbit", "الأعلى تقييماً في مدارك"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    topRated.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(14.dp))
                                .clickable { dismiss(); navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster)) }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AsyncImage(f.poster, f.title, contentScale = ContentScale.Crop, modifier = Modifier.size(width = 36.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)))
                            Text(f.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("★ ${f.rating}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = Celestial.Amber)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Search (from Home: anime and movies together)

private data class SearchSuggestion(val slug: String, val isMovie: Boolean, val title: String, val poster: String = "")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(app: OrbitApp, navigator: Navigator) {
    val memory = app.ui
    val library by rememberLibrary(app) { it }
    val recentSearches = library.settings.recentSearches
    var query by remember { mutableStateOf(memory.searchQuery) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }

    LaunchedEffect(Unit) { if (memory.searchResults == null) focus.requestFocus() }
    var catalogueReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { com.animeorbit.app.site.Catalogue.load(app.filesDir, app.pages) }; catalogueReady = true }
    var live by remember { mutableStateOf<Pair<String, List<AnimeCard>>?>(null) }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2 || (q == memory.searchedFor && memory.searchResults != null)) return@LaunchedEffect
        delay(250)
        runCatching { app.pages.suggest(q) }.onSuccess { live = q to it }
    }
    val suggestions = remember(query, catalogueReady, live) {
        val q = query.trim()
        when {
            q == memory.searchedFor && memory.searchResults != null -> emptyList()
            live?.first == q && live!!.second.isNotEmpty() -> live!!.second.map { SearchSuggestion(it.slug, it.isMovie, it.title, it.poster) }
            else -> com.animeorbit.app.site.Catalogue.suggest(query).map { SearchSuggestion(it.slug, it.isMovie, it.title) }
        }
    }
    LaunchedEffect(query) {
        memory.searchQuery = query
        val q = query.trim()
        if (q.length < 2) { if (q.isEmpty()) memory.searchResults = null; return@LaunchedEffect }
        if (q == memory.searchedFor && memory.searchResults != null) return@LaunchedEffect
        delay(400)
        loading = true
        runCatching { app.pages.search(q) }
            .onSuccess {
                memory.searchResults = it
                memory.searchedFor = q
                error = null
                if (it.isNotEmpty()) {
                    app.library.settings { s ->
                        s.copy(recentSearches = (listOf(q) + s.recentSearches.filterNot { r -> r.equals(q, true) }).take(10))
                    }
                }
            }
            .onFailure { error = it.message }
        loading = false
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(210.dp), intensity = 0.26f)
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier.size(44.dp).celestialGlass(CircleShape).clickable { navigator.back() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), tint = Celestial.Ink, modifier = Modifier.size(20.dp))
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(uiText("Search anime and movies")) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = Celestial.Violet) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, uiText("Clear")) } },
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.weight(1f).focusRequester(focus)
                )
            }
            if (loading) LinearProgressIndicator(color = Celestial.Violet, trackColor = Celestial.CardBorder, modifier = Modifier.fillMaxWidth().height(2.dp))
            // Quick live matches as frosted Celestial cards with mini poster thumbnails!
            if (suggestions.isNotEmpty()) LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(suggestions.size) { i ->
                    val s = suggestions[i]
                    Row(
                        modifier = Modifier
                            .celestialCard(RoundedCornerShape(14.dp), borderColor = Celestial.Violet.copy(alpha = 0.32f))
                            .clickable { navigator.open(Route.Anime(s.slug, s.isMovie, s.title, s.poster)) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (s.poster.isNotBlank()) {
                            AsyncImage(s.poster, null, contentScale = ContentScale.Crop,
                                modifier = Modifier.width(26.dp).height(36.dp).clip(RoundedCornerShape(6.dp)))
                        }
                        Column {
                            Text(s.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                            if (s.isMovie) {
                                Text(tr(app, "Movie", "فيلم"), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Celestial.Amber)
                            }
                        }
                    }
                }
            }
            val results = memory.searchResults
            when {
                error != null -> EmptyState(Icons.Filled.SearchOff, tr(app, "Search failed", "فشل البحث"), error.orEmpty())
                results == null -> {
                    if (query.isBlank() && recentSearches.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(tr(app, "Recent searches", "عمليات البحث الأخيرة"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                TextButton(onClick = { app.library.settings { it.copy(recentSearches = emptyList()) } }) {
                                    Text(uiText("Clear"))
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                recentSearches.forEach { term ->
                                    Text(
                                        term,
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .celestialCard(RoundedCornerShape(50))
                                            .clickable { query = term }
                                            .padding(horizontal = 13.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        EmptyState(
                            Icons.Filled.Search,
                            tr(app, "Search Anime Orbit", "ابحث في أنمي أوربت"),
                            tr(app, "Type a title in English or Japanese romaji, at least two letters.", "اكتب اسم الأنمي بالإنجليزية أو الروماجي (حرفان على الأقل).")
                        )
                    }
                }
                results.isEmpty() && !loading -> EmptyState(
                    Icons.Filled.SearchOff,
                    uiText("No results"),
                    tr(app, "Try a shorter or different title.", "جرّب اسماً أقصر أو مختلفاً.")
                )
                else -> CardGrid(results, followed = library.follows.keys, navigator = navigator)
            }
        }
    }
}
