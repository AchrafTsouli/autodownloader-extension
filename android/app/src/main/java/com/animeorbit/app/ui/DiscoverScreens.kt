package com.animeorbit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.FollowedAnime
import com.animeorbit.app.data.LibraryData
import com.animeorbit.app.data.Progress
import com.animeorbit.app.site.AnimeCard
import com.animeorbit.app.site.BrowseFilters
import com.animeorbit.app.site.EpisodeCard
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.HomeData
import com.animeorbit.app.site.HomeRow
import kotlinx.coroutines.launch

/**
 * The site's own lists (home page, /seasonal, /schedule), fetched once per app
 * session and shared by Home and the Discover screens of the sidebar.
 */
object SiteLists {
    var home by mutableStateOf<HomeData?>(null)
    var seasonal by mutableStateOf<List<HomeRow>?>(null)
    private var schedule: Pair<Long, List<List<AnimeCard>>>? = null
    private const val SCHEDULE_MAX_AGE_MS = 6 * 60 * 60 * 1000L

    suspend fun loadHome(app: OrbitApp, force: Boolean = false): HomeData =
        home?.takeIf { !force } ?: app.pages.home().also { home = it }

    suspend fun loadSeasonal(app: OrbitApp, force: Boolean = false): List<HomeRow> =
        seasonal?.takeIf { !force } ?: app.pages.seasonal().also { seasonal = it }

    /** The week, Sunday first, kept for six hours. */
    suspend fun schedule(app: OrbitApp, force: Boolean = false): List<List<AnimeCard>> =
        schedule?.takeIf { !force && System.currentTimeMillis() - it.first < SCHEDULE_MAX_AGE_MS }?.second
            ?: app.pages.schedule().also { schedule = System.currentTimeMillis() to it }

    /** Which sidebar destination shows a home-page list, read from its Arabic title. */
    enum class Kind { LATEST, SEASON, MOST_VIEWED, MOVIES }

    fun kind(row: HomeRow): Kind = when {
        // "الأكثر مشاهدة", "أكثر الأنميات مشاهدة", "أكثر الأفلام مشاهدة"
        row.title.contains("أكثر") -> Kind.MOST_VIEWED
        // "أشهر أنميات الموسم"
        row.title.contains("الموسم") -> Kind.SEASON
        // "أحدث الأفلام"
        row.title.contains("الأفلام") || (row.episodes.isEmpty() && row.anime.isNotEmpty() && row.anime.all { it.isMovie }) -> Kind.MOVIES
        // "أحدث الحلقات" and anything new the site adds: nothing is hidden.
        else -> Kind.LATEST
    }
}

/** Episodes started but not finished, newest first. */
fun resumeList(library: LibraryData, limit: Int = 50): List<Progress> =
    library.progress.values.filter { it.fraction >= 0.02f && it.positionMs < it.durationMs && !library.isWatched(it.ref) }
        .sortedByDescending { it.updatedAt }.take(limit)

/** Followed anime with an episode newer than the last one watched. */
fun newForYou(library: LibraryData): List<FollowedAnime> = library.follows.values.filter { f ->
    val latest = f.knownEpisodes.maxOrNull() ?: return@filter false
    f.status !in setOf("Completed", "Dropped") && latest !in library.watched[f.slug].orEmpty() &&
        (library.watched[f.slug].orEmpty().maxOrNull() ?: 0) < latest
}.sortedByDescending { it.lastNewEpisodeAt }

/** The first episode after the last one watched, or null. */
fun nextEpisode(library: LibraryData, f: FollowedAnime): Int? {
    val watched = library.watched[f.slug].orEmpty()
    return f.knownEpisodes.sorted().firstOrNull { it !in watched && it > (watched.maxOrNull() ?: 0) }
}

private val GRID_PADDING = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp)

@Composable
private fun PosterGrid(content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    columns = GridCells.Adaptive(110.dp), contentPadding = GRID_PADDING,
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = Modifier.fillMaxSize(), content = content
)

private fun LazyGridScope.header(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = { content() })

private fun LazyGridScope.rowTitle(text: String) = header("t-$text") {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
        Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(50)).background(Celestial.Violet))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Episode cards play; anime cards open the anime page; holding an episode opens its anime. */
