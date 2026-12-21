package com.animeorbit.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.data.STATUSES
import com.animeorbit.app.site.AnimeDetails
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.desktop.OrbitDesktop

@Composable
fun AnimeScreen(app: OrbitDesktop, navigator: Navigator, route: Route.Anime) {
    Loader(route, { app.pages.anime(route.slug, route.isMovie) }) { details, _ ->
        // Keeps the followed copy's episode list current, so new-episode counts and "next" stay right.
        androidx.compose.runtime.LaunchedEffect(details) {
            if (app.library.value.follows.containsKey(details.slug)) app.library.follow(details)
        }
        AnimeContent(app, navigator, details)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AnimeContent(app: OrbitDesktop, navigator: Navigator, details: AnimeDetails) {
    val data by rememberLibrary(app.library, details.slug) { it }
    val follow = data.follows[details.slug]
    val watched = data.watched[details.slug].orEmpty()
    val numbers = if (details.isMovie) listOf(0) else details.episodes
    fun play(number: Int) {
        val ref = EpisodeRef(details.slug, number.takeIf { !details.isMovie })
        navigator.open(Route.Player(ref, details.title, details.poster))
    }
    // Resume where you were, or the first unwatched episode.
    val resume = data.progress.values.filter { it.slug == details.slug && it.fraction < 0.95f }.maxByOrNull { it.updatedAt }
    val nextUp = resume?.number ?: numbers.firstOrNull { it !in watched } ?: numbers.firstOrNull()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Box(Modifier.fillMaxWidth().heightIn(max = 360.dp).aspectRatio(3.2f)) {
                AsyncImage(details.banner.ifEmpty { details.poster }, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x3314111F), Color(0xFF14111F)))))
            }
        }
        item {
            Row(Modifier.padding(horizontal = 32.dp).padding(top = 0.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                AsyncImage(details.poster, details.title, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(220.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
                Column(Modifier.weight(1f).widthIn(max = 980.dp)) {
                    Text(details.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    details.altTitle?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        details.genres.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
                    }
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (nextUp != null) Button(onClick = { play(nextUp) }) {
                            Icon(Icons.Filled.PlayArrow, null)
                            Spacer(Modifier.width(6.dp))
                            Text(when {
                                details.isMovie -> if (resume != null) "Resume movie" else "Play movie"
                                resume != null -> "Resume episode $nextUp"
                                else -> "Play episode $nextUp"
                            })
                        }
                        FollowButton(app, details, follow?.status)
                        if (follow != null) OutlinedButton(onClick = { app.library.editFollow(details.slug) { it.copy(favorite = !it.favorite) } }) {
                            Icon(if (follow.favorite) Icons.Filled.Star else Icons.Filled.StarBorder, null)
                            Spacer(Modifier.width(6.dp)); Text(if (follow.favorite) "Favorite" else "Add to favorites")
                        }
                    }
                    if (details.synopsis.isNotBlank()) Text(details.synopsis, style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f), modifier = Modifier.padding(top = 18.dp))
                    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        details.info.forEach { (k, v) ->
                            Column { Text(k, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
        if (!details.isMovie) {
            item {
                SectionTitle("Episodes (${details.episodes.size})", Modifier.padding(top = 24.dp).padding(horizontal = 8.dp)) {
                    if (details.episodes.isNotEmpty()) TextButton(onClick = {
                        if (follow == null) app.library.follow(details)
                        app.library.setWatched(details.slug, details.episodes, watched.size < details.episodes.size)
                    }) {
                        Icon(Icons.Filled.DoneAll, null); Spacer(Modifier.width(6.dp))
                        Text(if (watched.containsAll(details.episodes)) "Mark all unwatched" else "Mark all watched")
                    }
                }
            }
            item {
                if (details.episodes.isEmpty()) Text("No episodes listed yet.", Modifier.padding(horizontal = 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.padding(horizontal = 32.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    details.episodes.forEach { number ->
                        val progress = data.progress["${details.slug}/$number"]
                        EpisodeTile(number, number in watched, progress?.fraction, current = number == nextUp,
                            onClick = { play(number) },
                            onToggle = { app.library.setWatched(EpisodeRef(details.slug, number), number !in watched) })
                    }
                }
                Text("Right-click an episode to mark it watched or unwatched.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
            }
        }
        if (details.related.isNotEmpty()) {
            item { SectionTitle("Seasons & related", Modifier.padding(top = 24.dp).padding(horizontal = 8.dp)) }
            item { PosterRow { items(details.related, key = { "r" + it.slug + it.isMovie }) { card -> PosterCard(card.title, card.poster, badge = card.badge, width = 150.dp) { navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster)) } } } }
        }
        if (details.recommended.isNotEmpty()) {
            item { SectionTitle("You may also like", Modifier.padding(top = 24.dp).padding(horizontal = 8.dp)) }
            item { PosterRow { items(details.recommended, key = { "m" + it.slug + it.isMovie }) { card -> PosterCard(card.title, card.poster, badge = card.badge, width = 150.dp) { navigator.open(Route.Anime(card.slug, card.isMovie, card.title, card.poster)) } } } }
        }
    }
}

@Composable
private fun FollowButton(app: OrbitDesktop, details: AnimeDetails, status: String?) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (status == null) Button(onClick = { app.library.follow(details) }) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Follow")
        } else OutlinedButton(onClick = { open = true }) {
            Icon(Icons.Filled.Check, null); Spacer(Modifier.width(6.dp)); Text(status)
        }
        DropdownMenu(open, { open = false }) {
            STATUSES.forEach { s -> DropdownMenuItem(text = { Text(s) }, onClick = { open = false; app.library.setStatus(details.slug, s) }) }
            DropdownMenuItem(text = { Text("Remove from library", color = MaterialTheme.colorScheme.error) }, onClick = { open = false; app.library.unfollow(details.slug) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeTile(number: Int, watched: Boolean, progress: Float?, current: Boolean, onClick: () -> Unit, onToggle: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier.size(width = 76.dp, height = 56.dp).clip(RoundedCornerShape(10.dp))
                .background(if (watched) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceVariant)
                .then(if (current) Modifier.border(2.dp, Accent, RoundedCornerShape(10.dp)) else Modifier)
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .onRightClick { menu = true }
                .pointerHoverIcon(PointerIcon.Hand),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Text("$number", fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = if (watched) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (watched) Icon(Icons.Filled.Check, "Watched", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
            else if (progress != null && progress > 0.01f) OrbitProgress(progress, Modifier.padding(top = 6.dp).width(48.dp).height(3.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Play") }, onClick = { menu = false; onClick() })
            DropdownMenuItem(text = { Text(if (watched) "Mark unwatched" else "Mark watched") }, onClick = { menu = false; onToggle() })
        }
    }
}

/** Right mouse button: opens the episode's menu. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Modifier.onRightClick(action: () -> Unit): Modifier =
    onPointerEvent(PointerEventType.Press) { event -> if (event.buttons.isSecondaryPressed) action() }
