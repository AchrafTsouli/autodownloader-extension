package com.animeorbit.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.Backup
import com.animeorbit.app.work.ReleaseCheckWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("BatteryLife")
@Composable
fun SettingsScreen(app: OrbitApp, navigator: Navigator) {
    val library by rememberLibrary(app) { it }
    val settings = library.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { it.write(app.library.exportJson().toByteArray()) } } }
                .onSuccess { toast("Backup saved") }.onFailure { toast("Backup failed: ${it.message}") }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
                val (data, message) = Backup.restore(text, app.library.value)
                app.library.replaceAll(data)
                message
            }.onSuccess { toast(it) }.onFailure { toast("Could not read this backup: ${it.message}") }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = { navigator.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        Section("Playback") {
            Label("Preferred quality")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("FHD", "HD", "SD").forEach { q ->
                    FilterChip(selected = settings.quality == q, onClick = { app.library.settings { it.copy(quality = q) } }, label = { Text(q) })
                }
            }
            Toggle("Play the next episode automatically", settings.autoNext) { v -> app.library.settings { it.copy(autoNext = v) } }
            Toggle("Open the player in landscape", settings.landscapePlayer) { v -> app.library.settings { it.copy(landscapePlayer = v) } }
            Toggle("Prefer the dubbed version when there is one", settings.preferDub) { v -> app.library.settings { it.copy(preferDub = v) } }
            Label("Picture enhancement")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("off", "sharpen", "strong", "upscale").forEach { mode ->
                    FilterChip(selected = settings.enhance == mode, onClick = { app.library.settings { it.copy(enhance = mode) } },
                        label = { Text(ENHANCE_LABELS[mode].orEmpty()) })
                }
            }
            Text("Sharpen crisps anime line art and edges (also switchable from the player's top bar). " +
                "1440p upscales before sharpening; it only shows on a QHD+ screen (Settings › Display › Screen resolution), " +
                "otherwise the phone scales it back to 1080p. No filter adds detail the stream doesn't have.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Label("Skip button")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 30, 85, 90).forEach { s ->
                    FilterChip(selected = settings.skipSeconds == s, onClick = { app.library.settings { it.copy(skipSeconds = s) } },
                        label = { Text(if (s == 0) "Off" else "+${s}s") })
                }
            }
            Label("Server order (the first one that plays natively wins)")
            OrderList(settings.serverOrder) { list -> app.library.settings { it.copy(serverOrder = list) } }
        }

        Section("Appearance") {
            Toggle("AMOLED pure black", settings.amoled) { v -> app.library.settings { it.copy(amoled = v) } }
            Text("Black backgrounds switch those pixels off on your screen: deeper blacks and less battery.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("Downloads") {
            Toggle("Download new episodes automatically", settings.autoDownload) { v -> app.library.settings { it.copy(autoDownload = v) } }
            if (settings.autoDownload) Toggle("Only on Wi-Fi", settings.autoDownloadWifiOnly) { v -> app.library.settings { it.copy(autoDownloadWifiOnly = v) } }
            Text("New episodes of anime you are Watching are saved as soon as they come out (checked every 15 minutes)." +
                if (library.pendingAuto.isNotEmpty()) " ${library.pendingAuto.size} waiting for Wi-Fi or for the app to open." else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Label("Download method")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = settings.downloadMethod == "stream", onClick = { app.library.settings { it.copy(downloadMethod = "stream") } },
                    label = { Text("Stream (fast, in the app)") })
                FilterChip(selected = settings.downloadMethod == "host", onClick = { app.library.settings { it.copy(downloadMethod = "host") } },
                    label = { Text("File hosts (MP4 file)") })
            }
            Text(if (settings.downloadMethod == "stream")
                "Saves the video stream the player uses: no host pages, captchas or zip files. Episodes play offline inside Anime Orbit. If an episode has no stream server, the file hosts are used."
                else "Downloads the MP4 from WitAnime's file hosts into Movies/Anime Orbit, visible in your gallery. Slower; some hosts need you to solve a check.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Label("Download connections")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(6, 12, 16, 24, 32).forEach { n ->
                    FilterChip(selected = settings.downloadConnections == n,
                        onClick = { app.library.settings { it.copy(downloadConnections = n) } }, label = { Text("$n") })
                }
            }
            Text("The video server limits each connection to about 1-1.5 MB/s, so a stream download uses several at once. " +
                "More is faster until your line or the server says no.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Label("Host order (Send always asks you to solve a check, so it stays last)")
            OrderList(settings.downloadHosts) { list -> app.library.settings { it.copy(downloadHosts = list) } }
            Text("Files go to Movies/Anime Orbit/<anime>/ and appear in your gallery.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("New-episode alerts") {
            Toggle("New-episode notifications (checked every 15 minutes)", settings.notifications) { v -> app.library.settings { it.copy(notifications = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ReleaseCheckWorker.runNow(context); toast("Checking followed anime now") }) { Text("Check now") }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text("Notification settings") }
            }
            val power = context.getSystemService(PowerManager::class.java)
            val unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
            Text(if (unrestricted) "Battery: unrestricted ✓ (alerts arrive on time)"
                else "Samsung may put the app to sleep and delay alerts. Allow it to run unrestricted:",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!unrestricted) OutlinedButton(onClick = {
                context.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }) { Text("Allow background activity") }
        }

        Section("Backup") {
            Text("${library.follows.size} followed · ${library.watched.values.sumOf { it.size }} watched episodes · ${library.progress.size} positions",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    exporter.launch("anime-orbit-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
                }) { Text("Export") }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import") }
            }
            Text("Import also accepts the Anime Orbit extension's backup file.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("About") {
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
            Text("Anime Orbit $version · personal app for witanime.site", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, not only the switch.
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!value) }.padding(vertical = 2.dp)) {
        Text(text, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun OrderList(items: List<String>, onChange: (List<String>) -> Unit) {
    Column {
        items.forEachIndexed { index, item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. $item", modifier = Modifier.weight(1f))
                IconButton(enabled = index > 0, onClick = { onChange(items.toMutableList().apply { add(index - 1, removeAt(index)) }) }) {
                    Icon(Icons.Filled.KeyboardArrowUp, "Move up")
                }
                IconButton(enabled = index < items.lastIndex, onClick = { onChange(items.toMutableList().apply { add(index + 1, removeAt(index)) }) }) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Move down")
                }
            }
        }
    }
}