private fun LazyGridScope.rowCards(row: HomeRow, library: LibraryData, navigator: Navigator, movies: Boolean? = null) {
    items(row.episodes, key = { "e-${row.title}-${it.ref.key}" }) { e ->
        val watched = library.isWatched(e.ref)
        PosterCard(e.title, e.poster, subtitle = "الحلقة ${e.number}" + (ago(library.releases[e.ref.key])?.let { " · $it" } ?: "") + if (watched) " ✓" else "",
            progress = library.progressOf(e.ref)?.fraction,
            onLongClick = { navigator.open(Route.Anime(e.slug, false, e.title, e.poster)) }) {
            navigator.open(Route.Player(e.ref, e.title, e.poster))
        }
    }
    val anime = if (movies == null) row.anime else row.anime.filter { it.isMovie == movies }
    items(anime, key = { "a-${row.title}-${if (it.isMovie) "m" else "a"}-${it.slug}" }) { a ->
        PosterCard(a.title, a.poster, badge = if (a.slug in library.follows) "✓" else a.badge?.takeIf { it.length <= 8 }) {
            navigator.open(Route.Anime(a.slug, a.isMovie, a.title, a.poster))
        }
    }
}

/**
 * A Discover destination: the home page's lists of one [kind] as one grid,
 * with pull to refresh and the usual offline state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteRowsScreen(app: OrbitApp, navigator: Navigator, kind: SiteLists.Kind) {
    val library by rememberLibrary(app) { it }
    var attempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val home = SiteLists.home
    val seasonal = SiteLists.seasonal
    LaunchedEffect(attempt) {
        val force = attempt > 0
        refreshing = force
        error = null
        runCatching {
            SiteLists.loadHome(app, force)
            if (kind == SiteLists.Kind.SEASON) SiteLists.loadSeasonal(app, force)
        }.onFailure { error = it.message ?: it.toString() }
        refreshing = false
    }
    if (home == null) {
        if (error != null) OfflineState(error) { attempt++ } else PosterGridPlaceholder()
        return
    }
    val rows = home.rows.filter { SiteLists.kind(it) == kind }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { attempt++ }, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(210.dp), intensity = 0.22f)
            PosterGrid {
                when (kind) {
                    SiteLists.Kind.SEASON -> {
                        if (home.featured.isNotEmpty()) header("featured") { FeaturedPager(home, navigator) }
                        (seasonal.orEmpty() + rows).forEach { row -> rowTitle(row.title); rowCards(row, library, navigator) }
                    }
                    SiteLists.Kind.MOST_VIEWED -> {
                        val movies = app.ui.mostViewedMovies
                        header("switch") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .celestialCard(RoundedCornerShape(50))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(false to tr(app, "Anime", "أنمي"), true to tr(app, "Movies", "أفلام")).forEach { (isM, label) ->
                                    val active = movies == isM
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(50))
                                            .background(if (active) Celestial.Violet else Color.Transparent)
                                            .clickable { app.ui.mostViewedMovies = isM }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                                            color = if (active) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.72f))
                                    }
                                }
                            }
                        }
                        rows.filter { row -> row.episodes.isNotEmpty() && !movies || row.anime.any { it.isMovie == movies } }.forEach { row ->
                            rowTitle(row.title)
                            if (!movies) rowCards(row.copy(anime = emptyList()), library, navigator)
                            rowCards(row.copy(episodes = emptyList()), library, navigator, movies)
                        }
                    }
                    SiteLists.Kind.MOVIES -> {
                        header("browse-movies") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .celestialCard(RoundedCornerShape(18.dp), borderColor = Celestial.Violet.copy(alpha = 0.35f))
                                    .clickable { app.ui.showBrowse(BrowseFilters(movies = true)); navigator.open(Route.Browse) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Celestial.Violet.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Tune, null, tint = Celestial.Violet, modifier = Modifier.size(18.dp))
                                }
                                Text(tr(app, "Browse all movies with filters", "تصفح كل الأفلام مع التصفية"),
                                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text("→", color = Celestial.Violet, fontWeight = FontWeight.Bold)
                            }
                        }
                        rows.forEach { row -> rowTitle(row.title); rowCards(row, library, navigator) }
                    }
                    SiteLists.Kind.LATEST -> rows.forEach { row -> rowTitle(row.title); rowCards(row, library, navigator) }
                }
            }
        }
    }
}

@Composable
fun OfflineState(error: String?, retry: () -> Unit) {
    EmptyState(Icons.Filled.CloudOff, uiText("Could not reach WitAnime"), error.orEmpty()) {
        Button(onClick = retry, modifier = Modifier.padding(top = 12.dp)) { Text(uiText("Retry")) }
    }
}

/** Every followed anime with an unwatched new episode; tap plays it, hold opens the anime. */
@Composable
fun NewEpisodesScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val behind = remember(library) { newForYou(library) }
    if (behind.isEmpty()) {
        EmptyState(Icons.Filled.NewReleases, tr(app, "You're up to date", "لا جديد حالياً"),
            tr(app, "New episodes of the anime you follow show up here.", "تظهر هنا الحلقات الجديدة للأنمي الذي تتابعه."))
        return
    }
    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(primary = Celestial.Aurora), Modifier.fillMaxWidth().height(200.dp), intensity = 0.2f)
        PosterGrid {
            header("new-banner") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(RoundedCornerShape(16.dp), borderColor = Celestial.Aurora.copy(alpha = 0.32f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Celestial.Aurora))
                    Text(
                        tr(app, "${behind.size} new episode${if (behind.size > 1) "s" else ""} waiting in your orbit", "${behind.size} حلقات جديدة بانتظارك في مدارك"),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Celestial.Ink
                    )
                }
            }
            items(behind, key = { it.slug }) { f ->
                val next = nextEpisode(library, f)
                PosterCard(f.title, f.poster, subtitle = next?.let { "الحلقة $it" }, badge = "NEW",
                    onLongClick = { navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster)) }) {
                    if (next != null) navigator.open(Route.Player(EpisodeRef(f.slug, next), f.title, f.poster))
                    else navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster))
                }
            }
        }
    }
}

