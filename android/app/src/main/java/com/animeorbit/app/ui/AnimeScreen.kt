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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
    Box(Modifier.fillMaxSize()) {
        Loader(key = route.slug + route.isMovie, load = { app.pages.anime(route.slug, route.isMovie) }) { details, _ ->
            // Keep a followed anime's episode list current whenever its page is opened.
            LaunchedEffect(details) {
                if (details.slug in app.library.value.follows) app.library.follow(details)
            }
            AnimeContent(app, navigator, details)
        }
        IconButton(onClick = { navigator.back() }, modifier = Modifier.statusBarsPadding().padding(4.dp)
            .clip(RoundedCornerShape(50)).background(Color(0x66000000))) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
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
    LaunchedEffect(details.slug, library.downloads) { downloaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.downloads.completedFor(details.slug).map { it.number }.toSet() } }
    val episodes = details.episodes
    var newestFirst by rememberSaveable { mutableStateOf(false) }
    var showSynopsis by remember { mutableStateOf(false) }
    var confirmDownload by remember { mutableStateOf<List<Int>?>(null) }

    // The next episode to watch: after the furthest watched one, else the first unwatched.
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
        columns = GridCells.Adaptive(64.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

        item(span = full) { Header(details) }

        item(span = full) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val resume = if (details.isMovie) library.progressOf(EpisodeRef(details.slug, null)) else nextEpisode?.let { library.progressOf(EpisodeRef(details.slug, it)) }
                    Button(onClick = { play(if (details.isMovie) null else nextEpisode ?: episodes.firstOrNull()) },
                        enabled = details.isMovie || episodes.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Text(when {
                            details.isMovie -> if (resume != null) "Resume movie" else "Play movie"
                            nextEpisode == null -> "Watch again"
                            resume != null -> "Resume E$nextEpisode"
                            watched.isEmpty() -> "Play E$nextEpisode"
                            else -> "Next: E$nextEpisode"
                        })
                    }
                    LibraryButton(app, details, follow?.status)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val unwatched = if (details.isMovie) listOf(0) else episodes.filter { it !in watched && it !in downloaded }
                    OutlinedButton(onClick = { confirmDownload = unwatched }, enabled = unwatched.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Download, null)
                        Text(if (details.isMovie) " Download" else " Download unwatched (${unwatched.size})")
                    }
                    details.trailer?.let { id ->
                        OutlinedButton(onClick = {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.youtube.com/watch?v=$id")))
                        }) { Icon(Icons.Filled.Movie, null); Text(uiText(" Trailer")) }
                    }
                }
                if (follow != null) FollowEditor(app, details.slug, follow.status, follow.rating, follow.notes, follow.notify)
                if (details.genres.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        details.genres.forEach { genre ->
                            // Opens Browse filtered by this genre, when the site's filter offers it.
                            val value = com.animeorbit.app.site.BrowseOptions.genreValue(genre)
                            AssistChip(enabled = value != null, onClick = {
                                if (value != null) {
                                    app.ui.showBrowse(com.animeorbit.app.site.BrowseFilters(movies = details.isMovie, genres = setOf(value)))
                                    navigator.open(Route.Browse)
                                }
                            }, label = { Text(genre) })
                        }
                    }
                }
                if (details.synopsis.isNotBlank()) {
                    Text(details.synopsis, maxLines = if (showSynopsis) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clickable { showSynopsis = !showSynopsis })
                }
                if (details.info.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        details.info.take(10).forEach { (label, value) ->
                            Column { Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                HorizontalDivider()
            }
        }

        // The franchise: other seasons, movies, specials.
        if (details.related.isNotEmpty()) item(span = full) {
            TitleRow("Seasons & related", details.related, wide = true) { card ->
                navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
            }
        }

        if (!details.isMovie) {
            item(span = full) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Episodes · ${episodes.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { newestFirst = !newestFirst }) { Icon(Icons.Filled.SwapVert, null); Text(if (newestFirst) " Newest" else " Oldest") }
                }
            }
            if (ranges.size > 1) item(span = full) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ranges.indices.toList()) { index ->
                        FilterChip(selected = index == rangeIndex, onClick = { rangeIndex = index },
                            label = { Text("${ranges[index].first()}–${ranges[index].last()}") })
                    }
                }
            }
            items(shown, key = { it }) { number ->
                EpisodeCell(number, library, details, watched, downloaded, isNext = number == nextEpisode,
                    onPlay = { play(number) },
                    onWatched = { app.library.setWatched(details.slug, listOf(number), it) },
                    onWatchedUpTo = { app.library.setWatched(details.slug, episodes.filter { e -> e <= number }, true) },
                    onDownload = { download(listOf(number)) })
            }
            if (episodes.isEmpty()) item(span = full) { Text(uiText("No episodes listed yet."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }

        if (details.recommended.isNotEmpty()) item(span = full) {
            Column(Modifier.padding(top = 16.dp)) {
                TitleRow("You may also like", details.recommended, wide = false) { card ->
                    navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster))
                }
            }
        }
    }

    confirmDownload?.let { numbers ->
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            title = { Text("Download ${if (details.isMovie) "this movie" else "${numbers.size} episodes"}?") },
            text = { Text("Files are saved to Movies/Anime Orbit/${details.title}. Quality: ${library.settings.quality} (lower if unavailable).") },
            confirmButton = { TextButton(onClick = { download(numbers); confirmDownload = null }) { Text(uiText("Download")) } },
            dismissButton = { TextButton(onClick = { confirmDownload = null }) { Text(uiText("Cancel")) } }
        )
    }
}

