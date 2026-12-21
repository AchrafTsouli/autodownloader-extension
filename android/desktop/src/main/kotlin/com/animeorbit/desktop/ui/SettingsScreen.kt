package com.animeorbit.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorbit.app.data.Backup
import com.animeorbit.app.data.LibraryData
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.SiteCheck
import com.animeorbit.desktop.OrbitDesktop
import com.animeorbit.desktop.player.VlcPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
fun SettingsScreen(app: OrbitDesktop) {
    val settings by rememberLibrary(app.library) { it.settings }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var importPreview by remember { mutableStateOf<Pair<LibraryData, String>?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 32.dp, end = 32.dp, top = 72.dp, bottom = 40.dp).widthIn(max = 900.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }

        Section("Browser engine")
        EngineSetting(app)

        Section("Playback")
        Choice("Preferred quality", listOf("4K", "FHD", "HD", "SD", "Auto"), settings.quality) { q -> app.library.settings { it.copy(quality = q) } }
        Toggle("Play the next episode automatically", settings.autoNext) { v -> app.library.settings { it.copy(autoNext = v) } }
        Choice("Countdown before the next episode", listOf("3", "5", "10", "15"), settings.nextCountdown.toString()) { v -> app.library.settings { it.copy(nextCountdown = v.toInt()) } }
        Choice("Skip button jumps", listOf("80", "85", "90", "120"), settings.skipSeconds.toString(), suffix = " s") { v -> app.library.settings { it.copy(skipSeconds = v.toInt()) } }
        Choice("Arrow keys seek", listOf("5", "10", "15", "30"), settings.seekSeconds.toString(), suffix = " s") { v -> app.library.settings { it.copy(seekSeconds = v.toInt()) } }
        Toggle("Prefer the dubbed version when there is one", settings.preferDub) { v -> app.library.settings { it.copy(preferDub = v) } }
        Toggle("Never pick a quality above the preferred one", settings.qualityCeiling) { v -> app.library.settings { it.copy(qualityCeiling = v) } }

        Text("Server order (the first one that plays wins)", style = MaterialTheme.typography.titleSmall)
        settings.serverOrder.forEachIndexed { index, server ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. $server", modifier = Modifier.width(220.dp))
                IconButton(onClick = { app.library.settings { it.copy(serverOrder = it.serverOrder.move(index, -1)) } }, enabled = index > 0) { Icon(Icons.Filled.ArrowUpward, "Up") }
                IconButton(onClick = { app.library.settings { it.copy(serverOrder = it.serverOrder.move(index, 1)) } }, enabled = index < settings.serverOrder.lastIndex) { Icon(Icons.Filled.ArrowDownward, "Down") }
            }
        }

        Section("Site")
        SiteAddress(app)

        Section("Backup")
        Text("Import the backup you export from the phone app (Settings > Backup > Export), or the extension's backup file. Your library, progress and settings come over.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                val file = pickFile("Import Anime Orbit backup", FileDialog.LOAD) ?: return@Button
                scope.launch {
                    runCatching {
                        require(file.length() <= 10 * 1024 * 1024) { "Backup must be smaller than 10 MB" }
                        val text = withContext(Dispatchers.IO) { file.readText() }
                        importPreview = withContext(Dispatchers.Default) { Backup.restore(text, app.library.value) }
                    }.onFailure { message = "Could not read this backup: ${it.message}" }
                }
            }) { Text("Import backup…") }
            OutlinedButton(onClick = {
                val file = pickFile("Export Anime Orbit backup", FileDialog.SAVE, "anime-orbit-backup.json") ?: return@OutlinedButton
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { file.writeText(app.library.exportJson()) } }
                        .onSuccess { message = "Backup saved to ${file.absolutePath}" }.onFailure { message = "Backup failed: ${it.message}" }
                }
            }) { Text("Export backup…") }
        }

        Section("About this PC")
        Info("VLC", if (VlcPlayer.available) "Found" else "Not found: install VLC media player (64-bit) from videolan.org")
        Info("Data folder", app.dataDir.absolutePath)
        Text("Anime Orbit for Windows 1.0.0", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    importPreview?.let { preview ->
        AlertDialog(onDismissRequest = { importPreview = null },
            title = { Text("Import backup?") },
            text = { Text(preview.second + "\nYour current library is saved for recovery first.") },
            confirmButton = { TextButton(onClick = {
                importPreview = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { app.library.saveRecovery(); app.library.replaceAll(preview.first) } }
                        .onSuccess { Site.use(app.library.value.settings.siteOrigin); message = "Backup imported" }
                        .onFailure { message = it.message }
                }
            }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { importPreview = null }) { Text("Cancel") } })
    }
}

@Composable
private fun SiteAddress(app: OrbitDesktop) {
    val current by rememberLibrary(app.library) { it.settings.siteOrigin }
    var text by remember(current) { mutableStateOf(current) }
    var checking by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SiteCheck>?>(null) }
    val scope = rememberCoroutineScope()
    val normalized = Site.normalizeOrigin(text)
    Text("WitAnime's address. Change it if the site moves, then check that every page still reads.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(text, { text = it; results = null }, singleLine = true, isError = normalized == null, modifier = Modifier.width(360.dp))
        OutlinedButton(enabled = normalized != null && !checking, onClick = {
            checking = true; results = null
            scope.launch { results = runCatching { app.pages.selfCheck(normalized!!) }.getOrElse { listOf(SiteCheck("Site", false, it.message.orEmpty())) }; checking = false }
        }) { Text(if (checking) "Checking…" else "Check") }
        if (normalized != null && normalized != current) Button(onClick = { app.library.changeSite(normalized); results = null }) { Text("Use this address") }
    }
    results?.forEach { check ->
        Text("${if (check.ok) "✓" else "✗"} ${check.name}: ${check.detail}", color = if (check.ok) Color(0xFF7BD88F) else MaterialTheme.colorScheme.error)
    }
}

/** The opt-in for running Edge in the background, with what it does and its state. */
@Composable
fun EngineSetting(app: OrbitDesktop) {
    Toggle("Use Microsoft Edge to load episodes", app.edgeEnabled) { app.setEdge(it) }
    Text(
        "WitAnime only gives its video servers to a real web browser. When this is on, Anime Orbit runs " +
            "Microsoft Edge (or Chrome or Brave if Edge is missing) hidden in the background, with its own separate " +
            "profile in the data folder: your own browser profile, history and passwords are not used. " +
            "Edge is closed when you close the app. When this is off you can browse, but episodes cannot play.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    val state = when {
        !app.edgeEnabled -> "Off"
        app.engineError != null -> "Not running: ${app.engineError}"
        app.engine.browserName.isEmpty() -> "Starting…"
        else -> "Running (${app.engine.browserName}, hidden)"
    }
    Info("Status", state)
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 12.dp))
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(value, change)
    }
}

@Composable
private fun Choice(label: String, options: List<String>, selected: String, suffix: String = "", pick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option -> FilterChip(option == selected, { pick(option) }, { Text(option + suffix) }) }
        }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row { Text(label, modifier = Modifier.width(160.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value) }
}

private fun List<String>.move(index: Int, by: Int): List<String> {
    val target = index + by
    if (target !in indices) return this
    return toMutableList().apply { add(target, removeAt(index)) }
}

private fun pickFile(title: String, mode: Int, suggested: String? = null): File? {
    val dialog = FileDialog(null as Frame?, title, mode)
    if (suggested != null) dialog.file = suggested
    if (mode == FileDialog.LOAD) dialog.file = "*.json"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}
