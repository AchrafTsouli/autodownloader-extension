package com.animeorbit.desktop.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.FeaturedAnime
import com.animeorbit.desktop.OrbitDesktop
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(app: OrbitDesktop, navigator: Navigator) {
    val progress by rememberLibrary(app.library) { data -> data.progress.values.sortedByDescending { it.updatedAt }.filter { it.fraction < 0.95f }.take(20) }
    Loader(Unit, { app.pages.home() }) { home, _ ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            if (home.featured.isNotEmpty()) item { Featured(home.featured) { navigator.open(Route.Anime(it.slug, false, it.title)) } }
            if (progress.isNotEmpty()) {
                item { SectionTitle("Continue watching", Modifier.padding(top = 16.dp)) }
                item {
                    PosterRow {
                        items(progress, key = { it.key }) { entry ->
                            PosterCard(entry.title, entry.poster, subtitle = if (entry.number > 0) "Episode ${entry.number} · ${formatTime(entry.durationMs - entry.positionMs)} left" else "Movie",
                                progress = entry.fraction, width = 170.dp) {
                                navigator.open(Route.Player(entry.ref, entry.title, entry.poster))
                            }
                        }
                    }
                }
            }
            for (row in home.rows) {
                item { SectionTitle(row.title, Modifier.padding(top = 16.dp)) }
                item {
                    PosterRow {
                        if (row.episodes.isNotEmpty()) items(row.episodes, key = { it.slug + it.number }) { episode ->
                            PosterCard(episode.title, episode.poster, subtitle = "Episode ${episode.number}", width = 170.dp) {
                                navigator.open(Route.Player(EpisodeRef(episode.slug, episode.number), episode.title, episode.poster))
                            }
                        } else items(row.anime, key = { it.slug + it.isMovie }) { anime ->
                            PosterCard(anime.title, anime.poster, badge = anime.badge, width = 170.dp) {
                                navigator.open(Route.Anime(anime.slug, anime.isMovie, anime.title, anime.poster))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The site's featured banners, one at a time, changing every 8 seconds. */
@Composable
private fun Featured(items: List<FeaturedAnime>, open: (FeaturedAnime) -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(index) { delay(8_000); index = (index + 1) % items.size }
    val current = items[index % items.size]
    Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(21f / 8f).clickable { open(current) }.pointerHoverIcon(PointerIcon.Hand)) {
        AsyncImage(current.banner, current.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE14111F)))))
        Column(Modifier.align(Alignment.BottomStart).padding(28.dp)) {
            Text(current.title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { open(current) }) { Text("Open") }
                Spacer(Modifier.width(8.dp))
                items.indices.forEach { i ->
                    Box(Modifier.width(if (i == index % items.size) 22.dp else 8.dp).height(8.dp).clip(RoundedCornerShape(50))
                        .background(if (i == index % items.size) Accent else Color(0x66FFFFFF)).clickable { index = i })
                }
            }
        }
    }
}
