package com.animeorbit.app.ui

import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
/** A poster with a title under it; [badge] sits on the top corner, [progress] under the image. */
@Composable
fun PosterCard(
    title: String,
    poster: String,
    subtitle: String? = null,
    badge: String? = null,
    progress: Float? = null,
    width: Dp? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val base = if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(base.clip(RoundedCornerShape(14.dp)).combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick?.let { action -> { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); action() } }
    )) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, Celestial.CardBorder, RoundedCornerShape(14.dp))
        ) {
            AsyncImage(
                model = poster,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (badge != null) {
                val accentBadge = badge == "NEW" || badge == "✓"
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (accentBadge) Celestial.OnViolet else Color.White,
                    modifier = Modifier
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (accentBadge) Celestial.Aurora else Celestial.GlassPhoto)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            if (progress != null && progress > 0.01f) {
                OrbitalBar(
                    progress,
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                )
            }
        }
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 7.dp))
        if (subtitle != null) {
            Text(subtitle, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(50)).background(Celestial.Violet))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).padding(start = 8.dp))
        trailing?.invoke()
    }
}

/** Loads [load] once (and again on Retry); shows a spinner, an error with Retry, or [content]. */
@Composable
fun <T> Loader(
    key: Any?,
    load: suspend () -> T,
    placeholder: @Composable () -> Unit = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Celestial.Violet) } },
    content: @Composable (T, reload: () -> Unit) -> Unit
) {
    var attempt by remember(key) { mutableIntStateOf(0) }
    var value by remember(key) { mutableStateOf<T?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key, attempt) {
        error = null
        runCatching { load() }.onSuccess { value = it }.onFailure { error = it.message ?: it.toString() }
    }
    val current = value
    when {
        current != null -> content(current) { attempt++ }
        error != null -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            Column(
                Modifier.celestialCard(RoundedCornerShape(22.dp), borderColor = Celestial.Rose.copy(alpha = 0.35f)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(uiText("Could not reach WitAnime"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(error.orEmpty(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 10.dp))
                Button(onClick = { attempt++ }, shape = RoundedCornerShape(50)) { Text(uiText("Retry")) }
            }
        }
        else -> placeholder()
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "—"
    bytes < 1_048_576 -> "${bytes / 1024} KB"
    bytes < 1_073_741_824 -> "%.1f MB".format(bytes / 1_048_576.0)
    else -> "%.2f GB".format(bytes / 1_073_741_824.0)
}

/** A pulsing placeholder shown while content loads. */
@Composable
fun Shimmer(modifier: Modifier) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f, targetValue = 0.8f, label = "alpha",
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse)
    )
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha)))
}

/** Poster-shaped placeholders for a grid that is loading. */
@Composable
fun PosterGridPlaceholder(count: Int = 9) {
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(110.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
        userScrollEnabled = false
    ) {
        items(count) {
            Column {
                Shimmer(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                Shimmer(Modifier.fillMaxWidth(0.8f).height(14.dp).padding(top = 6.dp))
            }
        }
    }
}

/** A row of poster placeholders for a home section that is loading. */
@Composable
fun PosterRowPlaceholder() {
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
        repeat(3) { Shimmer(Modifier.width(130.dp).aspectRatio(2f / 3f)) }
    }
}

/** Centered Celestial glass message with a luminous icon orb, for empty lists. */
@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        Box(
            Modifier
                .padding(bottom = 16.dp)
                .size(76.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Celestial.Violet.copy(alpha = 0.24f), Color.Transparent)))
                .border(1.dp, Celestial.Violet.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material3.Icon(icon, null, Modifier.size(34.dp), tint = Celestial.Violet)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (text.isNotBlank()) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
        action?.let { Box(Modifier.padding(top = 18.dp)) { it() } }
    }
}

/** A flat progress bar: filled part in the accent colour, a quiet track, no end dot. */
@Composable
fun OrbitProgress(fraction: Float, modifier: Modifier = Modifier) {
    OrbitalBar(fraction = fraction, modifier = modifier.height(4.dp))
}

/** True for the tab pager while a screen (anime page, player…) covers it: hidden tabs stop redrawing. */
val LocalCovered = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.State<Boolean>> { androidx.compose.runtime.mutableStateOf(false) }

/**
 * The part of the library a screen shows, redrawn only when that part changes
 * (progress is saved every few seconds while a video plays) and not at all
 * while the screen is covered.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
fun <T> rememberLibrary(app: com.animeorbit.app.OrbitApp, vararg keys: Any?, select: (com.animeorbit.app.data.LibraryData) -> T): androidx.compose.runtime.State<T> {
    val covered = LocalCovered.current
    val initial = androidx.compose.runtime.remember(*keys) { select(app.library.value) }
    return androidx.compose.runtime.produceState(initial, *arrayOf<Any?>(app, covered, *keys)) {
        androidx.compose.runtime.snapshotFlow { covered.value }
            .flatMapLatest { hidden -> if (hidden) kotlinx.coroutines.flow.emptyFlow() else app.library.state.map(select) }
            .distinctUntilChanged()
            .collect { value = it }
    }
}
