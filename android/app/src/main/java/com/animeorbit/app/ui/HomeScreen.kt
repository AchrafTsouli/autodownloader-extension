package com.animeorbit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.zIndex
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.site.HomeData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


/** "منذ 2 س" (2 h ago), "منذ 35 د" (35 min), "منذ 3 ي" (3 days): how long ago an episode was uploaded. */
fun ago(at: Long?, now: Long = System.currentTimeMillis()): String? {
    if (at == null) return null
    val minutes = ((now - at) / 60_000).coerceAtLeast(0)
    return when {
        // Arabic units: Latin letters inside Arabic text get reordered by the bidi algorithm.
        minutes < 60 -> "منذ $minutes د"
        minutes < 24 * 60 -> "منذ ${minutes / 60} س"
        minutes < 14 * 24 * 60 -> "منذ ${minutes / (24 * 60)} ي"
        else -> null
    }
}

/**
 * Home: a daily dashboard of what depends on you. Each block is one row with
 * "See all" to its sidebar destination; the site's other lists live in Discover.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val home = SiteLists.home
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(attempt) {
        val force = attempt > 0
        refreshing = force
        runCatching { SiteLists.loadHome(app, force) }.onSuccess { error = null }.onFailure { error = it.message ?: it.toString() }
        refreshing = false
    }

    Box(Modifier.fillMaxSize()) {
    androidx.compose.material3.SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).zIndex(1f))
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { scope.launch { attempt++ } }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize()) {

            val resume = resumeList(library, limit = 15)
            if (resume.isNotEmpty()) {
                item { SectionTitle(uiText("Continue watching"), trailing = { SeeAll { navigator.open(Route.ContinueWatching) } }) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(resume, key = { it.key }) { p ->
                            SwipeDownToDismiss(onDismiss = {
                                app.library.removeProgress(p.key)
                                scope.launch {
                                    val result = snackbar.showSnackbar(tr(app, "Removed ${p.title} from Continue watching", "أزيل ${p.title} من متابعة المشاهدة"),
                                        actionLabel = tr(app, "Undo", "تراجع"), duration = androidx.compose.material3.SnackbarDuration.Short)
                                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) app.library.restoreProgress(p)
                                }
                            }) {
                                PosterCard(p.title, p.poster, subtitle = if (p.number > 0) "الحلقة ${p.number}" else "فيلم", progress = p.fraction, width = 130.dp,
                                    onLongClick = { navigator.open(Route.Anime(p.slug, p.number == 0, p.title, p.poster)) }) {
                                    navigator.open(Route.Player(p.ref, p.title, p.poster))
                                }
                            }
                        }
                    }
                }
            }

            val behind = newForYou(library)
            if (behind.isNotEmpty()) {
                item { SectionTitle(uiText("New for you"), trailing = { SeeAll { navigator.open(Route.NewEpisodes) } }) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(behind, key = { it.slug }) { f ->
                            val next = nextEpisode(library, f)
                            // Same as Continue watching: tap plays the next episode, hold opens the anime page.
                            PosterCard(f.title, f.poster, subtitle = next?.let { "الحلقة $it" }, badge = "NEW", width = 130.dp,
                                onLongClick = { navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster)) }) {
                                if (next != null) navigator.open(Route.Player(EpisodeRef(f.slug, next), f.title, f.poster))
                                else navigator.open(Route.Anime(f.slug, f.isMovie, f.title, f.poster))
                            }
                        }
                    }
                }
            }


            when {
                home != null -> {
                    val latest = home.rows.firstOrNull { SiteLists.kind(it) == SiteLists.Kind.LATEST && it.episodes.isNotEmpty() }
                    if (latest != null) {
                        item { SectionTitle(latest.title, trailing = { SeeAll { navigator.open(Route.LatestEpisodes) } }) }
                        // Three posters a row; "See all" pages through everything the site lists.
                        items(latest.episodes.take(12).chunked(3), key = { row -> "latest-" + row.first().ref.key }) { row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { e -> Box(Modifier.weight(1f)) { EpisodePoster(e, library, navigator) } }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                error == null -> items(2) { Column { SectionTitle(" "); PosterRowPlaceholder() } }
                else -> item {
                    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(uiText("Could not reach WitAnime"), style = MaterialTheme.typography.titleMedium)
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        androidx.compose.material3.Button(onClick = { attempt++ }, modifier = Modifier.padding(top = 12.dp)) { Text(uiText("Retry")) }
                    }
                }
            }
        }
    }
}
}

@Composable
private fun SeeAll(label: String = uiText("See all"), onClick: () -> Unit) =
    androidx.compose.material3.TextButton(onClick = onClick) { Text(label) }

@Composable
fun FeaturedPager(data: HomeData, navigator: Navigator) {
    val pager = rememberPagerState { data.featured.size }
    val covered by LocalCovered.current
    LaunchedEffect(pager, covered) {
        if (covered) return@LaunchedEffect
        while (true) {
            delay(6_000)
            if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % data.featured.size)
        }
    }
    HorizontalPager(state = pager, contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 12.dp,
        modifier = Modifier.padding(vertical = 8.dp)) { page ->
        val item = data.featured[page]
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
            .clickable { navigator.open(Route.Anime(item.slug, false, item.title)) }) {
            AsyncImage(item.banner, item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White,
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
    // The gesture loop below lives as long as the card's slot; a reused slot shows
    // another episode, so always call the newest onDismiss, never the first one captured.
    val currentDismiss by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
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
                    // The distance is tracked here: snapTo runs later, so offset.value lags behind the finger.
                    var pulled = start
                    scope.launch { offset.snapTo(pulled) }
                    var passed = false
                    verticalDrag(drag.id) { change ->
                        // Read the movement before consuming it: a consumed change reports zero.
                        pulled = (pulled + change.positionChange().y).coerceAtLeast(0f)
                        change.consume()
                        if (!passed && pulled > threshold) { passed = true; haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) }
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
