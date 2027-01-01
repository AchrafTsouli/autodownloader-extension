package com.animeorbit.app.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.Progress
import com.animeorbit.app.site.EpisodeCard
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.HomeData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "منذ 2 س" (2 h ago), "منذ 35 د" (35 min), "منذ 3 ي" (3 days): how long ago an episode was uploaded. */
fun ago(at: Long?, now: Long = System.currentTimeMillis()): String? {
    if (at == null) return null
    val minutes = ((now - at) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 60 -> "منذ $minutes د"
        minutes < 24 * 60 -> "منذ ${minutes / 60} س"
        minutes < 14 * 24 * 60 -> "منذ ${minutes / (24 * 60)} ي"
        else -> null
    }
}

private fun remainingLabel(app: OrbitApp, p: Progress): String {
    val leftMin = ((p.durationMs - p.positionMs) / 60_000L).coerceAtLeast(1)
    return tr(app, "${leftMin}m left", "متبقي $leftMin د")
}

/**
 * Home — "The Orbital Deck":
 * Dynamic poster-extracted ambient aura, full-bleed widescreen Hero Resume Capsule,
 * glowing orbital rings for New in Your Orbit, quick Discover pills, and 2-column editorial Latest Drops.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val home = SiteLists.home
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(attempt) {
        val force = attempt > 0
        refreshing = force
        runCatching { SiteLists.loadHome(app, force) }.onSuccess { error = null }.onFailure { error = it.message ?: it.toString() }
        refreshing = false
    }

    val resume = remember(library) { resumeList(library, limit = 8) }
    val behind = remember(library) { newForYou(library) }
    var heroPosterUrl by remember { mutableStateOf<String?>(null) }
    val fallbackPoster = resume.firstOrNull()?.poster ?: home?.featured?.firstOrNull()?.banner
    val aura = rememberPosterAura(heroPosterUrl ?: fallbackPoster)

    Box(Modifier.fillMaxSize()) {
        // Dynamic Poster Aura Nebula bleeding softly across the top canvas.
        CelestialAuraBackdrop(aura, Modifier.fillMaxWidth().height(340.dp))

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 110.dp).zIndex(2f))
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { scope.launch { attempt++ } }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(bottom = 120.dp), modifier = Modifier.fillMaxSize()) {

                // 1. Widescreen Hero Resume Capsule (or Featured Hero when fresh)
                if (resume.isNotEmpty()) {
                    item(key = "hero-resume") {
                        HeroResumeCarousel(
                            app = app,
                            items = resume,
                            aura = aura,
                            onPagePoster = { heroPosterUrl = it },
                            onSeeAll = { navigator.open(Route.ContinueWatching) },
                            onPlay = { p -> navigator.open(Route.Player(p.ref, p.title, p.poster)) },
                            onOpenAnime = { p -> navigator.open(Route.Anime(p.slug, p.number == 0, p.title, p.poster)) }
                        )
                    }
                } else if (home != null && home.featured.isNotEmpty()) {
                    item(key = "hero-featured") {
                        FeaturedPager(home, navigator) { heroPosterUrl = it }
                    }
                }

                // 2. Quick Orbital Shortcuts (This Season · Most Viewed · Movies · History · Downloads)
                item(key = "quick-pills") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val pills = listOf(
                            Triple(tr(app, "This season", "هذا الموسم"), Icons.Filled.LocalFireDepartment, Route.ThisSeason),
                            Triple(tr(app, "Most viewed", "الأكثر مشاهدة"), Icons.Filled.TrendingUp, Route.MostViewed),
                            Triple(tr(app, "Movies", "الأفلام"), Icons.Filled.Movie, Route.Movies),
                            Triple(tr(app, "Downloads", "التحميلات"), Icons.Filled.Download, Route.Downloads),
                            Triple(tr(app, "History", "السجل"), Icons.Filled.History, Route.History)
                        )
                        items(pills) { (label, icon, route) ->
                            QuickOrbitPill(label, icon, aura.primary) { navigator.open(route) }
                        }
                    }
                }

                // 3. New in Your Orbit (Glowing Orbital Ring Avatars)
                if (behind.isNotEmpty()) {
                    item(key = "new-orbit-header") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr(app, "New in Your Orbit", "جديد متابعاتك"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${behind.size} " + tr(app, "ready", "جاهزة"),
                                fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Celestial.Aurora,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Celestial.Aurora.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            Spacer(Modifier.weight(1f))
                            SeeAll { navigator.open(Route.NewEpisodes) }
                        }
                    }
                    item(key = "new-orbit-row") {
                        val haptics = LocalHapticFeedback.current
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(behind, key = { it.slug }) { f ->
                                val next = nextEpisode(library, f)
                                Column(
                                    modifier = Modifier
                                        .width(82.dp)
                                        .combinedClickable(
                                            onClick = {
                                                if (next != null) navigator.open(Route.Player(EpisodeRef(f.slug, next), f.title, f.poster))
                                                else navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster))
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster))
                                            }
                                        ),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(contentAlignment = Alignment.BottomCenter) {
                                        Box(
                                            Modifier
                                                .size(72.dp)
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(Brush.linearGradient(listOf(aura.primary, Celestial.Aurora)))
                                                .padding(2.5.dp)
                                                .clip(RoundedCornerShape(17.dp))
                                                .background(MaterialTheme.colorScheme.background)
                                                .padding(2.dp)
                                                .clip(RoundedCornerShape(15.dp))
                                        ) {
                                            AsyncImage(f.poster, f.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                        if (next != null) {
                                            Text(
                                                "E$next",
                                                fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet,
                                                modifier = Modifier
                                                    .offset(y = 6.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(Celestial.Aurora)
                                                    .padding(horizontal = 7.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Text(f.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                // 4. Latest Drops — Editorial 2-Column Cinema Grid
                when {
                    home != null -> {
                        val latest = home.rows.firstOrNull { SiteLists.kind(it) == SiteLists.Kind.LATEST && it.episodes.isNotEmpty() }
                        if (latest != null) {
                            item(key = "latest-header") {
                                SectionTitle(tr(app, "Latest Drops", latest.title), trailing = { SeeAll { navigator.open(Route.LatestEpisodes) } })
                            }
                            items(latest.episodes.take(12).chunked(2), key = { row -> "latest-" + row.first().ref.key }) { row ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { e ->
                                        Box(Modifier.weight(1f)) {
                                            CinemaDropCard(e, library, aura.primary, navigator)
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    error == null -> items(2) { Column { SectionTitle(" "); PosterRowPlaceholder() } }
                    else -> item {
                        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(uiText("Could not reach WitAnime"), style = MaterialTheme.typography.titleMedium)
                            Text(error.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = { attempt++ }, modifier = Modifier.padding(top = 12.dp)) { Text(uiText("Retry")) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroResumeCarousel(
    app: OrbitApp,
    items: List<Progress>,
    aura: PosterAura,
    onPagePoster: (String) -> Unit,
    onSeeAll: () -> Unit,
    onPlay: (Progress) -> Unit,
    onOpenAnime: (Progress) -> Unit
) {
    val pager = rememberPagerState { items.size }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(pager.currentPage, items) {
        items.getOrNull(pager.currentPage)?.poster?.let(onPagePoster)
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr(app, "CONTINUE IN ORBIT", "متابعة المشاهدة"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = Celestial.Ink.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f)
            )
            SeeAll(onClick = onSeeAll)
        }

        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp
        ) { page ->
            val p = items[page]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(24.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                    .combinedClickable(
                        onClick = { onPlay(p) },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onOpenAnime(p)
                        }
                    )
            ) {
                AsyncImage(p.poster, p.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.18f),
                            0.45f to Color.Black.copy(alpha = 0.35f),
                            1f to Color(0xEC08070E)
                        )
                    )
                )

                // Top status chips
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        Modifier.celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.18f), fill = Celestial.GlassPhoto)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(aura.primary))
                        Text(
                            if (p.number > 0) tr(app, "Episode ${p.number}", "الحلقة ${p.number}") else tr(app, "Movie", "فيلم"),
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White
                        )
                    }
                    Text(
                        "${(p.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.celestialGlass(RoundedCornerShape(50), fill = Celestial.GlassPhoto).padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                // Bottom title + luminous Resume pill
                Row(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            p.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            remainingLabel(app, p),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Brush.linearGradient(listOf(aura.primary, Color(0xFFF3ECFF))))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Celestial.OnViolet, modifier = Modifier.size(18.dp))
                        Text(tr(app, "Resume", "استئناف"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet)
                    }
                }

                // Luminous progress track pinned along bottom edge
                OrbitalBar(
                    fraction = p.fraction,
                    primary = aura.primary,
                    secondary = aura.secondary,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.5.dp)
                )
            }
        }

        // Morphing pill dot indicators
        if (items.size > 1) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.indices.forEach { idx ->
                    val active = idx == pager.currentPage
                    val w by animateDpAsState(if (active) 24.dp else 6.dp, label = "dotW")
                    Box(
                        Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(w)
                            .clip(CircleShape)
                            .background(if (active) aura.primary else Celestial.Ink.copy(alpha = 0.24f))
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickOrbitPill(label: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .celestialCard(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Celestial.Ink.copy(alpha = 0.9f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CinemaDropCard(e: EpisodeCard, library: com.animeorbit.app.data.LibraryData, accent: Color, navigator: Navigator) {
    val watched = library.isWatched(e.ref)
    val progress = library.progressOf(e.ref)?.fraction
    val haptics = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .celestialCard(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = { navigator.open(Route.Player(e.ref, e.title, e.poster)) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    navigator.open(Route.Anime(e.slug, false, e.title, e.poster))
                }
            )
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
            AsyncImage(e.poster, e.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))))
            Text(
                "E${e.number}",
                fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    .celestialGlass(RoundedCornerShape(8.dp), fill = Celestial.GlassPhoto).padding(horizontal = 7.dp, vertical = 2.dp)
            )
            if (watched) {
                Text(
                    "✓",
                    fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Celestial.Aurora).padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (progress != null && progress > 0.01f) {
                OrbitalBar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp), primary = accent)
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "الحلقة ${e.number}" + (ago(library.releases[e.ref.key])?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun SeeAll(label: String = uiText("See all"), onClick: () -> Unit) =
    TextButton(onClick = onClick) { Text(label, fontWeight = FontWeight.SemiBold) }

@Composable
fun FeaturedPager(data: HomeData, navigator: Navigator, onPageBanner: ((String) -> Unit)? = null) {
    val pager = rememberPagerState { data.featured.size }
    val covered by LocalCovered.current
    LaunchedEffect(pager.currentPage, data.featured) {
        data.featured.getOrNull(pager.currentPage)?.banner?.let { onPageBanner?.invoke(it) }
    }
    LaunchedEffect(pager, covered) {
        if (covered) return@LaunchedEffect
        while (true) {
            delay(6_000)
            if (!pager.isScrollInProgress && data.featured.isNotEmpty()) {
                pager.animateScrollToPage((pager.currentPage + 1) % data.featured.size)
            }
        }
    }
    HorizontalPager(state = pager, contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 12.dp,
        modifier = Modifier.padding(vertical = 8.dp)) { page ->
        val item = data.featured[page]
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(22.dp))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
            .clickable { navigator.open(Route.Anime(item.slug, false, item.title)) }) {
            AsyncImage(item.banner, item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD808070E)))))
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp))
        }
    }
    Spacer(Modifier.height(4.dp))
}

/**
 * Pull a card down to dismiss it (like a notification). Only a downward pull
 * is taken; an upward drag is left to the page so it still scrolls.
 */
@Composable
fun SwipeDownToDismiss(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val currentDismiss by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 90.dp.toPx() }
    Box(
        Modifier
            .offset { androidx.compose.ui.unit.IntOffset(0, offset.value.toInt()) }
            .graphicsLayer { alpha = 1f - (offset.value / (threshold * 2)).coerceIn(0f, 0.8f) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var start = 0f
                    val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                        if (over > 0) { start = over; change.consume() }
                    } ?: return@awaitEachGesture
                    var pulled = start
                    scope.launch { offset.snapTo(pulled) }
                    var passed = false
                    verticalDrag(drag.id) { change ->
                        pulled = (pulled + change.positionChange().y).coerceAtLeast(0f)
                        change.consume()
                        if (!passed && pulled > threshold) { passed = true; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                        val target = pulled
                        scope.launch { offset.snapTo(target) }
                    }
                    scope.launch {
                        if (pulled > threshold) {
                            offset.animateTo(threshold * 3)
                            currentDismiss()
                            offset.snapTo(0f)
                        } else offset.animateTo(0f)
                    }
                }
            }
    ) { content() }
}
