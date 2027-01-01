package com.animeorbit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.download.FileStatus
import com.animeorbit.app.site.EpisodeRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What a row shows, the same way for a saved stream and a host file. */
private data class RowState(val line: String, val progress: Float?, val playable: Boolean, val failed: Boolean)

private fun rowState(app: OrbitApp, record: DownloadRecord, file: FileStatus?): RowState {
    if (record.isStream) return when (record.state) {
        "done" -> RowState(tr(app, "Saved in app · ${formatBytes(record.bytes)} · ${record.quality}", "محفوظ بالتطبيق · ${formatBytes(record.bytes)} · ${record.quality}"), null, true, false)
        "missing" -> RowState(tr(app, "Saved media is missing", "ملف الفيديو مفقود"), null, false, true)
        "failed" -> RowState(tr(app, "Failed: ${record.error.take(80)}", "فشل: ${record.error.take(80)}"), null, false, true)
        "downloading" -> RowState("${record.percent.toInt()}% · ${formatBytes(record.bytes)} · ${record.quality}", record.percent / 100f, false, false)
        else -> RowState(tr(app, "Waiting to start · ${record.quality}", "بانتظار البدء · ${record.quality}"), -1f, false, false)
    }
    return when {
        file == null -> RowState(tr(app, "Removed from phone downloads", "أُزيل من تنزيلات الهاتف"), null, false, true)
        file.done -> RowState(tr(app, "In Movies/Anime Orbit · ${formatBytes(file.total)} · ${record.host} ${record.quality}", "في المعرض · ${formatBytes(file.total)} · ${record.host} ${record.quality}"), null, true, false)
        file.failed -> RowState(tr(app, "Failed (${file.reason}) · ${record.host}", "فشل (${file.reason}) · ${record.host}"), null, false, true)
        file.paused -> RowState(tr(app, "Paused, waiting for network · ${formatBytes(file.downloaded)}", "متوقف، بانتظار الشبكة · ${formatBytes(file.downloaded)}"), -1f, false, false)
        else -> RowState(tr(app, "${formatBytes(file.downloaded)} of ${formatBytes(file.total)} · ${record.host}", "${formatBytes(file.downloaded)} من ${formatBytes(file.total)} · ${record.host}"),
            if (file.total > 0) file.downloaded / file.total.toFloat() else -1f, false, false)
    }
}

