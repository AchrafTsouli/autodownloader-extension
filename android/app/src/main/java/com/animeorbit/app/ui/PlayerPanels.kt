package com.animeorbit.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.Settings
import com.animeorbit.app.player.NativeServers
import com.animeorbit.app.player.SleepTimer
import com.animeorbit.app.site.SiteSource
import kotlinx.coroutines.delay

internal val Accent = Color(0xFFB69DF8)

/** Sleep-timer button for the player bar; tinted, with minutes left, while a timer runs. */
@Composable
fun SleepIcon(app: OrbitApp, onClick: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(SleepTimer.endsAt) { while (SleepTimer.endsAt != null) { now = System.currentTimeMillis(); delay(15_000) } }
    IconButton(onClick = onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Bedtime, tr(app, "Sleep timer", "مؤقت النوم"), tint = if (SleepTimer.active) Accent else Color.White)
            SleepTimer.minutesLeft(now)?.let { Text("$it", color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 8.dp, y = 6.dp)) }
        }
    }
}

/** Off / end of episode / 15–60 minutes. End of episode needs the app's own player (it knows when the video ends). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepSheet(app: OrbitApp, endOfEpisodeAvailable: Boolean, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr(app, "Sleep timer", "مؤقت النوم"), style = MaterialTheme.typography.titleLarge)
            Text(when {
                SleepTimer.endOfEpisode -> tr(app, "Stops at the end of this episode", "يتوقف في نهاية هذه الحلقة")
                SleepTimer.endsAt != null -> tr(app, "Stops in ${SleepTimer.minutesLeft()} min", "يتوقف خلال ${SleepTimer.minutesLeft()} دقيقة")
                else -> tr(app, "Pause playback after a while. Applies across episodes.", "إيقاف التشغيل بعد مدة. يسري على الحلقات التالية.")
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            @Composable fun option(label: String, selected: Boolean, action: () -> Unit) =
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { action(); dismiss() }.padding(vertical = 12.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected, onClick = null); Text(label, Modifier.padding(start = 12.dp))
                }
            option(tr(app, "Off", "إيقاف"), !SleepTimer.active) { SleepTimer.clear() }
            if (endOfEpisodeAvailable) option(tr(app, "End of this episode", "نهاية هذه الحلقة"), SleepTimer.endOfEpisode) { SleepTimer.setEndOfEpisode() }
            listOf(15, 30, 45, 60).forEach { minutes ->
                option(tr(app, "$minutes minutes", "$minutes دقيقة"), false) { SleepTimer.set(minutes) }
            }
            if (!endOfEpisodeAvailable) Text(tr(app, "In the embedded player the timer closes the player.", "في المشغل المضمن يغلق المؤقت المشغل."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** End-of-episode card: poster, next episode, a countdown bar, Play now / Cancel. */
@Composable
fun UpNextCard(app: OrbitApp, poster: String, title: String, episode: Int, seconds: Int, total: Int, modifier: Modifier,
               onPlay: () -> Unit, onCancel: () -> Unit) {
    Surface(modifier.widthIn(max = 380.dp), shape = RoundedCornerShape(16.dp), color = Color(0xEE16131F), contentColor = Color.White, tonalElevation = 6.dp) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 64.dp, height = 90.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(tr(app, "Up next", "التالي"), style = MaterialTheme.typography.labelMedium, color = Accent)
                Text("$title · E$episode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { if (total > 0) 1f - seconds.toFloat() / total else 1f }, color = Accent,
                    trackColor = Color(0x33FFFFFF), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onPlay, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Text(tr(app, " Play · ${seconds}s", " تشغيل · ${seconds}ث"))
                    }
                    TextButton(onClick = onCancel) { Text(tr(app, "Cancel", "إلغاء"), color = Color.White) }
                }
            }
        }
    }
}

/**
 * Quality, dub preference and every server of this episode. Each server says
 * whether it plays in the app's own player (Native), only in the provider's
 * page (Web), or has not been tried yet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesSheet(app: OrbitApp, settings: Settings, sources: List<SiteSource>, current: SiteSource?, enabled: Boolean,
                 dismiss: () -> Unit, pick: (SiteSource) -> Unit, refresh: () -> Unit) {
    // Fully open and scrollable: in landscape a half-open sheet hid the server list.
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Servers", "السيرفرات"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                // Forget what was learned, so every server is tested natively again (after app updates).
                if (settings.nativeScores.isNotEmpty()) TextButton(onClick = { app.library.settings { it.copy(nativeScores = emptyMap()) } }) {
                    Text(tr(app, "Re-test", "إعادة الاختبار"))
                }
                TextButton(onClick = refresh) { Text(tr(app, "Refresh", "تحديث")) }
            }
            if (sources.isEmpty()) Text(tr(app, "No servers loaded yet.", "لم يتم تحميل السيرفرات بعد."))
            sources.forEach { source ->
                val playing = current?.token == source.token
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled) { pick(source) }
                    .padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (playing) "▶ " else "") + source.label, Modifier.weight(1f), fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal)
                    Text("${source.quality} · ${source.version}/${source.lang}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    val (label, color) = when (NativeServers.status(source.label, settings)) {
                        "native" -> tr(app, "Native ✓", "أصلي ✓") to Color(0xFF7BD88F)
                        "web" -> tr(app, "Web", "ويب") to Color(0xFFB0B0B0)
                        "failed-once" -> tr(app, "Failed once", "فشل مرة") to Color(0xFFE0B060)
                        else -> tr(app, "Not tried", "لم يُجرَّب") to Accent
                    }
                    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f), contentColor = color) {
                        Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
            Text(tr(app, "Native: resume, gestures, progress, auto-next, downloads. Web: the provider's own player. New servers are tested natively once and remembered.",
                "أصلي: استئناف وإيماءات وتقدم وتشغيل تلقائي وتحميل. ويب: مشغل المزود. السيرفرات الجديدة تُجرَّب مرة وتُحفظ النتيجة."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Text(tr(app, "Quality", "الجودة"), style = MaterialTheme.typography.titleMedium)
            ChoiceRow(listOf("Auto", "4K", "FHD", "HD", "SD"), settings.quality, { it }) { q -> app.library.settings { it.copy(quality = q) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Never exceed selected quality", "عدم تجاوز الجودة المختارة"), Modifier.weight(1f))
                Switch(settings.qualityCeiling, { value -> app.library.settings { it.copy(qualityCeiling = value) } })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Prefer dubbed", "تفضيل المدبلج"), Modifier.weight(1f))
                Switch(settings.preferDub, { value -> app.library.settings { it.copy(preferDub = value) } })
            }
        }
    }
}
