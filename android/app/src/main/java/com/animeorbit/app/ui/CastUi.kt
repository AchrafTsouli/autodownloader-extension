package com.animeorbit.app.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.cast.CastDevice
import com.animeorbit.app.cast.CastKind
import com.animeorbit.app.cast.Casting
import com.animeorbit.app.cast.Dlna
import com.animeorbit.app.cast.DlnaTarget
import com.animeorbit.app.cast.GoogleCast
import com.animeorbit.app.cast.RemoteState
import kotlinx.coroutines.launch

/** Android 17 asks before an app may talk to other devices on the Wi-Fi. */
private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private fun needsLocalNetworkPermission() = Build.VERSION.SDK_INT >= 37

/**
 * Picks a TV: Google Cast devices and DLNA TVs on the same Wi-Fi, plus the
 * phone's own screen mirroring — Celestial glass sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastSheet(app: OrbitApp, dismiss: () -> Unit, pick: (CastDevice) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun granted() = !needsLocalNetworkPermission() || context.checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(granted()) }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    LaunchedEffect(Unit) { if (!allowed) permission.launch(LOCAL_NETWORK) }

    var castDevices by remember { mutableStateOf<List<CastDevice>>(emptyList()) }
    var dlnaDevices by remember { mutableStateOf<List<CastDevice>>(emptyList()) }
    var castAvailable by remember { mutableStateOf(true) }
    var searching by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    if (allowed) {
        DisposableEffect(Unit) {
            var stop: (() -> Unit)? = null
            var disposed = false
            scope.launch {
                if (GoogleCast.context(context) == null) castAvailable = false
                else if (!disposed) stop = GoogleCast.watch(context) { castDevices = it }
            }
            onDispose { disposed = true; stop?.invoke() }
        }
        LaunchedEffect(round) {
            searching = true
            runCatching {
                Dlna.discover(context) { renderer ->
                    val device = CastDevice("dlna:${renderer.udn}", renderer.name, renderer.model.ifEmpty { "DLNA" }, CastKind.DLNA) { DlnaTarget(renderer) }
                    scope.launch { if (dlnaDevices.none { it.id == device.id }) dlnaDevices = dlnaDevices + device }
                }
            }
            searching = false
        }
    }
    val devices = castDevices + dlnaDevices.filter { dlna -> castDevices.none { it.name.equals(dlna.name, ignoreCase = true) } }

    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Celestial.Aurora.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Cast, null, tint = Celestial.Aurora, modifier = Modifier.size(18.dp))
                }
                Text(tr(app, "Cast to a TV", "إرسال إلى التلفاز"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Celestial.Aurora)
                else IconButton(onClick = { round++ }, enabled = allowed) { Icon(Icons.Filled.Refresh, tr(app, "Search again", "بحث مجدداً")) }
            }
            if (!allowed) {
                Column(Modifier.fillMaxWidth().celestialCard(RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr(app, "Anime Orbit needs permission to find TVs on your Wi-Fi.", "يحتاج التطبيق إذناً للعثور على أجهزة التلفاز في شبكتك."),
                        style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { permission.launch(LOCAL_NETWORK) }, shape = RoundedCornerShape(50)) { Text(tr(app, "Allow", "سماح")) }
                        if (asked) TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                        }) { Text(tr(app, "App settings", "إعدادات التطبيق")) }
                    }
                }
            }
            devices.forEach { device ->
                val isCast = device.kind == CastKind.GOOGLE_CAST
                val accent = if (isCast) Celestial.Aurora else Celestial.Violet
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(RoundedCornerShape(16.dp), borderColor = accent.copy(alpha = 0.35f))
                        .clickable { pick(device) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        Icon(if (isCast) Icons.Filled.Cast else Icons.Filled.Tv, null, tint = accent, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((if (isCast) "Google Cast" else "DLNA") + " · " + device.detail,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (allowed && devices.isEmpty() && !searching) {
                Text(
                    tr(app, "No TV found. The phone and the TV must be on the same Wi-Fi, and the TV must be on.",
                        "لم يُعثر على تلفاز. يجب أن يكون الهاتف والتلفاز على نفس شبكة Wi-Fi وأن يكون التلفاز مشغلاً."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!castAvailable) {
                Text(tr(app, "Google Cast is not available on this phone; DLNA TVs still work.", "خدمة Google Cast غير متاحة على هذا الهاتف؛ أجهزة DLNA تعمل."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = Celestial.CardBorder)
            Row(
                Modifier
                    .fillMaxWidth()
                    .celestialCard(RoundedCornerShape(16.dp))
                    .clickable {
                        dismiss()
                        runCatching { context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Celestial.GlassLight), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ScreenShare, null, tint = Celestial.Ink, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(tr(app, "Mirror the phone's screen", "عرض شاشة الهاتف"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(tr(app, "Smart View: for servers that only play in the website's player", "Smart View: للسيرفرات التي تعمل فقط في مشغل الموقع"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Celestial Cinema TV remote shown while an episode casts to a TV.
 */