@Composable
private fun Header(details: AnimeDetails) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bannerHeight = maxWidth * 9f / 16f
        AsyncImage(details.banner, null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(bannerHeight).clip(RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)))
        Box(Modifier.fillMaxWidth().height(bannerHeight).background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background))))
        // The poster overlaps the banner's lower edge; the box grows to fit the title, so nothing below overlaps it.
        Row(Modifier.padding(top = bannerHeight - 72.dp), verticalAlignment = Alignment.Bottom) {
            AsyncImage(details.poster, details.title, contentScale = ContentScale.Crop,
                modifier = Modifier.width(96.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.padding(start = 12.dp, bottom = 4.dp)) {
                Text(details.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                details.altTitle?.takeIf { it != details.title }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                details.episodeCount?.let { Text("$it episodes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

/** "Follow" asks where the anime goes in the library; when followed, the same sheet moves or removes it. */
@Composable
private fun LibraryButton(app: OrbitApp, details: AnimeDetails, status: String?) {
    var open by remember { mutableStateOf(false) }
    if (status != null) FilledTonalButton(onClick = { open = true }) { Icon(Icons.Filled.Check, null); Text(" $status") }
    else OutlinedButton(onClick = { open = true }) { Text(uiText("＋ Follow")) }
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
        title = { Text(if (current == null) "Add to library" else "Move in library") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                STATUSES.forEach { status ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(status, status == "Completed" && markAll) }
                        .background(if (status == current) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(status, style = MaterialTheme.typography.titleSmall)
                            Text(STATUS_HELP[status].orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (status == current) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (!details.isMovie && details.episodes.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = markAll, onCheckedChange = { markAll = it })
                    Text("Completed marks all ${details.episodes.size} episodes watched", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { onRemove?.let { TextButton(onClick = it) { Text(uiText("Remove from library"), color = MaterialTheme.colorScheme.error) } } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText("Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FollowEditor(app: OrbitApp, slug: String, status: String, rating: Int, notes: String, notify: Boolean) {
    var ratingMenu by remember { mutableStateOf(false) }
    var editingNotes by remember { mutableStateOf(false) }
    val follow = app.library.value.follows[slug]
    var editingTags by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = follow?.favorite == true, onClick = { app.library.editFollow(slug) { it.copy(favorite = !it.favorite) } }, label = { Text(tr(app, "Favorite", "المفضلة")) })
        AssistChip(onClick = { editingTags = true }, label = { Text(follow?.tags?.joinToString(", ")?.takeIf { it.isNotEmpty() } ?: tr(app, "Tags", "الوسوم")) })
        Box {
            AssistChip(onClick = { ratingMenu = true }, label = { Text(if (rating > 0) "★ $rating/10" else "Rate") },
                leadingIcon = { Icon(Icons.Filled.Star, null, Modifier.size(16.dp)) })
            DropdownMenu(expanded = ratingMenu, onDismissRequest = { ratingMenu = false }) {
                (10 downTo 0).forEach { r -> DropdownMenuItem(text = { Text(if (r == 0) "No rating" else "★ $r") },
                    onClick = { app.library.editFollow(slug) { it.copy(rating = r) }; ratingMenu = false }) }
            }
        }
        FilterChip(selected = notify, onClick = { app.library.editFollow(slug) { it.copy(notify = !notify) } },
            label = { Text(if (notify) "Alerts on" else "Alerts off") })
        AssistChip(onClick = { editingNotes = true }, label = { Text(if (notes.isBlank()) "Add note" else "Note") })
    }
    if (editingTags) {
        var text by remember { mutableStateOf(follow?.tags?.joinToString(", ").orEmpty()) }
        AlertDialog(onDismissRequest = { editingTags = false }, title = { Text(tr(app, "Tags separated by commas", "وسوم مفصولة بفواصل")) },
            text = { OutlinedTextField(text, { text = it.take(800) }) },
            confirmButton = { TextButton(onClick = { app.library.editFollow(slug) { it.copy(tags = text.split(',', '،').map { tag -> tag.trim().take(40) }.filter { tag -> tag.isNotEmpty() }.distinct().take(20)) }; editingTags = false }) { Text(tr(app, "Save", "حفظ")) } },
            dismissButton = { TextButton(onClick = { editingTags = false }) { Text(tr(app, "Cancel", "إلغاء")) } })
    }
    if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (editingNotes) {
        var text by remember { mutableStateOf(notes) }
        AlertDialog(
            onDismissRequest = { editingNotes = false },
            title = { Text(uiText("Note")) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it.take(2000) }, minLines = 3) },
            confirmButton = { TextButton(onClick = { app.library.editFollow(slug) { it.copy(notes = text.trim()) }; editingNotes = false }) { Text(uiText("Save")) } },
            dismissButton = { TextButton(onClick = { editingNotes = false }) { Text(uiText("Cancel")) } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeCell(
    number: Int, library: LibraryData, details: AnimeDetails, watched: Set<Int>, downloaded: Set<Int>, isNext: Boolean,
    onPlay: () -> Unit, onWatched: (Boolean) -> Unit, onWatchedUpTo: () -> Unit, onDownload: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val isWatched = number in watched
    val progress = library.progressOf(EpisodeRef(details.slug, number))?.fraction ?: 0f
    val colors = MaterialTheme.colorScheme
    Box {
        Box(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(10.dp))
                .background(if (isWatched) colors.primary.copy(alpha = 0.28f) else colors.surfaceContainerHigh)
                .then(if (isNext) Modifier.border(2.dp, colors.primary, RoundedCornerShape(10.dp)) else Modifier)
                .combinedClickable(onClick = onPlay, onLongClick = { menu = true }),
            contentAlignment = Alignment.Center
        ) {
            Text("$number", fontWeight = if (isNext) FontWeight.Bold else FontWeight.Normal,
                color = if (isWatched) colors.onSurfaceVariant else colors.onSurface)
            if (isWatched) Icon(Icons.Filled.Check, "Watched", Modifier.align(Alignment.TopStart).padding(3.dp).size(13.dp), tint = colors.primary)
            if (number in downloaded) Icon(Icons.Filled.DownloadDone, "Downloaded", Modifier.align(Alignment.TopEnd).padding(3.dp).size(12.dp), tint = colors.secondary)
            if (progress in 0.02f..0.98f && !isWatched) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp).background(colors.primary))
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(if (isWatched) "Mark unwatched" else "Mark watched") }, onClick = { onWatched(!isWatched); menu = false })
            DropdownMenuItem(text = { Text("Mark watched up to $number") }, onClick = { onWatchedUpTo(); menu = false })
            DropdownMenuItem(text = { Text(uiText("Download")) }, onClick = { onDownload(); menu = false })
        }
    }
}

/** A titled horizontal row of anime: wide banner cards (related) or posters (recommendations). */
@Composable
private fun TitleRow(title: String, cards: List<com.animeorbit.app.site.AnimeCard>, wide: Boolean, onOpen: (com.animeorbit.app.site.AnimeCard) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { (if (it.isMovie) "m-" else "a-") + it.slug }) { card ->
                if (wide) Column(Modifier.width(220.dp).clip(RoundedCornerShape(12.dp)).clickable { onOpen(card) }) {
                    AsyncImage(card.poster, card.title, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                    Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 6.dp))
                    Text(if (card.isMovie) "فيلم" else card.badge ?: "أنمي", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else PosterCard(card.title, card.poster, subtitle = if (card.isMovie) "فيلم" else null, width = 120.dp) { onOpen(card) }
            }
        }
    }
}
