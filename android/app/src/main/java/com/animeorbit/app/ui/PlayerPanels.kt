package com.animeorbit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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

internal val Accent = Celestial.Violet

/** Sleep-timer button for the player bar; tinted, with minutes left, while a timer runs. */
@Composable
fun SleepIcon(app: OrbitApp, onClick: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(SleepTimer.endsAt) { while (SleepTimer.endsAt != null) { now = System.currentTimeMillis(); delay(15_000) } }
    IconButton(onClick = onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Bedtime, tr(app, "Sleep timer", "مؤقت النوم"), tint = if (SleepTimer.active) Celestial.Violet else Color.White)
            SleepTimer.minutesLeft(now)?.let { Text("$it", color = Celestial.Amber, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 8.dp, y = 6.dp)) }
        }
    }
}

/** Off / end of episode / 15–60 minutes — Celestial glass bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepSheet(app: OrbitApp, endOfEpisodeAvailable: Boolean, dismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Celestial.Violet.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Bedtime, null, tint = Celestial.Violet, modifier = Modifier.size(18.dp))
                }
                Column {
                    Text(tr(app, "Sleep timer", "مؤقت النوم"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(when {
                        SleepTimer.endOfEpisode -> tr(app, "Stops at the end of this episode", "يتوقف في نهاية هذه الحلقة")
                        SleepTimer.endsAt != null -> tr(app, "Stops in ${SleepTimer.minutesLeft()} min", "يتوقف خلال ${SleepTimer.minutesLeft()} دقيقة")
                        else -> tr(app, "Pause playback after a while. Applies across episodes.", "إيقاف التشغيل بعد مدة. يسري على الحلقات التالية.")
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            @Composable fun option(label: String, selected: Boolean, action: () -> Unit) =
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(
                            RoundedCornerShape(14.dp),
                            borderColor = if (selected) Celestial.Violet else Celestial.CardBorder
                        )
                        .clickable { action(); dismiss() }
                        .padding(vertical = 10.dp, horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Celestial.Violet else Celestial.Ink, modifier = Modifier.padding(start = 10.dp))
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

/** Frosted glass end-of-episode card: poster, next episode, orbital countdown bar, Play now / Cancel. */
@Composable
fun UpNextCard(app: OrbitApp, poster: String, title: String, episode: Int, seconds: Int, total: Int, modifier: Modifier,
               onPlay: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier
            .widthIn(max = 360.dp)
            .celestialGlass(RoundedCornerShape(20.dp), borderColor = Celestial.Violet.copy(alpha = 0.45f), fill = Celestial.GlassPhoto)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(poster, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 62.dp, height = 86.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(tr(app, "UP NEXT", "التالي"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = Celestial.Violet)
            Text("$title · E$episode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            OrbitalBar(
                fraction = if (total > 0) 1f - seconds.toFloat() / total else 1f,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(4.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onPlay, shape = RoundedCornerShape(50), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Text(tr(app, " Play · ${seconds}s", " تشغيل · ${seconds}ث"))
                }
                TextButton(onClick = onCancel) { Text(tr(app, "Cancel", "إلغاء"), color = Color.White.copy(alpha = 0.8f)) }
            }
        }
    }
}

/**
 * Quality, dub preference and every server of this episode — Celestial glass sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesSheet(app: OrbitApp, settings: Settings, sources: List<SiteSource>, current: SiteSource?, enabled: Boolean,
                 dismiss: () -> Unit, pick: (SiteSource) -> Unit, refresh: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Servers", "السيرفرات"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                if (settings.nativeScores.isNotEmpty()) TextButton(onClick = { app.library.settings { it.copy(nativeScores = emptyMap()) } }) {
                    Text(tr(app, "Re-test", "إعادة الاختبار"))
                }
                TextButton(onClick = refresh) { Text(tr(app, "Refresh", "تحديث")) }
            }
            if (sources.isEmpty()) Text(tr(app, "No servers loaded yet.", "لم يتم تحميل السيرفرات بعد."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            sources.forEach { source ->
                val playing = current?.token == source.token
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(
                            RoundedCornerShape(14.dp),
                            borderColor = if (playing) Celestial.Violet else Celestial.CardBorder
                        )
                        .clickable(enabled = enabled) { pick(source) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        (if (playing) "▶ " else "") + source.label,
                        Modifier.weight(1f),
                        fontWeight = if (playing) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (playing) Celestial.Violet else Celestial.Ink
                    )
                    Text("${source.quality} · ${source.version}/${source.lang}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    val (label, color) = when (NativeServers.status(source.label, settings)) {
                        "native" -> tr(app, "Native ✓", "أصلي ✓") to Celestial.Aurora
                        "web" -> tr(app, "Unavailable", "غير متاح") to Color(0xFFB0B0B0)
                        "failed-once" -> tr(app, "Failed once", "فشل مرة") to Celestial.Amber
                        else -> tr(app, "Not tried", "لم يُجرَّب") to Celestial.Violet
                    }
                    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f), contentColor = color) {
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
            Text(tr(app, "Episodes play in Anime Orbit. If a server is unavailable, select another one.",
                "يتم تشغيل الحلقات داخل أنمي أوربت. إذا لم يتوفر السيرفر، اختر سيرفرًا آخر."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(color = Celestial.CardBorder)
            Text(tr(app, "Quality", "الجودة"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            ChoiceRow(listOf("Auto", "4K", "FHD", "HD", "SD"), settings.quality, { it }) { q -> app.library.settings { it.copy(quality = q) } }
            Column(Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 4.dp)) {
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
}