@Composable
fun CastPanel(app: OrbitApp, onBack: () -> Unit, onEpisodes: (() -> Unit)?) {
    val episode = Casting.episode ?: return
    val status = Casting.status
    val duration = status?.durationMs ?: 0
    var dragging by remember { mutableStateOf<Float?>(null) }
    val playing = status?.state == RemoteState.PLAYING
    val waiting = Casting.message != null && !Casting.problem
    val aura = rememberPosterAura(episode.poster)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AsyncImage(episode.poster, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(28.dp).alpha(0.32f))
        CelestialAuraBackdrop(aura, Modifier.fillMaxSize(), intensity = 0.42f)

        // Floating frosted top capsules
        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.celestialGlass(CircleShape, fill = Celestial.GlassPhoto)) {
                BarIcon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), onBack)
            }
            Spacer(Modifier.weight(1f))
            onEpisodes?.let {
                Box(Modifier.celestialGlass(CircleShape, fill = Celestial.GlassPhoto)) {
                    BarIcon(Icons.AutoMirrored.Filled.List, tr(app, "Episodes", "الحلقات"), it)
                }
            }
        }

        Column(
            Modifier
                .align(Alignment.Center)
                .safeDrawingPadding()
                .padding(horizontal = 24.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .celestialGlass(RoundedCornerShape(26.dp), borderColor = Celestial.Aurora.copy(alpha = 0.35f), fill = Celestial.GlassPhoto)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Celestial.Aurora.copy(alpha = 0.16f))
                    .border(1.dp, Celestial.Aurora.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Icon(Icons.Filled.CastConnected, null, tint = Celestial.Aurora, modifier = Modifier.size(16.dp))
                Text(tr(app, "  Playing on ${Casting.deviceName}", "  يعمل على ${Casting.deviceName}"),
                    color = Celestial.Aurora, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }

            Text(episode.title + (episode.ref.number?.let { " · E$it" } ?: ""), color = Color.White, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)

            if (waiting) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Celestial.Violet)
                Text("  " + Casting.message.orEmpty(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
            }

            if (Casting.problem) {
                Text(Casting.message.orEmpty(), color = Celestial.Rose, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { Casting.retry() }, shape = RoundedCornerShape(50)) { Text(tr(app, "Play on TV again", "التشغيل على التلفاز مجدداً")) }
                    TextButton(onClick = { Casting.stop() }) { Text(tr(app, "Stop casting", "إيقاف الإرسال"), color = Color.White) }
                }
            } else {
                val position = dragging?.let { (it * duration).toLong() } ?: status?.positionMs ?: 0
                Slider(
                    value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = { dragging = it }, enabled = duration > 0 && !waiting,
                    onValueChangeFinished = { dragging?.let { Casting.seekTo((it * duration).toLong()) }; dragging = null }
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(clock(position), color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) clock(duration) else "--:--", color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconButton(onClick = { Casting.seekBy(-10_000) }, enabled = !waiting) { Icon(Icons.Filled.Replay10, tr(app, "Back 10 s", "رجوع 10 ث"), tint = Color.White) }
                    FilledIconButton(
                        onClick = { Casting.togglePause() }, enabled = !waiting,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Celestial.Violet, contentColor = Celestial.OnViolet),
                        modifier = Modifier.size(64.dp)
                    ) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, tr(app, if (playing) "Pause" else "Play", if (playing) "إيقاف مؤقت" else "تشغيل"), Modifier.size(34.dp))
                    }
                    IconButton(onClick = { Casting.seekBy(10_000) }, enabled = !waiting) { Icon(Icons.Filled.Forward10, tr(app, "Forward 10 s", "تقديم 10 ث"), tint = Color.White) }
                    if (Casting.next != null) IconButton(onClick = { Casting.playNext() }) { Icon(Icons.Filled.SkipNext, tr(app, "Next episode", "الحلقة التالية"), tint = Color.White) }
                }
                val skip = app.library.value.settings.skipSeconds
                if (skip > 0) {
                    Row(
                        modifier = Modifier
                            .celestialGlass(RoundedCornerShape(50), borderColor = Celestial.Amber.copy(alpha = 0.45f), fill = Celestial.GlassPhoto)
                            .clickable(enabled = !waiting) { Casting.seekBy(skip * 1000L) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Filled.FastForward, contentDescription = null, tint = Celestial.Amber, modifier = Modifier.size(18.dp))
                        Text(tr(app, "Skip intro (${skip}s)", "تخطي المقدمة (${skip} ث)"), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
                Casting.volume?.let { level ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.celestialGlass(RoundedCornerShape(50), fill = Celestial.GlassPhoto).padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        IconButton(onClick = { Casting.setVolume(level - 5) }) { Icon(Icons.AutoMirrored.Filled.VolumeDown, tr(app, "Volume down", "خفض الصوت"), tint = Color.White) }
                        Text("$level%", color = Color.White, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { Casting.setVolume(level + 5) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, tr(app, "Volume up", "رفع الصوت"), tint = Color.White) }
                    }
                }
                TextButton(onClick = { Casting.stop() }) {
                    Text(tr(app, "Stop casting and watch on the phone", "إيقاف الإرسال والمشاهدة على الهاتف"), color = Color.White.copy(alpha = 0.78f))
                }
            }
        }

        val next = Casting.next
        Casting.countdown?.let { seconds -> if (next != null) UpNextCard(app, episode.poster, episode.title, next, seconds, app.library.value.settings.nextCountdown,
            Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp), onPlay = { Casting.playNext() }, onCancel = { Casting.cancelCountdown() }) }
    }
}

private fun clock(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
}
