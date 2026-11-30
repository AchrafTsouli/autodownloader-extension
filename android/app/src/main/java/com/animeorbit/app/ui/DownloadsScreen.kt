package com.animeorbit.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.download.FileStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What a row shows, the same way for a saved stream and a host file. */
private data class RowState(val line: String, val progress: Float?, val playable: Boolean, val failed: Boolean)

private fun rowState(record: DownloadRecord, file: FileStatus?): RowState {
    if (record.isStream) return when (record.state) {
        "done" -> RowState("Saved in the app · ${formatBytes(record.bytes)} · ${record.quality}", null, true, false)
        "missing" -> RowState("Saved media is missing", null, false, true)
        "failed" -> RowState("Failed: ${record.error.take(80)}", null, false, true)
        "downloading" -> RowState("${record.percent.toInt()}% · ${formatBytes(record.bytes)} · ${record.quality}", record.percent / 100f, false, false)
        else -> RowState("Waiting to start · ${record.quality}", -1f, false, false)
    }
    return when {
        file == null -> RowState("Removed from the phone's download list", null, false, true)
        file.done -> RowState("In Movies/Anime Orbit · ${formatBytes(file.total)} · ${record.host} ${record.quality}", null, true, false)
        file.failed -> RowState("Failed (reason ${file.reason}) · ${record.host}", null, false, true)
        file.paused -> RowState("Paused, waiting for network · ${formatBytes(file.downloaded)}", -1f, false, false)
        else -> RowState("${formatBytes(file.downloaded)} of ${formatBytes(file.total)} · ${record.host}",
            if (file.total > 0) file.downloaded / file.total.toFloat() else -1f, false, false)
    }
}

@Composable
fun DownloadsScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val queued by app.downloads.jobs.collectAsState()
    var files by remember { mutableStateOf<Map<Long, FileStatus>>(emptyMap()) }
    var deleting by remember { mutableStateOf<DownloadRecord?>(null) }

    val covered by LocalCovered.current
    // No DownloadManager polling while the player or another overlay covers this tab.
    LaunchedEffect(library.downloads.map { it.id }, covered) {
        if (covered) return@LaunchedEffect
        val ids = library.downloads.filter { !it.isStream }.map { it.id }
        if (ids.isEmpty()) return@LaunchedEffect
        while (true) {
            files = withContext(Dispatchers.IO) { app.downloads.status(ids) }
            delay(1_000)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text(uiText("Downloads"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        if (library.downloads.isEmpty() && queued.isEmpty()) {
            EmptyState(Icons.Filled.Download, "No downloads yet",
                "Open an anime and tap Download. Episodes are saved for watching offline.")
            return@Column
        }
        val rows = library.downloads.map { it to rowState(it, files[it.id]) }
        val active = rows.filter { !it.second.playable && !it.second.failed }
        val done = rows.filter { it.second.playable }
        val failed = rows.filter { it.second.failed }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (queued.isNotEmpty()) {
                item { SectionLabel("Preparing") }
                items(queued, key = { "q-" + it.id }) { job ->
                    Column { Text("${job.title}${job.ref.number?.let { " · الحلقة $it" } ?: ""}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (job.error.isNotEmpty()) { Text(job.error, color = MaterialTheme.colorScheme.error); Row {
                        TextButton(onClick = { app.downloads.retry(job) }) { Text(tr(app, "Retry", "إعادة المحاولة")) }
                        TextButton(onClick = { app.downloads.finish(job) }) { Text(uiText("Cancel")) }
                    } }
                    }
                }
            }
            if (active.isNotEmpty()) item { SectionLabel("Downloading") }
            items(active, key = { it.first.id }) { (record, state) -> DownloadRow(record, state, onPlay = {}, onRetry = {}, onDelete = { deleting = record }) }
            if (done.isNotEmpty()) item { SectionLabel("Ready to watch") }
            items(done, key = { it.first.id }) { (record, state) ->
                val export = com.animeorbit.app.download.GalleryExport.status[record.id]
                DownloadRow(record, if (export != null) state.copy(line = state.line + " · " + export) else state,
                    onPlay = { navigator.open(Route.OfflinePlayer(record.id, record.fileName, record.key)) },
                    onRetry = {}, onDelete = { deleting = record },
                    onSave = if (record.isStream && export?.endsWith("%") != true && export != "Saved to gallery")
                        ({ com.animeorbit.app.download.GalleryExport.start(app, record, app.userAgent) }) else null)
            }
            if (failed.isNotEmpty()) item { SectionLabel("Failed") }
            items(failed, key = { it.first.id }) { (record, state) ->
                DownloadRow(record, state, onPlay = {}, onRetry = { app.downloads.retryStream(record) }, onDelete = { deleting = record })
            }
        }
    }

    deleting?.let { record ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(uiText("Delete this download?")) },
            text = { Text("${record.fileName} will be removed from the phone.") },
            confirmButton = { TextButton(onClick = { app.downloads.deleteAny(record, app.userAgent); deleting = null }) { Text(uiText("Delete")) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(uiText("Cancel")) } }
        )
    }
}

@Composable
private fun SectionLabel(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun DownloadRow(record: DownloadRecord, state: RowState, onPlay: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit,
                        onSave: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = state.playable, onClick = onPlay).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(record.poster, null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(48.dp).height(68.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(record.title + if (record.number > 0) " · الحلقة ${record.number}" else "", maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(state.line, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                color = if (state.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                state.progress == null -> {}
                state.progress < 0 -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                else -> LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
        if (onSave != null) IconButton(onClick = onSave) { Icon(Icons.Filled.SaveAlt, "Save to gallery as MP4") }
        if (state.playable) Icon(Icons.Filled.PlayArrow, "Play", tint = MaterialTheme.colorScheme.primary)
        if (state.failed && record.isStream) IconButton(onClick = onRetry) { Icon(Icons.Filled.Refresh, "Retry") }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete") }
    }
}
