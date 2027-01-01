package com.animeorbit.app.ui

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.LibraryData
import com.animeorbit.app.data.STATUSES
import com.animeorbit.app.download.DownloadJob
import com.animeorbit.app.site.AnimeDetails
import com.animeorbit.app.site.EpisodeRef

private const val RANGE = 100

@Composable
fun AnimeScreen(app: OrbitApp, navigator: Navigator, route: Route.Anime) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Loader(key = route.slug + route.isMovie, load = { app.pages.anime(route.slug, route.isMovie) }) { details, _ ->
            LaunchedEffect(details) {
                if (details.slug in app.library.value.follows) app.library.follow(details)
            }
            AnimeContent(app, navigator, details)
        }
        // Floating frosted glass Back orb
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 12.dp, top = 8.dp)
                .size(40.dp)
                .celestialGlass(CircleShape, borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                .clickable { navigator.back() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AnimeContent(app: OrbitApp, navigator: Navigator, details: AnimeDetails) {
    val library by rememberLibrary(app) { it }
    val context = LocalContext.current
    val follow = library.follows[details.slug]
    val watched = library.watched[details.slug].orEmpty()
    var downloaded by remember(details.slug) { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(details.slug, library.downloads) {
        downloaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.downloads.completedFor(details.slug).map { it.number }.toSet()
        }
    }
    val aura = rememberPosterAura(details.banner.ifBlank { details.poster })
    val episodes = details.episodes
    var newestFirst by rememberSaveable { mutableStateOf(false) }
    var cinemaList by rememberSaveable { mutableStateOf(false) }
    var showSynopsis by remember { mutableStateOf(false) }
    var confirmDownload by remember { mutableStateOf<List<Int>?>(null) }

    val nextEpisode = episodes.firstOrNull { it > (watched.maxOrNull() ?: 0) } ?: episodes.firstOrNull { it !in watched }
    val ranges = if (episodes.size > RANGE) episodes.chunked(RANGE) else listOf(episodes)
    var rangeIndex by rememberSaveable(details.slug) {
        mutableIntStateOf(ranges.indexOfFirst { nextEpisode != null && nextEpisode in it }.coerceAtLeast(0))
    }
    val shown = ranges.getOrElse(rangeIndex) { emptyList() }.let { if (newestFirst) it.reversed() else it }

    fun play(number: Int?) {
        val ref = EpisodeRef(details.slug, number)
        navigator.open(Route.Player(ref, details.title, details.poster))
    }
    fun download(numbers: List<Int>) {
        val added = app.downloads.add(numbers.map { DownloadJob(EpisodeRef(details.slug, it.takeIf { n -> n > 0 }), details.title, details.poster) })
        Toast.makeText(context, if (added > 0) "Queued $added download${if (added > 1) "s" else ""}" else "Already downloaded or queued", Toast.LENGTH_SHORT).show()
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (cinemaList) 320.dp else 64.dp),
        contentPadding = PaddingValues(bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

        // 1. Edge-to-Edge Poster Aura Dissolve Hero
        item(span = full) {
            DetailAuraHero(app, details, aura) { trailerId ->
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://www.youtube.com/watch?v=$trailerId")))
            }
        }

        // 2. Unified Action Row + 4-Slot Glass Tracker Bento + Genres & Synopsis
        item(span = full) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                val resume = if (details.isMovie) library.progressOf(EpisodeRef(details.slug, null))
                    else nextEpisode?.let { library.progressOf(EpisodeRef(details.slug, it)) }
                val unwatched = if (details.isMovie) listOf(0) else episodes.filter { it !in watched && it !in downloaded }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val canPlay = details.isMovie || episodes.isNotEmpty()
                    val ctaLabel = when {
                        details.isMovie -> if (resume != null) tr(app, "Resume movie", "استئناف الفيلم") else tr(app, "Play movie", "تشغيل الفيلم")
                        nextEpisode == null -> tr(app, "Watch again", "مشاهدة مجدداً")
                        resume != null -> tr(app, "Resume E$nextEpisode", "استئناف E$nextEpisode")
                        watched.isEmpty() -> tr(app, "Play E$nextEpisode", "تشغيل E$nextEpisode")
                        else -> tr(app, "Next: E$nextEpisode", "التالي: E$nextEpisode")
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (canPlay) Brush.linearGradient(listOf(aura.primary, Color(0xFFF3ECFF)))
                                else Brush.linearGradient(listOf(Celestial.SubtleFill, Celestial.SubtleFill))
                            )
                            .clickable(enabled = canPlay) { play(if (details.isMovie) null else nextEpisode ?: episodes.firstOrNull()) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Celestial.OnViolet, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctaLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet, maxLines = 1)
                    }

                    LibraryStatusPill(app, details, follow?.status, aura.primary)

                    // Circular Batch Download Orb
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .celestialCard(RoundedCornerShape(16.dp), borderColor = if (unwatched.isNotEmpty()) Celestial.GlassRimStrong else Celestial.CardBorder)
                            .clickable(enabled = unwatched.isNotEmpty()) { confirmDownload = unwatched },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = uiText("Download"),
                            tint = if (unwatched.isNotEmpty()) Celestial.Ink else Celestial.Ink.copy(alpha = 0.3f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Single-Row 4-Slot Glass Tracker Bento (replaces cluttered 5-chip wrap!)
                if (follow != null) {
                    GlassTrackerBento(app, details.slug, follow.rating, follow.notes, follow.notify, follow.favorite, follow.tags, aura.primary)
                }

                if (details.genres.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        details.genres.forEach { genre ->
                            val value = com.animeorbit.app.site.BrowseOptions.genreValue(genre)
                            Text(
                                genre,
                                style = MaterialTheme.typography.labelMedium,
                                color = Celestial.Ink.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .celestialCard(RoundedCornerShape(50))
                                    .clickable(enabled = value != null) {
                                        if (value != null) {
                                            app.ui.showBrowse(com.animeorbit.app.site.BrowseFilters(movies = details.isMovie, genres = setOf(value)))
                                            navigator.open(Route.Browse)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                if (details.synopsis.isNotBlank()) {
                    Text(
                        details.synopsis,
                        maxLines = if (showSynopsis) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Celestial.Ink.copy(alpha = 0.78f),
                        modifier = Modifier.clickable { showSynopsis = !showSynopsis }
                    )
                }

                if (details.info.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        details.info.take(10).forEach { (label, value) ->
                            Column {
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                HorizontalDivider(color = Celestial.CardBorder)
            }
        }

        if (details.related.isNotEmpty()) item(span = full) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                TitleRow(uiText("Seasons & related"), details.related, wide = true) { card ->
                    navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
                }
            }
        }

        // 3. Episodes Header + Grid ⇄ Cinema Toggle
        if (!details.isMovie) {
            item(span = full) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr(app, "Episodes · ${episodes.size}", "الحلقات · ${episodes.size}"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (watched.isNotEmpty()) {
                            Text(tr(app, "${watched.size} watched", "${watched.size} مشاهدة"), style = MaterialTheme.typography.labelSmall, color = aura.primary)
                        }
                    }
                    // Grid / Cinema segmented glass toggle
                    Row(Modifier.celestialCard(RoundedCornerShape(12.dp)).padding(3.dp)) {
                        listOf(false to tr(app, "Grid", "شبكة"), true to tr(app, "Cinema", "سينما")).forEach { (isCinema, label) ->
                            val selected = cinemaList == isCinema
                            Text(
                                label,
                                fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                color = if (selected) aura.primary else Celestial.Ink.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) aura.primary.copy(alpha = 0.2f) else Color.Transparent)
                                    .clickable { cinemaList = isCinema }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { newestFirst = !newestFirst }) {
                        Icon(Icons.Filled.SwapVert, null, modifier = Modifier.size(16.dp))
                        Text(if (newestFirst) tr(app, " New", " الأحدث") else tr(app, " Old", " الأقدم"), fontSize = 12.sp)
                    }
                }
            }
            if (ranges.size > 1) item(span = full) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ranges.indices.toList()) { index ->
                        FilterChip(selected = index == rangeIndex, onClick = { rangeIndex = index },
                            label = { Text("${ranges[index].first()}–${ranges[index].last()}") })
                    }
                }
            }
            items(shown, key = { it }) { number ->
                Box(Modifier.padding(horizontal = if (cinemaList) 16.dp else 0.dp)) {
                    if (cinemaList) {
                        CinemaEpisodeRow(
                            app = app, number = number, library = library, details = details,
                            watched = watched, downloaded = downloaded, isNext = number == nextEpisode,
                            accent = aura.primary,
                            onPlay = { play(number) },
                            onWatched = { app.library.setWatched(details.slug, listOf(number), it) },
                            onWatchedUpTo = { app.library.setWatched(details.slug, episodes.filter { e -> e <= number }, true) },
                            onDownload = { download(listOf(number)) }
                        )
                    } else {
                        Box(Modifier.padding(horizontal = 4.dp)) {
                            EpisodeCell(
                                number = number, library = library, details = details,
                                watched = watched, downloaded = downloaded, isNext = number == nextEpisode,
                                accent = aura.primary,
                                onPlay = { play(number) },
                                onWatched = { app.library.setWatched(details.slug, listOf(number), it) },
                                onWatchedUpTo = { app.library.setWatched(details.slug, episodes.filter { e -> e <= number }, true) },
                                onDownload = { download(listOf(number)) }
                            )
                        }
                    }
                }
            }
            if (episodes.isEmpty()) item(span = full) {
                Text(uiText("No episodes listed yet."), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }

        if (details.recommended.isNotEmpty()) item(span = full) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                TitleRow(uiText("You may also like"), details.recommended, wide = false) { card ->
                    navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
                }
            }
        }
    }

    confirmDownload?.let { numbers ->
        val next3 = numbers.take(3)
        val next5 = numbers.take(5)
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    if (details.isMovie) tr(app, "Download this movie?", "تحميل هذا الفيلم؟")
                    else tr(app, "Download episodes", "تحميل الحلقات"),
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(app, "Quality: ${library.settings.quality} (lower if unavailable).", "الجودة: ${library.settings.quality} (أو أقل إن لم تتوفر)."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!details.isMovie && numbers.size > 3) {
                        Row(
                            Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(14.dp), borderColor = Celestial.Violet.copy(alpha = 0.45f))
                                .clickable { download(next3); confirmDownload = null }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr(app, "Next 3 episodes (E${next3.first()}–E${next3.last()})", "الحلقات الـ 3 التالية (E${next3.first()}–E${next3.last()})"),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Celestial.Violet, modifier = Modifier.weight(1f))
                            Text("↓", color = Celestial.Violet, fontWeight = FontWeight.Bold)
                        }
                        if (numbers.size > 5) {
                            Row(
                                Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(14.dp))
                                    .clickable { download(next5); confirmDownload = null }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(tr(app, "Next 5 episodes (E${next5.first()}–E${next5.last()})", "الحلقات الـ 5 التالية (E${next5.first()}–E${next5.last()})"),
                                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("↓", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(14.dp))
                                .clickable { download(numbers); confirmDownload = null }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(tr(app, "All ${numbers.size} unwatched episodes", "كل الحلقات غير المشاهدة (${numbers.size})"),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("↓", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text(
                            tr(app, "Download ${if (details.isMovie) "this movie" else "${numbers.size} episode${if (numbers.size > 1) "s" else ""}"} for offline viewing?",
                                "تحميل ${if (details.isMovie) "هذا الفيلم" else "${numbers.size} حلقات"} للمشاهدة بدون إنترنت؟")
                        )
                    }
                }
            },
            confirmButton = {
                if (details.isMovie || numbers.size <= 3) {
                    TextButton(onClick = { download(numbers); confirmDownload = null }) { Text(uiText("Download"), color = Celestial.Violet, fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = null }) { Text(uiText("Cancel")) } }
        )
    }
}

@Composable
private fun DetailAuraHero(app: OrbitApp, details: AnimeDetails, aura: PosterAura, onTrailer: (String) -> Unit) {
    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().height(320.dp)) {
        AsyncImage(details.banner.ifBlank { details.poster }, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        // Seamless dissolve into canvas
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.50f),
                    0.38f to Color.Transparent,
                    0.78f to bg.copy(alpha = 0.85f),
                    1f to bg
                )
            )
        )
        // Adaptive poster aura glow rising behind title
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(150.dp).background(
                Brush.radialGradient(listOf(aura.primary.copy(alpha = 0.34f), Color.Transparent), radius = 620f)
            )
        )

        // Floating Trailer Pill on top-right
        details.trailer?.let { id ->
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(end = 12.dp, top = 8.dp)
                    .celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                    .clickable { onTrailer(id) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(Icons.Filled.Movie, null, tint = aura.primary, modifier = Modifier.size(16.dp))
                Text(uiText("Trailer"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }

        // Editorial Title Lockup
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val meta = buildList {
                details.info.firstOrNull { it.first.contains("الاستوديو") || it.first.equals("Studio", true) }?.second?.let { add(it) }
                details.info.firstOrNull { it.first.contains("السنة") || it.first.equals("Year", true) }?.second?.let { add(it) }
                details.episodeCount?.let { add(tr(app, "$it EP", "$it حلقة")) }
            }
            if (meta.isNotEmpty()) {
                Text(meta.joinToString(" · "), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = aura.primary)
            }
            Text(
                details.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = Celestial.Ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
            details.altTitle?.takeIf { it != details.title }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Celestial.Ink.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LibraryStatusPill(app: OrbitApp, details: AnimeDetails, status: String?, accent: Color) {
    var open by remember { mutableStateOf(false) }
    val followed = status != null
    Row(
        modifier = Modifier
            .height(48.dp)
            .celestialCard(
                RoundedCornerShape(16.dp),
                borderColor = if (followed) accent.copy(alpha = 0.55f) else Celestial.GlassRimStrong
            )
            .background(if (followed) accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable { open = true }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (followed) Icon(Icons.Filled.Check, null, tint = accent, modifier = Modifier.size(16.dp))
        Text(
            if (status != null) uiText(status) else uiText("＋ Follow"),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (followed) accent else Celestial.Ink,
            maxLines = 1
        )
    }
    if (open) StatusDialog(details, status,
        onPick = { picked, markAll ->
            if (status == null) app.library.follow(details)
            app.library.setStatus(details.slug, picked, markAllWatched = markAll)
            open = false
        },
        onRemove = if (status != null) ({ app.library.unfollow(details.slug); open = false }) else null,
        onDismiss = { open = false })
}

private val STATUS_HELP = mapOf(
    "Watching" to "Track progress and get new-episode alerts",
    "Planning" to "Keep it for later",
    "Completed" to "Finished it",
    "On hold" to "Paused; remembers the episode you stopped at",
    "Dropped" to "Stopped watching; remembers where",
    "Rewatching" to "Watching it again"
)

@Composable
private fun StatusDialog(details: AnimeDetails, current: String?, onPick: (String, Boolean) -> Unit, onRemove: (() -> Unit)?, onDismiss: () -> Unit) {
    var markAll by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(if (current == null) uiText("Add to library") else uiText("Move in library"), fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                STATUSES.forEach { status ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(status, status == "Completed" && markAll) }
                        .background(if (status == current) Celestial.Violet.copy(alpha = 0.2f) else Celestial.SubtleFill)
                        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(uiText(status), style = MaterialTheme.typography.titleSmall, fontWeight = if (status == current) FontWeight.Bold else FontWeight.Medium)
                            Text(STATUS_HELP[status].orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (status == current) Icon(Icons.Filled.Check, null, tint = Celestial.Violet)
                    }
                }
                if (!details.isMovie && details.episodes.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = markAll, onCheckedChange = { markAll = it })
                    Text(
                        if (LocalOrbitLanguage.current == "ar") "«مكتمل» يحدد كل ${details.episodes.size} حلقة كمشاهدة"
                        else "Completed marks all ${details.episodes.size} episodes watched",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = { onRemove?.let { TextButton(onClick = it) { Text(uiText("Remove from library"), color = Celestial.Rose) } } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("Cancel")) } }
    )
}

/** Single-row 4-slot glass tracker bento replacing stacked Material chips. */
@Composable
private fun GlassTrackerBento(
    app: OrbitApp, slug: String, rating: Int, notes: String, notify: Boolean, favorite: Boolean, tags: List<String>, accent: Color
) {
    var ratingMenu by remember { mutableStateOf(false) }
    var editingNotes by remember { mutableStateOf(false) }
    var editingTags by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(18.dp)).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BentoSlot(
                icon = if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                label = tr(app, "Favorite", "المفضلة"),
                active = favorite,
                activeColor = Celestial.Rose,
                modifier = Modifier.weight(1f)
            ) { app.library.editFollow(slug) { it.copy(favorite = !it.favorite) } }

            BentoSlot(
                icon = if (notify) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                label = if (notify) tr(app, "Alerts", "التنبيه") else tr(app, "Muted", "صامت"),
                active = notify,
                activeColor = accent,
                modifier = Modifier.weight(1f)
            ) { app.library.editFollow(slug) { it.copy(notify = !notify) } }

            Box(Modifier.weight(1f)) {
                BentoSlot(
                    icon = Icons.Filled.Star,
                    label = if (rating > 0) "$rating/10" else tr(app, "Rate", "تقييم"),
                    active = rating > 0,
                    activeColor = Celestial.Amber,
                    modifier = Modifier.fillMaxWidth()
                ) { ratingMenu = true }
                DropdownMenu(expanded = ratingMenu, onDismissRequest = { ratingMenu = false }) {
                    (10 downTo 0).forEach { r ->
                        DropdownMenuItem(
                            text = { Text(if (r == 0) uiText("No rating") else "★ $r") },
                            onClick = { app.library.editFollow(slug) { it.copy(rating = r) }; ratingMenu = false }
                        )
                    }
                }
            }

            BentoSlot(
                icon = Icons.Filled.Edit,
                label = if (notes.isNotBlank()) tr(app, "Note ✓", "ملاحظة") else tr(app, "Note", "ملاحظة"),
                active = notes.isNotBlank() || tags.isNotEmpty(),
                activeColor = Celestial.Aurora,
                modifier = Modifier.weight(1f),
                onLongClick = { editingTags = true }
            ) { editingNotes = true }
        }

        if (notes.isNotBlank()) {
            Text(notes, style = MaterialTheme.typography.bodySmall, color = Celestial.Ink.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(12.dp)).clickable { editingNotes = true }.padding(10.dp))
        }
        if (tags.isNotEmpty()) {
            Text("# " + tags.joinToString("  # "), style = MaterialTheme.typography.labelSmall, color = accent,
                modifier = Modifier.clickable { editingTags = true })
        }
    }

    if (editingTags) {
        var text by remember { mutableStateOf(tags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { editingTags = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(tr(app, "Tags separated by commas", "وسوم مفصولة بفواصل"), fontWeight = FontWeight.ExtraBold) },
            text = { OutlinedTextField(text, { text = it.take(800) }, shape = RoundedCornerShape(14.dp)) },
            confirmButton = { TextButton(onClick = { app.library.editFollow(slug) { it.copy(tags = text.split(',', '،').map { tag -> tag.trim().take(40) }.filter { tag -> tag.isNotEmpty() }.distinct().take(20)) }; editingTags = false }) { Text(tr(app, "Save", "حفظ"), color = Celestial.Violet, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { editingTags = false }) { Text(tr(app, "Cancel", "إلغاء")) } }
        )
    }
    if (editingNotes) {
        var text by remember { mutableStateOf(notes) }
        AlertDialog(
            onDismissRequest = { editingNotes = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(uiText("Note"), fontWeight = FontWeight.ExtraBold) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it.take(2000) }, minLines = 3, shape = RoundedCornerShape(14.dp)) },
            confirmButton = { TextButton(onClick = { app.library.editFollow(slug) { it.copy(notes = text.trim()) }; editingNotes = false }) { Text(uiText("Save"), color = Celestial.Violet, fontWeight = FontWeight.Bold) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { editingNotes = false; editingTags = true }) { Text(tr(app, "Tags", "الوسوم")) }
                    TextButton(onClick = { editingNotes = false }) { Text(uiText("Cancel")) }
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BentoSlot(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(if (active) activeColor.copy(alpha = 0.16f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(icon, null, tint = if (active) activeColor else Celestial.Ink.copy(alpha = 0.62f), modifier = Modifier.size(18.dp))
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (active) activeColor else Celestial.Ink.copy(alpha = 0.65f), maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeCell(
    number: Int, library: LibraryData, details: AnimeDetails, watched: Set<Int>, downloaded: Set<Int>, isNext: Boolean,
    accent: Color, onPlay: () -> Unit, onWatched: (Boolean) -> Unit, onWatchedUpTo: () -> Unit, onDownload: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val isWatched = number in watched
    val progress = library.progressOf(EpisodeRef(details.slug, number))?.fraction ?: 0f
    Box {
        Box(
            Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(12.dp))
                .background(
                    when {
                        isNext -> accent.copy(alpha = 0.24f)
                        isWatched -> accent.copy(alpha = 0.13f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                )
                .border(
                    width = if (isNext) 1.5.dp else 1.dp,
                    color = if (isNext) accent else Celestial.CardBorder,
                    shape = RoundedCornerShape(12.dp)
                )
                .combinedClickable(onClick = onPlay, onLongClick = { menu = true }),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "$number",
                fontWeight = if (isNext) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = when {
                    isNext -> Celestial.Ink
                    isWatched -> Celestial.Ink.copy(alpha = 0.55f)
                    else -> Celestial.Ink.copy(alpha = 0.92f)
                }
            )
            if (isWatched) Icon(Icons.Filled.Check, "Watched", Modifier.align(Alignment.TopStart).padding(4.dp).size(12.dp), tint = accent)
            if (number in downloaded) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(6.dp).clip(CircleShape).background(Celestial.Aurora))
            if (progress in 0.02f..0.98f && !isWatched) {
                OrbitalBar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp), primary = accent)
            }
        }
        EpisodeContextMenu(menu, isWatched, number, { menu = false }, onWatched, onWatchedUpTo, onDownload)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CinemaEpisodeRow(
    app: OrbitApp, number: Int, library: LibraryData, details: AnimeDetails, watched: Set<Int>, downloaded: Set<Int>,
    isNext: Boolean, accent: Color, onPlay: () -> Unit, onWatched: (Boolean) -> Unit, onWatchedUpTo: () -> Unit, onDownload: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val isWatched = number in watched
    val isDl = number in downloaded
    val progress = library.progressOf(EpisodeRef(details.slug, number))?.fraction ?: 0f
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .celestialCard(RoundedCornerShape(16.dp), borderColor = if (isNext) accent.copy(alpha = 0.65f) else Celestial.CardBorder)
                .combinedClickable(onClick = onPlay, onLongClick = { menu = true })
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.width(104.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                AsyncImage(details.banner.ifBlank { details.poster }, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.34f)), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Celestial.OnViolet, modifier = Modifier.size(18.dp))
                    }
                }
                if (progress > 0.01f) OrbitalBar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp), primary = accent)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr(app, "Episode $number", "الحلقة $number"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (isNext) {
                        Text(
                            tr(app, "UP NEXT", "التالي"),
                            fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Celestial.OnViolet,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(accent).padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    when {
                        isDl -> tr(app, "Saved offline · Ready", "محفوظ محلياً · جاهز")
                        isWatched -> tr(app, "Watched", "تمت المشاهدة")
                        progress > 0.02f -> "${(progress * 100).toInt()}% " + tr(app, "watched", "مشاهدة")
                        else -> tr(app, "Stream ready · Native", "جاهز للبث الأصلي")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isDl) Celestial.Aurora else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (isDl) Celestial.Aurora.copy(alpha = 0.16f) else Celestial.GlassLight)
                    .clickable(enabled = !isDl, onClick = onDownload),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isDl) Icons.Filled.DownloadDone else Icons.Filled.Download,
                    null,
                    tint = if (isDl) Celestial.Aurora else Celestial.Ink.copy(alpha = 0.7f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        EpisodeContextMenu(menu, isWatched, number, { menu = false }, onWatched, onWatchedUpTo, onDownload)
    }
}

@Composable
private fun EpisodeContextMenu(
    expanded: Boolean, isWatched: Boolean, number: Int, dismiss: () -> Unit,
    onWatched: (Boolean) -> Unit, onWatchedUpTo: () -> Unit, onDownload: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = dismiss) {
        DropdownMenuItem(text = { Text(if (isWatched) uiText("Mark unwatched") else uiText("Mark watched")) }, onClick = { onWatched(!isWatched); dismiss() })
        DropdownMenuItem(text = { Text("Mark watched up to $number") }, onClick = { onWatchedUpTo(); dismiss() })
        DropdownMenuItem(text = { Text(uiText("Download")) }, onClick = { onDownload(); dismiss() })
    }
}

/** A titled horizontal row of anime: wide banner cards (related) or posters (recommendations). */
@Composable
private fun TitleRow(title: String, cards: List<com.animeorbit.app.site.AnimeCard>, wide: Boolean, onOpen: (com.animeorbit.app.site.AnimeCard) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { (if (it.isMovie) "m-" else "a-") + it.slug }) { card ->
                if (wide) Column(Modifier.width(220.dp).clip(RoundedCornerShape(14.dp)).clickable { onOpen(card) }) {
                    AsyncImage(card.poster, card.title, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))
                            .border(1.dp, Celestial.CardBorder, RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                    Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp))
                    Text(if (card.isMovie) "فيلم" else card.badge ?: "أنمي", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else PosterCard(card.title, card.poster, subtitle = if (card.isMovie) "فيلم" else null, width = 120.dp) { onOpen(card) }
            }
        }
    }
}