@Composable
fun DownloadsScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val queued by app.downloads.jobs.collectAsState()
    var files by remember { mutableStateOf<Map<Long, FileStatus>>(emptyMap()) }
    var deleting by remember { mutableStateOf<DownloadRecord?>(null) }
    var confirmCleanWatched by remember { mutableStateOf(false) }

    val covered by LocalCovered.current
    LaunchedEffect(library.downloads.map { it.id }, covered) {
        if (covered) return@LaunchedEffect
        val ids = library.downloads.filter { !it.isStream }.map { it.id }
        if (ids.isEmpty()) return@LaunchedEffect
        while (true) {
            files = withContext(Dispatchers.IO) { app.downloads.status(ids) }
            delay(1_000)
        }
    }

    val watchedDownloads = remember(library.downloads, library.watched, files) {
        library.downloads.filter { r ->
            val ready = if (r.isStream) r.state == "done" else files[r.id]?.done == true
            ready && library.isWatched(EpisodeRef(r.slug, r.number.takeIf { it > 0 }))
        }
    }
    val watchedBytes = remember(watchedDownloads, files) {
        watchedDownloads.sumOf { r -> if (r.isStream) r.bytes else (files[r.id]?.total ?: r.bytes) }
    }

    Box(Modifier.fillMaxSize()) {
        CelestialAuraBackdrop(PosterAura(primary = Celestial.Aurora), Modifier.fillMaxWidth().height(210.dp), intensity = 0.22f)
        if (library.downloads.isEmpty() && queued.isEmpty()) {
            EmptyState(
                Icons.Filled.Download,
                tr(app, "Offline Vault is empty", "خزنة التحميلات فارغة"),
                tr(app, "Open any anime and tap Download. Episodes are saved for watching offline.", "افتح أي أنمي واضغط تحميل لحفظ الحلقات والمشاهدة بدون إنترنت.")
            )
        } else {
            val rows = library.downloads.map { it to rowState(app, it, files[it.id]) }
            val active = rows.filter { !it.second.playable && !it.second.failed }
            val done = rows.filter { it.second.playable }
            val failed = rows.filter { it.second.failed }
            val totalBytes = remember(library.downloads, files) {
                library.downloads.sumOf { r -> if (r.isStream) r.bytes else (files[r.id]?.total ?: r.bytes) }
            }

            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 124.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                // Offline Vault Bento Summary
                item(key = "vault-bento") {
                    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VaultStat(tr(app, "Ready", "جاهزة"), "${done.size}", Celestial.Aurora, Modifier.weight(1f))
                        VaultStat(tr(app, "Active", "قيد التحميل"), "${active.size + queued.size}", Celestial.Violet, Modifier.weight(1f))
                        VaultStat(tr(app, "Vault Size", "الحجم"), formatBytes(totalBytes), Celestial.Amber, Modifier.weight(1f))
                    }
                }

                // One-tap Vault Cleaner for already-watched episodes
                if (watchedDownloads.isNotEmpty()) {
                    item(key = "vault-cleaner") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .celestialCard(RoundedCornerShape(16.dp), borderColor = Celestial.Amber.copy(alpha = 0.4f))
                                .clickable { confirmCleanWatched = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(Celestial.Amber.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.CleaningServices, null, tint = Celestial.Amber, modifier = Modifier.size(18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    tr(app, "Clean ${watchedDownloads.size} watched download${if (watchedDownloads.size > 1) "s" else ""}",
                                        "تنظيف ${watchedDownloads.size} حلقات تمت مشاهدتها"),
                                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold
                                )
                                Text(
                                    tr(app, "Free up ${formatBytes(watchedBytes)} of storage", "توفير ${formatBytes(watchedBytes)} من المساحة"),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(tr(app, "Clean", "تنظيف"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, color = Celestial.Amber)
                        }
                    }
                }

                if (queued.isNotEmpty()) {
                    item { SectionLabel(tr(app, "Preparing", "جارٍ التجهيز"), Celestial.Amber) }
                    items(queued, key = { "q-" + it.id }) { job ->
                        Column(
                            Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(18.dp)).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "${job.title}${job.ref.number?.let { " · الحلقة $it" } ?: ""}",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
                            )
                            if (job.error.isNotEmpty()) {
                                Text(job.error, style = MaterialTheme.typography.bodySmall, color = Celestial.Rose)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { app.downloads.retry(job) }) { Text(tr(app, "Retry", "إعادة المحاولة")) }
                                    TextButton(onClick = { app.downloads.finish(job) }) { Text(uiText("Cancel")) }
                                }
                            } else {
                                LinearProgressIndicator(
                                    color = Celestial.Amber, trackColor = Celestial.CardBorder,
                                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50))
                                )
                            }
                        }
                    }
                }

                if (active.isNotEmpty()) item { SectionLabel(tr(app, "Downloading", "قيد التحميل"), Celestial.Violet) }
                items(active, key = { it.first.id }) { (record, state) ->
                    DownloadRow(record, state, onPlay = {}, onRetry = {}, onDelete = { deleting = record })
                }

                if (done.isNotEmpty()) item { SectionLabel(tr(app, "Ready to watch", "جاهز للمشاهدة"), Celestial.Aurora) }
                items(done, key = { it.first.id }) { (record, state) ->
                    val export = com.animeorbit.app.download.GalleryExport.status[record.id]
                    DownloadRow(
                        record,
                        if (export != null) state.copy(line = state.line + " · " + export) else state,
                        onPlay = { navigator.open(Route.OfflinePlayer(record.id, record.fileName, record.key)) },
                        onRetry = {},
                        onDelete = { deleting = record },
                        onSave = if (record.isStream && export?.endsWith("%") != true && export != "Saved to gallery")
                            ({ com.animeorbit.app.download.GalleryExport.start(app, record, app.userAgent) }) else null
                    )
                }

                if (failed.isNotEmpty()) item { SectionLabel(tr(app, "Failed", "فشل"), Celestial.Rose) }
                items(failed, key = { it.first.id }) { (record, state) ->
                    DownloadRow(record, state, onPlay = {}, onRetry = { app.downloads.retryStream(record) }, onDelete = { deleting = record })
                }
            }
        }
    }

    deleting?.let { record ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(uiText("Delete this download?"), fontWeight = FontWeight.Bold) },
            text = { Text(tr(app, "${record.fileName} will be removed from the phone.", "سيتم حذف ${record.fileName} من الهاتف.")) },
            confirmButton = { TextButton(onClick = { app.downloads.deleteAny(record, app.userAgent); deleting = null }) { Text(uiText("Delete"), color = Celestial.Rose) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(uiText("Cancel")) } }
        )
    }

    if (confirmCleanWatched) {
        AlertDialog(
            onDismissRequest = { confirmCleanWatched = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(tr(app, "Clean watched downloads?", "تنظيف الحلقات المشاهدة؟"), fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(tr(app, "Remove ${watchedDownloads.size} already-watched episodes (${formatBytes(watchedBytes)}) from your phone?",
                    "حذف ${watchedDownloads.size} حلقات تمت مشاهدتها (${formatBytes(watchedBytes)}) من الهاتف؟"))
            },
            confirmButton = {
                TextButton(onClick = {
                    watchedDownloads.forEach { app.downloads.deleteAny(it, app.userAgent) }
                    confirmCleanWatched = false
                }) { Text(tr(app, "Clean", "تنظيف"), color = Celestial.Rose, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmCleanWatched = false }) { Text(uiText("Cancel")) } }
        )
    }
}

