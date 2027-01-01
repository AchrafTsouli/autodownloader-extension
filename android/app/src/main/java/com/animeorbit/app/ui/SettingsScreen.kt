package com.animeorbit.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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

    val malExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val xml = com.animeorbit.app.data.AniListSync.exportMalXml(app.library.value)
                    context.contentResolver.openOutputStream(uri)!!.use { it.write(xml.toByteArray()) }
                }
            }.onSuccess { toast(tr(app, "MAL XML exported", "تم تصدير ملف MAL XML")) }
                .onFailure { toast(tr(app, "Export failed: ${it.message}", "فشل التصدير: ${it.message}")) }
        }
    }
    var anilistDialog by remember { mutableStateOf(false) }
    var anilistSyncing by remember { mutableStateOf(false) }
    if (anilistDialog) {
        var tokenInput by remember { mutableStateOf(settings.anilistToken) }
        var verifying by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { anilistDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(tr(app, "Connect AniList", "ربط حساب AniList"), fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(app, "Paste your AniList personal access token to auto-sync watched episodes, ratings, and status.",
                            "الصق رمز الوصول الشخصي من AniList لمزامنة الحلقات المشاهدة والتقييم والحالة تلقائياً."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = tokenInput, onValueChange = { tokenInput = it; err = null }, singleLine = true,
                        placeholder = { Text("eyJ0eXAiOiJKV1Qi...") }, shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, style = MaterialTheme.typography.bodySmall, color = Celestial.Rose)
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://anilist.co/settings/developer"))) }
                    }) { Text(tr(app, "Open AniList Developer Settings ↗", "فتح إعدادات مطوري AniList ↗")) }
                }
            },
            confirmButton = {
                TextButton(enabled = !verifying && tokenInput.isNotBlank(), onClick = {
                    verifying = true; err = null
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { com.animeorbit.app.data.AniListSync.verifyToken(tokenInput) } }
                            .onSuccess { user ->
                                app.library.settings { it.copy(anilistToken = tokenInput.trim(), anilistUser = user) }
                                anilistDialog = false
                                toast(tr(app, "Connected to AniList as $user", "تم ربط AniList باسم $user"))
                            }
                            .onFailure { err = it.message ?: "Verification failed" }
                        verifying = false
                    }
                }) { Text(if (verifying) tr(app, "Checking…", "جارٍ التحقق…") else tr(app, "Connect", "ربط"), color = Celestial.Violet, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { anilistDialog = false }) { Text(uiText("Cancel")) } }
        )
    }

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
        AlertDialog(
            onDismissRequest = { importPreview = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(tr(app, "Import backup?", "استيراد النسخة الاحتياطية؟"), fontWeight = FontWeight.ExtraBold) },
            text = { Text(preview.second + "\n" + tr(app, "Your current library will be saved for recovery. Video files stay on this device. Automatic downloads will be off.", "سيتم حفظ مكتبتك الحالية للاستعادة. ملفات الفيديو تبقى على هذا الجهاز. سيتم إيقاف التحميل التلقائي.")) },
            confirmButton = { TextButton(onClick = { importPreview = null; scope.launch {
                runCatching { withContext(Dispatchers.IO) { app.library.saveRecovery(); app.library.replaceAll(preview.first) }; app.downloads.cancelAutomatic() }
                    .onSuccess { toast(tr(app, "Backup imported", "تم استيراد النسخة")) }.onFailure { toast(it.message.orEmpty()) }
            } }) { Text(tr(app, "Import", "استيراد"), color = Celestial.Violet, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { importPreview = null }) { Text(tr(app, "Cancel", "إلغاء")) } }
        )
    }

    val scroll = rememberScrollState()
    val spots = remember { mutableStateMapOf<String, Int>() }
    val wanted = app.ui.settingsSection
    LaunchedEffect(wanted) {
        wanted ?: return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(1500) {
            snapshotFlow { spots[wanted] to scroll.maxValue }.collect { (y, _) -> if (y != null) scroll.scrollTo(y) }
        }
        app.ui.settingsSection = null
    }

    CompositionLocalProvider(LocalSettingsSpots provides spots) {
        Box(Modifier.fillMaxSize()) {
            CelestialAuraBackdrop(PosterAura(), Modifier.fillMaxWidth().height(210.dp), intensity = 0.22f)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Section("Site", Icons.Filled.Language, Celestial.Violet) { SiteSection(app) }

                Section("Updates", Icons.Filled.SystemUpdate, Celestial.Aurora) { com.animeorbit.app.update.UpdateSection(app) }

                Section("Playback", Icons.Filled.PlayCircle, Celestial.Violet) {
                    Label("Preferred quality")
                    PillRow(listOf("Auto", "4K", "FHD", "HD", "SD"), settings.quality, { it }) { q -> app.library.settings { it.copy(quality = q) } }

                    Label(tr(app, "Quality on the TV (casting)", "الجودة على التلفاز (البث)"))
                    PillRow(listOf("4K", "FHD", "HD", "SD"), settings.castQuality, { it }) { q -> app.library.settings { it.copy(castQuality = q) } }

                    Toggle("Play the next episode automatically", settings.autoNext) { v -> app.library.settings { it.copy(autoNext = v) } }
                    Toggle("Open the player in landscape", settings.landscapePlayer) { v -> app.library.settings { it.copy(landscapePlayer = v) } }
                    Toggle("Prefer the dubbed version when there is one", settings.preferDub) { v -> app.library.settings { it.copy(preferDub = v) } }
                    Toggle(tr(app, "Never exceed selected quality", "عدم تجاوز الجودة المختارة"), settings.qualityCeiling) { v -> app.library.settings { it.copy(qualityCeiling = v) } }

                    Label(tr(app, "Mark watched at (includes earlier episodes)", "تحديد المشاهدة عند (يشمل الحلقات السابقة)"))
                    PillRow(listOf(80, 85, 90, 95, 100), settings.watchedThreshold, { "$it%" }) { value -> app.library.settings { it.copy(watchedThreshold = value) } }

                    Label(tr(app, "Next episode", "الحلقة التالية"))
                    val seqLabel = tr(app, "In sequence", "بالترتيب")
                    val unwatchedLabel = tr(app, "First unwatched", "أول حلقة غير مشاهدة")
                    PillRow(listOf("sequence", "unwatched"), settings.nextMode, { if (it == "sequence") seqLabel else unwatchedLabel }) { value -> app.library.settings { it.copy(nextMode = value) } }
                    PillRow(listOf(0, 3, 5, 10), settings.nextCountdown, { "${it}s" }) { value -> app.library.settings { it.copy(nextCountdown = value) } }

                    Label(tr(app, "Double-tap seek", "القفز بالنقر المزدوج"))
                    PillRow(listOf(5, 10, 15, 30), settings.seekSeconds, { "${it}s" }) { value -> app.library.settings { it.copy(seekSeconds = value) } }

                    Label("Picture enhancement")
                    val enhLabels = ENHANCE_LABELS.mapValues { (_, v) -> uiText(v) }
                    PillRow(listOf("off", "sharpen", "strong", "upscale"), settings.enhance, { enhLabels[it].orEmpty() }) { mode -> app.library.settings { it.copy(enhance = mode) } }
                    Text(tr(app, "Sharpen crisps anime line art and edges (also switchable from the player's top bar). " +
                        "1440p upscales before sharpening; it only shows on a QHD+ screen.",
                        "خيار «حدة» يبرز خطوط الأنمي وحوافه (ويمكن تغييره مباشرة أثناء التشغيل). خيار 1440p يرفع الدقة على شاشات QHD+."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Label(tr(app, "Audio boost (for quiet episodes)", "تضخيم الصوت (للحلقات الهادئة)"))
                    val offAudio = tr(app, "Off", "إيقاف")
                    PillRow(listOf(0, 50, 100, 150, 200), settings.audioBoost, { if (it == 0) offAudio else "+${it}%" }) { b -> app.library.settings { it.copy(audioBoost = b) } }

                    Label("Skip button")
                    val offSkip = tr(app, "Off", "إيقاف")
                    PillRow(listOf(0, 30, 90), settings.skipSeconds, { if (it == 0) offSkip else "+${it}s" }) { s -> app.library.settings { it.copy(skipSeconds = s) } }
                    Text(tr(app, "Intro and outro controls are manual. Some episodes have neither; nothing is skipped automatically.", "تخطي المقدمة والنهاية يدوي. بعض الحلقات لا تحتوي عليهما؛ لا يتم التخطي تلقائياً."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Label("Server order (the first one that plays natively wins)")
                    OrderList(settings.serverOrder) { list -> app.library.settings { it.copy(serverOrder = list) } }
                }

                Section("Appearance", Icons.Filled.Palette, Celestial.Amber) {
                    Label(tr(app, "Language", "اللغة"))
                    PillRow(listOf("en", "ar"), settings.language, { if (it == "ar") "العربية" else "English" }) { value -> app.library.settings { it.copy(language = value) } }

                    Label(tr(app, "Surface mode", "نمط الخلفية"))
                    val currentMode = settings.resolvedThemeMode
                    val modeLabels = mapOf(
                        "obsidian" to tr(app, "Obsidian", "أوبسيديان"),
                        "amoled" to tr(app, "AMOLED", "AMOLED"),
                        "light" to tr(app, "Daylight", "نهاري")
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(Celestial.SubtleFill)
                            .border(1.dp, Celestial.CardBorder, RoundedCornerShape(50))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("obsidian", "amoled", "light").forEach { mode ->
                            val active = currentMode == mode
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) Celestial.Violet else Color.Transparent)
                                    .clickable {
                                        app.library.settings { it.copy(themeMode = mode, amoled = mode == "amoled") }
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    modeLabels[mode].orEmpty(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (active) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.78f)
                                )
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label(tr(app, "Color palette", "لوحة الألوان"))
                        Spacer(Modifier.weight(1f))
                        Text(
                            tr(app, "Tap to shift theme", "اضغط لتغيير الألوان"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    PalettePickerGrid(
                        selectedId = settings.themePalette,
                        isAr = LocalOrbitLanguage.current == "ar",
                        onPick = { id -> app.library.settings { it.copy(themePalette = id) } }
                    )

                    Toggle(
                        tr(app, "Adaptive Poster Aura (match active anime)", "هالة البوستر التكيفية (تتبع لون الأنمي)"),
                        settings.adaptiveAura
                    ) { v -> app.library.settings { it.copy(adaptiveAura = v) } }
                    Text(
                        tr(app, "Obsidian tints surfaces subtly with your palette, AMOLED uses pure black for OLED battery savings, and Daylight switches to frosted light glass.",
                            "أوبسيديان يلوّن الخلفية بهدوء، وAMOLED يستخدم الأسود النقي لتوفير البطارية، والنهاري يفعّل الزجاج الفاتح."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Section("Downloads", Icons.Filled.Download, Celestial.Aurora) {
                    Toggle("Download new episodes automatically", settings.autoDownload) { v -> app.library.settings { it.copy(autoDownload = v) }; if (!v) app.downloads.cancelAutomatic() }
                    if (settings.autoDownload) Toggle(tr(app, "Only on unmetered networks", "على الشبكات غير المحدودة فقط"), settings.autoDownloadWifiOnly) { v -> app.library.settings { it.copy(autoDownloadWifiOnly = v) } }
                    Toggle(tr(app, "Auto-delete downloads after watching", "حذف التحميلات تلقائياً بعد مشاهدتها"), settings.autoDeleteWatchedDownloads) { v -> app.library.settings { it.copy(autoDeleteWatchedDownloads = v) } }
                    Text(tr(app, "New episodes of anime you are Watching are saved as soon as they come out (checked every 15 minutes).",
                        "تُحفظ الحلقات الجديدة للأنميات التي تشاهدها تلقائياً فور نزولها (فحص كل 15 دقيقة).") +
                        if (library.pendingAuto.isNotEmpty()) tr(app, " ${library.pendingAuto.size} waiting for Wi-Fi.", " (${library.pendingAuto.size} بانتظار Wi-Fi).") else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Label("Download method")
                    val streamLbl = uiText("Stream (fast, in the app)")
                    val hostLbl = uiText("File hosts (MP4 file)")
                    PillRow(listOf("stream", "host"), settings.downloadMethod, { if (it == "stream") streamLbl else hostLbl }) { m -> app.library.settings { it.copy(downloadMethod = m) } }
                    Text(if (settings.downloadMethod == "stream")
                        tr(app, "Saves the video stream directly inside Anime Orbit for fast offline playback with no captchas or zip files.",
                            "يحفظ بث الفيديو مباشرة داخل أنمي أوربت لمشاهدة سريعة بدون إنترنت وبلا صفحات إعلانية أو ملفات مضغوطة.")
                        else tr(app, "Downloads the MP4 from file hosts into Movies/Anime Orbit so it appears in your gallery.",
                            "يحمل ملف MP4 من سيرفرات الملفات إلى مجلد Movies/Anime Orbit ليظهر في المعرض."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Label("Download connections")
                    PillRow(listOf(6, 12, 16, 24, 32), settings.downloadConnections, { "$it" }) { n -> app.library.settings { it.copy(downloadConnections = n) } }
                    Text(tr(app, "More parallel connections speed up stream downloads until your network or server caps them.",
                        "زيادة الاتصالات المتوازية تسرّع تحميل الحلقات حتى الحد الأقصى لشبكتك أو السيرفر."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Label("Host order (Send always asks you to solve a check, so it stays last)")
                    OrderList(settings.downloadHosts) { list -> app.library.settings { it.copy(downloadHosts = list) } }
                    Text(tr(app, "Files go to Movies/Anime Orbit/<anime>/ and appear in your gallery.",
                        "تُحفظ الملفات في مجلد Movies/Anime Orbit وتظهر في المعرض."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Section("New-episode alerts", Icons.Filled.Notifications, Celestial.Amber) {
                    Toggle("New-episode notifications (checked every 15 minutes)", settings.notifications) { v -> app.library.settings { it.copy(notifications = v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { ReleaseCheckWorker.runNow(context); toast(tr(app, "Checking followed anime now", "جارٍ فحص الأنميات المتابعة الآن")) }, shape = RoundedCornerShape(50)) { Text(uiText("Check now")) }
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
                        }, shape = RoundedCornerShape(50)) { Text(uiText("Notification settings")) }
                    }
                    val power = context.getSystemService(PowerManager::class.java)
                    val unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
                    Text(if (unrestricted) tr(app, "Battery: unrestricted ✓ (alerts arrive on time)", "البطارية: غير مقيدة ✓ (التنبيهات تصل في وقتها)")
                        else tr(app, "Your phone may put the app to sleep and delay alerts. Allow unrestricted background activity:",
                            "قد يوقف الهاتف التطبيق في الخلفية ويؤخر التنبيهات. اسمح بالعمل دون قيود:"),
                        style = MaterialTheme.typography.bodySmall, color = if (unrestricted) Celestial.Aurora else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!unrestricted) OutlinedButton(onClick = {
                        context.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                    }, shape = RoundedCornerShape(50)) { Text(uiText("Allow background activity")) }
                }

                Section("Backup", Icons.Filled.CloudUpload, Celestial.Violet) {
                    Text(tr(app, "${library.follows.size} followed · ${library.watched.values.sumOf { it.size }} watched episodes · ${library.progress.size} positions",
                        "${library.follows.size} أنمي · ${library.watched.values.sumOf { it.size }} حلقة مشاهدة · ${library.progress.size} موضع توقف"),
                        style = MaterialTheme.typography.bodySmall, color = Celestial.Violet, fontWeight = FontWeight.SemiBold)

                    // AniList 2-way tracker sync + MAL XML export
                    Column(Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(16.dp), borderColor = Celestial.Aurora.copy(alpha = 0.25f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (settings.anilistUser.isNotBlank()) tr(app, "AniList · Connected as ${settings.anilistUser} ✓", "AniList · متصل باسم ${settings.anilistUser} ✓")
                            else tr(app, "AniList & MyAnimeList Sync", "مزامنة AniList و MyAnimeList"),
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                            color = if (settings.anilistUser.isNotBlank()) Celestial.Aurora else Celestial.Ink
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (settings.anilistToken.isBlank()) {
                                OutlinedButton(onClick = { anilistDialog = true }, shape = RoundedCornerShape(50)) {
                                    Text(tr(app, "Connect AniList", "ربط AniList"))
                                }
                            } else {
                                OutlinedButton(enabled = !anilistSyncing, shape = RoundedCornerShape(50), onClick = {
                                    anilistSyncing = true
                                    scope.launch {
                                        val (ok, fail) = withContext(Dispatchers.IO) { com.animeorbit.app.data.AniListSync.syncLibrary(settings.anilistToken, app.library.value) }
                                        toast(tr(app, "AniList synced: $ok updated, $fail skipped", "تمت مزامنة AniList: $ok محدّث، $fail متجاوز"))
                                        anilistSyncing = false
                                    }
                                }) { Text(if (anilistSyncing) tr(app, "Syncing…", "جارٍ المزامنة…") else tr(app, "Sync now", "مزامنة الآن")) }
                                OutlinedButton(shape = RoundedCornerShape(50), onClick = {
                                    app.library.settings { it.copy(anilistToken = "", anilistUser = "") }
                                    toast(tr(app, "AniList disconnected", "تم فصل AniList"))
                                }) { Text(tr(app, "Disconnect", "فصل"), color = Celestial.Rose) }
                            }
                            OutlinedButton(onClick = {
                                malExporter.launch("anime-orbit-mal-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.xml")
                            }, shape = RoundedCornerShape(50)) { Text(tr(app, "MAL XML", "تصدير MAL")) }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            exporter.launch("anime-orbit-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
                        }, shape = RoundedCornerShape(50)) { Text(uiText("Export")) }
                        OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }, shape = RoundedCornerShape(50)) { Text(uiText("Import")) }
                    }
                    OutlinedButton(onClick = {
                        extensionExporter.launch("anime-orbit-for-extension-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json")
                    }, shape = RoundedCornerShape(50)) { Text(tr(app, "Export for extension", "تصدير للإضافة")) }
                    OutlinedButton(onClick = { scope.launch { runCatching { withContext(Dispatchers.IO) { app.library.recover() } }
                        .onSuccess { toast(if (it) tr(app, "Previous library restored", "تم استعادة المكتبة السابقة") else tr(app, "No recovery copy exists", "لا توجد نسخة استعادة")) }.onFailure { toast(it.message.orEmpty()) } } },
                        shape = RoundedCornerShape(50)) { Text(tr(app, "Restore pre-import copy", "استعادة نسخة ما قبل الاستيراد")) }
                    Text(tr(app, "Import also accepts the Anime Orbit extension's backup file (watched episodes are combined). " +
                        "Export for extension makes a file the extension can merge: Settings › Restore a backup. Movies stay on the phone.",
                        "الاستيراد يقبل أيضاً ملف نسخة الإضافة (تُدمج الحلقات المشاهدة). «تصدير للإضافة» ينشئ ملفاً يمكن للإضافة دمجه. الأفلام تبقى على الهاتف."), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Section("About", Icons.Filled.Info, Celestial.Violet) {
                    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppMark(42.dp)
                        Column {
                            Text("Anime Orbit $version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text("Celestial Cinema · ${settings.siteOrigin.removePrefix("https://")}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Where each section starts in the Settings column, so the sidebar can open one. */
private val LocalSettingsSpots = staticCompositionLocalOf<MutableMap<String, Int>> { mutableMapOf() }

/** The sections, in page order, as the sidebar lists them. */
val SETTINGS_SECTIONS = listOf("Site", "Updates", "Playback", "Appearance", "Downloads", "New-episode alerts", "Backup", "About")

@Composable
private fun SiteSection(app: OrbitApp) {
    val current by rememberLibrary(app) { it.settings.siteOrigin }
    var address by remember(current) { mutableStateOf(current.removePrefix("https://")) }
    var checking by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<com.animeorbit.app.site.SiteCheck>?>(null) }
    val scope = rememberCoroutineScope()
    val normalized = com.animeorbit.app.site.Site.normalizeOrigin(address)
    OutlinedTextField(
        value = address, onValueChange = { address = it; results = null }, singleLine = true,
        label = { Text(tr(app, "WitAnime address", "عنوان الموقع")) }, isError = normalized == null,
        supportingText = { if (normalized == null) Text(tr(app, "Enter an address such as witanime.site", "أدخل عنواناً مثل witanime.site")) },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = normalized != null && !checking, shape = RoundedCornerShape(50), onClick = {
            checking = true; results = null
            scope.launch { results = app.pages.selfCheck(normalized!!); checking = false }
        }) { Text(if (checking) tr(app, "Checking…", "جارٍ الفحص…") else tr(app, "Check site", "فحص الموقع")) }
        if (normalized != null && normalized != current) OutlinedButton(shape = RoundedCornerShape(50), onClick = { app.library.changeSite(normalized); results = null }) {
            Text(tr(app, "Use this address", "استخدام هذا العنوان"))
        }
    }
    results?.let { list ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            list.forEach { check ->
                Text((if (check.ok) "✓ " else "✗ ") + "${check.name}: ${check.detail}", style = MaterialTheme.typography.bodySmall,
                    color = if (check.ok) Celestial.Aurora else Celestial.Rose)
            }
            if (list.any { !it.ok }) Text(tr(app, "Failing lines mean the site moved or changed its pages. Try another address, or update the app.",
                "الأسطر الفاشلة تعني أن الموقع انتقل أو تغيرت صفحاته. جرّب عنواناً آخر أو حدّث التطبيق."), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (results == null) Text(tr(app, "If WitAnime moves, enter its new address, check it, then use it. Followed anime and progress are kept.",
        "إذا انتقل الموقع، أدخل عنوانه الجديد وافحصه ثم استخدمه. تبقى المتابعات والتقدم كما هي."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Section(title: String, icon: ImageVector, accent: Color, content: @Composable () -> Unit) {
    val spots = LocalSettingsSpots.current
    Column(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { spots[title] = it.positionInParent().y.toInt() }
            .celestialCard(RoundedCornerShape(22.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f))
                    .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(17.dp))
            }
            Text(uiText(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = Celestial.Ink)
        }
        content()
    }
}

@Composable
private fun Label(text: String) = Text(uiText(text), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Celestial.Ink.copy(alpha = 0.85f))

@Composable
private fun PalettePickerGrid(selectedId: String, isAr: Boolean, onPick: (String) -> Unit) {
    val rows = remember { OrbitPalette.entries.chunked(2) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { p ->
                    val selected = p.id == selectedId
                    val swatchPrimary = if (Celestial.isLight) p.lightPrimary else p.primary
                    val swatchSecondary = if (Celestial.isLight) p.lightSecondary else p.secondary
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) swatchPrimary.copy(alpha = if (Celestial.isLight) 0.14f else 0.16f)
                                else Celestial.SubtleFill
                            )
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) swatchPrimary else Celestial.CardBorder,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { onPick(p.id) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Celestial mini-tile preview (mirrors the Design Studio palette card)
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    Brush.linearGradient(listOf(p.obsidianBg, p.primary.copy(alpha = 0.72f), p.secondary.copy(alpha = 0.85f)))
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                                    .background(p.primary.copy(alpha = 0.45f))
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (isAr) p.nameAr else p.nameEn,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Celestial.Ink,
                                maxLines = 1
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(swatchPrimary))
                                Box(Modifier.size(9.dp).clip(CircleShape).background(swatchSecondary))
                                Text(p.hexLabel, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> PillRow(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val active = option == selected
            Text(
                label(option),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                color = if (active) Celestial.OnViolet else Celestial.Ink.copy(alpha = 0.8f),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) Celestial.Violet else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, if (active) Celestial.Violet else Celestial.CardBorder, RoundedCornerShape(50))
                    .clickable { onPick(option) }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun Toggle(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Celestial.SubtleFill)
            .clickable { onChange(!value) }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(uiText(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun OrderList(items: List<String>, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { index, item ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Celestial.SubtleFill)
                    .border(1.dp, Celestial.CardBorder, RoundedCornerShape(14.dp))
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
            ) {
                Text("${index + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, color = Celestial.Violet,
                    modifier = Modifier.padding(end = 10.dp))
                Text(item, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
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
