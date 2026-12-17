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
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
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
    val extensionExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { withContext(Dispatchers.IO) {
                val (text, count) = Backup.toExtension(app.library.value, com.animeorbit.app.site.Site.ORIGIN)
                context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                count
            } }.onSuccess { toast(tr(app, "Saved $it anime for the extension", "تم حفظ $it أنمي للإضافة")) }
                .onFailure { toast("Backup failed: ${it.message}") }
        }
    }
    var importPreview by remember { mutableStateOf<Pair<com.animeorbit.app.data.LibraryData, String>?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { input ->
                    val bytes = input.readNBytes(10 * 1024 * 1024 + 1)
                    require(bytes.size <= 10 * 1024 * 1024) { "Backup must be smaller than 10 MB" }; bytes.decodeToString()
                } }
                importPreview = withContext(Dispatchers.Default) { Backup.restore(text, app.library.value) }
                tr(app, "Review the import before applying it", "راجع الاستيراد قبل تطبيقه")
            }.onSuccess { toast(it) }.onFailure { toast("Could not read this backup: ${it.message}") }
        }
    }

    importPreview?.let { preview ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { importPreview = null },
            title = { Text(tr(app, "Import backup?", "استيراد النسخة الاحتياطية؟")) },
            text = { Text(preview.second + "\n" + tr(app, "Your current library will be saved for recovery. Video files stay on this device. Automatic downloads will be off.", "سيتم حفظ مكتبتك الحالية للاستعادة. ملفات الفيديو تبقى على هذا الجهاز. سيتم إيقاف التحميل التلقائي.")) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { importPreview = null; scope.launch {
                runCatching { withContext(Dispatchers.IO) { app.library.saveRecovery(); app.library.replaceAll(preview.first) }; app.downloads.cancelAutomatic() }
                    .onSuccess { toast(tr(app, "Backup imported", "تم استيراد النسخة")) }.onFailure { toast(it.message.orEmpty()) }
            } }) { Text(tr(app, "Import", "استيراد")) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { importPreview = null }) { Text(tr(app, "Cancel", "إلغاء")) } })
    }
    // The sidebar can open Settings at one section: scroll there once its place is known.
    val scroll = rememberScrollState()
    val spots = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    val wanted = app.ui.settingsSection
    androidx.compose.runtime.LaunchedEffect(wanted) {
        wanted ?: return@LaunchedEffect
        // Sections above it can still grow for a moment (storage sizes, server lists), so follow it briefly.
        kotlinx.coroutines.withTimeoutOrNull(1500) {
            androidx.compose.runtime.snapshotFlow { spots[wanted] to scroll.maxValue }.collect { (y, _) -> if (y != null) scroll.scrollTo(y) }
        }
        app.ui.settingsSection = null
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalSettingsSpots provides spots) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {

        Section("Site") { SiteSection(app) }

        Section("Updates") { com.animeorbit.app.update.UpdateSection(app) }

        Section("Playback") {
            Label("Preferred quality")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Auto", "4K", "FHD", "HD", "SD").forEach { q ->
                    FilterChip(selected = settings.quality == q, onClick = { app.library.settings { it.copy(quality = q) } }, label = { Text(q) })
                }
            }
            Label(tr(app, "Quality on the TV (casting)", "الجودة على التلفاز (البث)"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("4K", "FHD", "HD", "SD").forEach { q ->
                    FilterChip(selected = settings.castQuality == q, onClick = { app.library.settings { it.copy(castQuality = q) } }, label = { Text(q) })
                }
            }
            Toggle("Play the next episode automatically", settings.autoNext) { v -> app.library.settings { it.copy(autoNext = v) } }
            Toggle("Open the player in landscape", settings.landscapePlayer) { v -> app.library.settings { it.copy(landscapePlayer = v) } }
            Toggle("Prefer the dubbed version when there is one", settings.preferDub) { v -> app.library.settings { it.copy(preferDub = v) } }
            Toggle(tr(app, "Never exceed selected quality", "عدم تجاوز الجودة المختارة"), settings.qualityCeiling) { v -> app.library.settings { it.copy(qualityCeiling = v) } }
            Label(tr(app, "Mark watched at (includes earlier episodes)", "تحديد المشاهدة عند (يشمل الحلقات السابقة)"))
            ChoiceRow(listOf(80, 85, 90, 95, 100), settings.watchedThreshold, { "$it%" }) { value -> app.library.settings { it.copy(watchedThreshold = value) } }
            Label(tr(app, "Next episode", "الحلقة التالية"))
            ChoiceRow(listOf("sequence", "unwatched"), settings.nextMode, { if (it == "sequence") tr(app, "In sequence", "بالترتيب") else tr(app, "First unwatched", "أول حلقة غير مشاهدة") }) { value -> app.library.settings { it.copy(nextMode = value) } }
            ChoiceRow(listOf(0, 3, 5, 10), settings.nextCountdown, { "${it}s" }) { value -> app.library.settings { it.copy(nextCountdown = value) } }
            Label(tr(app, "Double-tap seek", "القفز بالنقر المزدوج"))
            ChoiceRow(listOf(5, 10, 15, 30), settings.seekSeconds, { "${it}s" }) { value -> app.library.settings { it.copy(seekSeconds = value) } }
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
                listOf(0, 30, 90).forEach { s ->
                    FilterChip(selected = settings.skipSeconds == s, onClick = { app.library.settings { it.copy(skipSeconds = s) } },
                        label = { Text(if (s == 0) "Off" else "+${s}s") })
                }
            }
            Text(tr(app, "Intro and outro controls are manual. Some episodes have neither; nothing is skipped automatically.", "تخطي المقدمة والنهاية يدوي. بعض الحلقات لا تحتوي عليهما؛ لا يتم التخطي تلقائياً."), style = MaterialTheme.typography.bodySmall)
            Label("Server order (the first one that plays natively wins)")
            OrderList(settings.serverOrder) { list -> app.library.settings { it.copy(serverOrder = list) } }
        }

        Section("Appearance") {
            ChoiceRow(listOf("en", "ar"), settings.language, { if (it == "ar") "العربية" else "English" }) { value -> app.library.settings { it.copy(language = value) } }
            Toggle("AMOLED pure black", settings.amoled) { v -> app.library.settings { it.copy(amoled = v) } }
            Text(uiText("Black backgrounds switch those pixels off on your screen: deeper blacks and less battery."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("Downloads") {
            Toggle("Download new episodes automatically", settings.autoDownload) { v -> app.library.settings { it.copy(autoDownload = v) }; if (!v) app.downloads.cancelAutomatic() }
            if (settings.autoDownload) Toggle(tr(app, "Only on unmetered networks", "على الشبكات غير المحدودة فقط"), settings.autoDownloadWifiOnly) { v -> app.library.settings { it.copy(autoDownloadWifiOnly = v) } }
            Text("New episodes of anime you are Watching are saved as soon as they come out (checked every 15 minutes)." +
                if (library.pendingAuto.isNotEmpty()) " ${library.pendingAuto.size} waiting for Wi-Fi or for the app to open." else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Label("Download method")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = settings.downloadMethod == "stream", onClick = { app.library.settings { it.copy(downloadMethod = "stream") } },
                    label = { Text(uiText("Stream (fast, in the app)")) })
                FilterChip(selected = settings.downloadMethod == "host", onClick = { app.library.settings { it.copy(downloadMethod = "host") } },
                    label = { Text(uiText("File hosts (MP4 file)")) })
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
            Text(uiText("Files go to Movies/Anime Orbit/<anime>/ and appear in your gallery."), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("New-episode alerts") {
            Toggle("New-episode notifications (checked every 15 minutes)", settings.notifications) { v -> app.library.settings { it.copy(notifications = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ReleaseCheckWorker.runNow(context); toast("Checking followed anime now") }) { Text(uiText("Check now")) }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text(uiText("Notification settings")) }
            }
            val power = context.getSystemService(PowerManager::class.java)
            val unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
            Text(if (unrestricted) "Battery: unrestricted ✓ (alerts arrive on time)"
                else "Samsung may put the app to sleep and delay alerts. Allow it to run unrestricted:",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!unrestricted) OutlinedButton(onClick = {
                context.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }) { Text(uiText("Allow background activity")) }
        }

        Section("Backup") {
            Text("${library.follows.size} followed · ${library.watched.values.sumOf { it.size }} watched episodes · ${library.progress.size} positions",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    exporter.launch("anime-orbit-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
                }) { Text(uiText("Export")) }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text(uiText("Import")) }
            }
            OutlinedButton(onClick = {
                extensionExporter.launch("anime-orbit-for-extension-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
            }) { Text(tr(app, "Export for extension", "تصدير للإضافة")) }
            OutlinedButton(onClick = { scope.launch { runCatching { withContext(Dispatchers.IO) { app.library.recover() } }
                .onSuccess { toast(if (it) tr(app, "Previous library restored", "تم استعادة المكتبة السابقة") else tr(app, "No recovery copy exists", "لا توجد نسخة استعادة")) }.onFailure { toast(it.message.orEmpty()) } } }) { Text(tr(app, "Restore pre-import copy", "استعادة نسخة ما قبل الاستيراد")) }
            Text(tr(app, "Import also accepts the Anime Orbit extension's backup file (watched episodes are combined). " +
                "Export for extension makes a file the extension can merge: Settings › Restore a backup. Movies stay on the phone.",
                "الاستيراد يقبل أيضاً ملف نسخة الإضافة (تُدمج الحلقات المشاهدة). «تصدير للإضافة» ينشئ ملفاً يمكن للإضافة دمجه. الأفلام تبقى على الهاتف."), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("About") {
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
            Text("Anime Orbit $version · personal app for ${settings.siteOrigin.removePrefix("https://")}", style = MaterialTheme.typography.bodySmall)
        }
    }
    }
}

/** Where each section starts in the Settings column, so the sidebar can open one. */
private val LocalSettingsSpots = androidx.compose.runtime.staticCompositionLocalOf<MutableMap<String, Int>> { mutableMapOf() }

/** The sections, in page order, as the sidebar lists them. */
val SETTINGS_SECTIONS = listOf("Site", "Updates", "Playback", "Appearance", "Downloads", "New-episode alerts", "Backup", "About")

/**
 * WitAnime's address and a compatibility check. The check reads the home,
 * schedule, an anime page, browse and the episode sitemap at the typed
 * address, so a move (or a markup change) shows up as a failing line.
 */
@Composable
private fun SiteSection(app: OrbitApp) {
    val current by rememberLibrary(app) { it.settings.siteOrigin }
    var address by remember(current) { mutableStateOf(current.removePrefix("https://")) }
    var checking by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<com.animeorbit.app.site.SiteCheck>?>(null) }
    val scope = rememberCoroutineScope()
    val normalized = com.animeorbit.app.site.Site.normalizeOrigin(address)
    androidx.compose.material3.OutlinedTextField(value = address, onValueChange = { address = it; results = null }, singleLine = true,
        label = { Text(tr(app, "WitAnime address", "عنوان الموقع")) }, isError = normalized == null,
        supportingText = { if (normalized == null) Text(tr(app, "Enter an address such as witanime.site", "أدخل عنواناً مثل witanime.site")) },
        modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = normalized != null && !checking, onClick = {
            checking = true; results = null
            scope.launch { results = app.pages.selfCheck(normalized!!); checking = false }
        }) { Text(if (checking) tr(app, "Checking…", "جارٍ الفحص…") else tr(app, "Check site", "فحص الموقع")) }
        if (normalized != null && normalized != current) OutlinedButton(onClick = { app.library.changeSite(normalized); results = null }) {
            Text(tr(app, "Use this address", "استخدام هذا العنوان"))
        }
    }
    results?.let { list ->
        list.forEach { check ->
            Text((if (check.ok) "✓ " else "✗ ") + "${check.name}: ${check.detail}", style = MaterialTheme.typography.bodySmall,
                color = if (check.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
        if (list.any { !it.ok }) Text(tr(app, "Failing lines mean the site moved or changed its pages. Try another address, or update the app.",
            "الأسطر الفاشلة تعني أن الموقع انتقل أو تغيرت صفحاته. جرّب عنواناً آخر أو حدّث التطبيق."), style = MaterialTheme.typography.bodySmall)
    }
    if (results == null) Text(tr(app, "If WitAnime moves, enter its new address, check it, then use it. Followed anime and progress are kept.",
        "إذا انتقل الموقع، أدخل عنوانه الجديد وافحصه ثم استخدمه. تبقى المتابعات والتقدم كما هي."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val spots = LocalSettingsSpots.current
    Column(Modifier.fillMaxWidth()
        .onGloballyPositioned { spots[title] = it.positionInParent().y.toInt() }
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(uiText(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        content()
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Label(text: String) = Text(uiText(text), style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, not only the switch.
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!value) }.padding(vertical = 2.dp)) {
        Text(uiText(text), modifier = Modifier.weight(1f))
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