@Composable
private fun VaultStat(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .celestialCard(RoundedCornerShape(16.dp), borderColor = accent.copy(alpha = 0.25f))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = accent, maxLines = 1)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SectionLabel(text: String, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)) {
        Box(Modifier.width(3.dp).height(16.dp).clip(RoundedCornerShape(50)).background(accent))
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = accent, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun DownloadRow(
    record: DownloadRecord,
    state: RowState,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onSave: (() -> Unit)? = null
) {
    val accentBorder = when {
        state.failed -> Celestial.Rose.copy(alpha = 0.35f)
        state.playable -> Celestial.Aurora.copy(alpha = 0.28f)
        else -> Celestial.Violet.copy(alpha = 0.35f)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .celestialCard(RoundedCornerShape(18.dp), borderColor = accentBorder)
            .clickable(enabled = state.playable, onClick = onPlay)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(record.poster, null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(54.dp).height(76.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                record.title + if (record.number > 0) " · الحلقة ${record.number}" else "",
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
            )
            Text(
                state.line,
                style = MaterialTheme.typography.bodySmall, maxLines = 2,
                color = if (state.failed) Celestial.Rose else MaterialTheme.colorScheme.onSurfaceVariant
            )
            when {
                state.progress == null -> {}
                state.progress < 0 -> LinearProgressIndicator(
                    color = Celestial.Violet, trackColor = Celestial.CardBorder,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp).clip(RoundedCornerShape(50))
                )
                else -> OrbitalBar(
                    fraction = state.progress,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp)
                )
            }
        }
        if (onSave != null) {
            IconButton(onClick = onSave) { Icon(Icons.Filled.SaveAlt, "Save to gallery as MP4", tint = Celestial.Amber) }
        }
        if (state.playable) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Celestial.Aurora.copy(alpha = 0.2f))
                    .border(1.dp, Celestial.Aurora.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.PlayArrow, "Play", tint = Celestial.Aurora, modifier = Modifier.size(18.dp))
            }
        }
        if (state.failed && record.isStream) {
            IconButton(onClick = onRetry) { Icon(Icons.Filled.Refresh, "Retry", tint = Celestial.Violet) }
        }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = Celestial.Ink.copy(alpha = 0.65f)) }
    }
}