/** Everything started and not finished; pull a card down to remove it, with Undo. */
@Composable
fun ContinueWatchingScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val resume = remember(library) { resumeList(library, limit = 200) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    if (resume.isEmpty()) {
        EmptyState(Icons.Filled.PlayCircle, tr(app, "Nothing to resume", "لا شيء لمتابعته"),
            tr(app, "Episodes you stop part-way through wait here.", "تنتظرك هنا الحلقات التي توقفت في منتصفها."))
        return
    }
    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(200.dp), intensity = 0.2f)
        PosterGrid {
            header("hint") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(tr(app, "${resume.size} in progress", "${resume.size} قيد المشاهدة"),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Celestial.Violet)
                    Text(uiText("swipe ↓ to remove"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(resume, key = { it.key }) { p ->
                SwipeDownToDismiss(onDismiss = {
                    app.library.removeProgress(p.key)
                    scope.launch {
                        val result = snackbar.showSnackbar(tr(app, "Removed ${p.title} from Continue watching", "أزيل ${p.title} من متابعة المشاهدة"),
                            actionLabel = tr(app, "Undo", "تراجع"), duration = SnackbarDuration.Short)
                        if (result == SnackbarResult.ActionPerformed) app.library.restoreProgress(p)
                    }
                }) {
                    PosterCard(p.title, p.poster, subtitle = if (p.number > 0) "الحلقة ${p.number}" else "فيلم", progress = p.fraction,
                        onLongClick = { navigator.open(Route.Anime(p.slug, p.number == 0, p.title, p.poster)) }) {
                        navigator.open(Route.Player(p.ref, p.title, p.poster))
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }
}

/** What was played, newest first (the last 300 the library keeps) — Celestial timeline cards. */
@Composable
fun HistoryScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val entries = remember(library) { library.progress.values.sortedByDescending { it.updatedAt } }
    if (entries.isEmpty()) {
        EmptyState(Icons.Filled.History, tr(app, "No history yet", "لا يوجد سجل بعد"),
            tr(app, "Episodes you play are listed here.", "تظهر هنا الحلقات التي شاهدتها."))
        return
    }
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(200.dp), intensity = 0.2f)
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(entries, key = { it.key }) { e ->
                val pct = (e.fraction * 100).toInt().coerceIn(0, 100)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(RoundedCornerShape(18.dp))
                        .combinedClickable(
                            onLongClick = { navigator.open(Route.Anime(e.slug, e.number == 0, e.title, e.poster)) },
                            onClick = { navigator.open(Route.Player(e.ref, e.title, e.poster)) }
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AsyncImage(e.poster, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(56.dp).height(80.dp).clip(RoundedCornerShape(12.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (e.number > 0) "الحلقة ${e.number}" else "فيلم",
                                fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Celestial.Violet,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Celestial.Violet.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            Text(
                                "$pct%",
                                fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                color = if (pct >= 90) Celestial.Aurora else Celestial.Amber
                            )
                        }
                        OrbitalBar(
                            fraction = e.fraction,
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            primary = if (pct >= 90) Celestial.Aurora else Celestial.Violet,
                            secondary = Celestial.Amber
                        )
                        Text(format.format(java.util.Date(e.updatedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Celestial.GlassLight).border(1.dp, Celestial.GlassRim, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Celestial.Violet, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/** The site's newest episodes, kept while the app runs; more pages load as you scroll. */
private object LatestPages {
    var episodes by mutableStateOf<List<EpisodeCard>>(emptyList())
    var page by mutableIntStateOf(0)
    var hasOlder by mutableStateOf(true)
}

/**
 * "See all" of the latest episodes: every page of the site's new-episode
 * pager (12 a page), 48 episodes in Dec 2026.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LatestEpisodesScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val state = LatestPages
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()

    suspend fun loadMore() {
        if (loading) return
        loading = true; error = null
        runCatching {
            if (state.hasOlder) {
                val next = app.pages.newEpisodes(state.page + 1)
                // Past the last page the site repeats it, so stop on its own flag or on a repeat.
                val fresh = next.episodes.filter { e -> state.episodes.none { it.ref.key == e.ref.key } }
                state.episodes = state.episodes + fresh
                state.page = next.page
                state.hasOlder = next.hasOlder && fresh.isNotEmpty()
            }
        }.onFailure { error = it.message ?: it.toString() }
        loading = false
    }

    LaunchedEffect(Unit) { if (state.page == 0) loadMore() }
    LaunchedEffect(grid) {
        androidx.compose.runtime.snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (state.page > 0 && last >= grid.layoutInfo.totalItemsCount - 4 && state.hasOlder) loadMore()
        }
    }

    if (state.episodes.isEmpty()) {
        if (error != null) OfflineState(error) { scope.launch { loadMore() } } else PosterGridPlaceholder()
        return
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        scope.launch {
            refreshing = true
            state.episodes = emptyList(); state.page = 0; state.hasOlder = true
            loadMore(); refreshing = false
        }
    }, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(200.dp), intensity = 0.2f)
            LazyVerticalGrid(state = grid, columns = GridCells.Adaptive(110.dp), contentPadding = GRID_PADDING,
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()) {
                items(state.episodes, key = { it.ref.key }) { e -> EpisodePoster(e, library, navigator) }
                if (loading) header("loading") { PosterRowPlaceholder() }
                else if (error != null) header("retry") {
                    OutlinedButton(onClick = { scope.launch { loadMore() } }, shape = RoundedCornerShape(50)) { Text(uiText("Retry")) }
                }
            }
        }
    }
}

/** An episode poster: tap plays, hold opens the anime. */
@Composable
fun EpisodePoster(e: EpisodeCard, library: LibraryData, navigator: Navigator, width: androidx.compose.ui.unit.Dp? = null) {
    val watched = library.isWatched(e.ref)
    PosterCard(e.title, e.poster, subtitle = "الحلقة ${e.number}" + (ago(library.releases[e.ref.key])?.let { " · $it" } ?: "") + if (watched) " ✓" else "",
        progress = library.progressOf(e.ref)?.fraction, width = width,
        onLongClick = { navigator.open(Route.Anime(e.slug, false, e.title, e.poster)) }) {
        navigator.open(Route.Player(e.ref, e.title, e.poster))
    }
}
