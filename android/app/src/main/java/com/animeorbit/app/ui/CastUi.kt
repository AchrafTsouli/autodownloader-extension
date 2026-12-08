package com.animeorbit.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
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
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
 * phone's own screen mirroring for sources that cannot be cast.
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
    // A TV can be both a Cast device and a DLNA renderer; Cast is the better connection.
    val devices = castDevices + dlnaDevices.filter { dlna -> castDevices.none { it.name.equals(dlna.name, ignoreCase = true) } }

    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Cast to a TV", "إرسال إلى التلفاز"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { round++ }, enabled = allowed) { Icon(Icons.Filled.Refresh, tr(app, "Search again", "بحث مجدداً")) }
            }
            if (!allowed) {
                Text(tr(app, "Anime Orbit needs permission to find TVs on your Wi-Fi.", "يحتاج التطبيق إذناً للعثور على أجهزة التلفاز في شبكتك."),
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                Row(Modifier.padding(horizontal = 12.dp)) {
                    TextButton(onClick = { permission.launch(LOCAL_NETWORK) }) { Text(tr(app, "Allow", "سماح")) }
                    if (asked) TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)))
                    }) { Text(tr(app, "App settings", "إعدادات التطبيق")) }
                }
            }
            devices.forEach { device ->
                ListItem(
                    headlineContent = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text((if (device.kind == CastKind.GOOGLE_CAST) "Google Cast" else "DLNA") + " · " + device.detail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { Icon(if (device.kind == CastKind.GOOGLE_CAST) Icons.Filled.Cast else Icons.Filled.Tv, null) },
                    modifier = Modifier.clickable { pick(device) }
                )
            }
            if (allowed && devices.isEmpty() && !searching) Text(
                tr(app, "No TV found. The phone and the TV must be on the same Wi-Fi, and the TV must be on.",
                    "لم يُعثر على تلفاز. يجب أن يكون الهاتف والتلفاز على نفس شبكة Wi-Fi وأن يكون التلفاز مشغلاً."),
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
            if (!castAvailable) Text(tr(app, "Google Cast is not available on this phone; DLNA TVs still work.", "خدمة Google Cast غير متاحة على هذا الهاتف؛ أجهزة DLNA تعمل."),
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ListItem(
                headlineContent = { Text(tr(app, "Mirror the phone's screen", "عرض شاشة الهاتف")) },
                supportingContent = { Text(tr(app, "Smart View: for servers that only play in the website's player", "Smart View: للسيرفرات التي تعمل فقط في مشغل الموقع")) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.ScreenShare, null) },
                modifier = Modifier.clickable {
                    dismiss()
                    runCatching { context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                }
            )
        }
    }
}

/**
 * Shown in the player while an episode plays on a TV: a remote control.
 * Leaving it keeps the TV playing (the notification has the same controls).
 */
@Composable
fun CastPanel(app: OrbitApp, onBack: () -> Unit, onEpisodes: (() -> Unit)?) {
    val episode = Casting.episode ?: return
    val status = Casting.status
    val duration = status?.durationMs ?: 0
    var dragging by remember { mutableStateOf<Float?>(null) }
    val playing = status?.state == RemoteState.PLAYING
    val waiting = Casting.message != null && !Casting.problem
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AsyncImage(episode.poster, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().blur(24.dp).alpha(0.35f))
        Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarIcon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), onBack)
            Spacer(Modifier.weight(1f))
            onEpisodes?.let { BarIcon(Icons.AutoMirrored.Filled.List, tr(app, "Episodes", "الحلقات"), it) }
        }
        Column(Modifier.align(Alignment.Center).safeDrawingPadding().padding(horizontal = 32.dp).widthIn(max = 560.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CastConnected, null, tint = Accent, modifier = Modifier.size(20.dp))
                Text(tr(app, "  Playing on ${Casting.deviceName}", "  يعمل على ${Casting.deviceName}"), color = Accent, style = MaterialTheme.typography.labelLarge)
            }
            Text(episode.title + (episode.ref.number?.let { " · E$it" } ?: ""), color = Color.White, style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (waiting) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("  " + Casting.message.orEmpty(), color = Color.LightGray)
            }
            if (Casting.problem) {
                Text(Casting.message.orEmpty(), color = Color.White, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { Casting.retry() }) { Text(tr(app, "Play on TV again", "التشغيل على التلفاز مجدداً")) }
                    TextButton(onClick = { Casting.stop() }) { Text(tr(app, "Stop casting", "إيقاف الإرسال"), color = Color.White) }
                }
            } else {
                val position = dragging?.let { (it * duration).toLong() } ?: status?.positionMs ?: 0
                Slider(value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = { dragging = it }, enabled = duration > 0 && !waiting,
                    onValueChangeFinished = { dragging?.let { Casting.seekTo((it * duration).toLong()) }; dragging = null })
                Row(Modifier.fillMaxWidth()) {
                    Text(clock(position), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) clock(duration) else "--:--", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconButton(onClick = { Casting.seekBy(-10_000) }, enabled = !waiting) { Icon(Icons.Filled.Replay10, tr(app, "Back 10 s", "رجوع 10 ث"), tint = Color.White) }
                    FilledIconButton(onClick = { Casting.togglePause() }, enabled = !waiting, modifier = Modifier.size(64.dp)) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, tr(app, if (playing) "Pause" else "Play", if (playing) "إيقاف مؤقت" else "تشغيل"), Modifier.size(36.dp))
                    }
                    IconButton(onClick = { Casting.seekBy(10_000) }, enabled = !waiting) { Icon(Icons.Filled.Forward10, tr(app, "Forward 10 s", "تقديم 10 ث"), tint = Color.White) }
                    if (Casting.next != null) IconButton(onClick = { Casting.playNext() }) { Icon(Icons.Filled.SkipNext, tr(app, "Next episode", "الحلقة التالية"), tint = Color.White) }
                }
                // Same skip as the phone's player (Settings > Playback > skip length), for openings.
                val skip = app.library.value.settings.skipSeconds
                if (skip > 0) FilledTonalButton(onClick = { Casting.seekBy(skip * 1000L) }, enabled = !waiting) {
                    Icon(Icons.Filled.FastForward, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(tr(app, "Skip intro (${skip}s)", "تخطي المقدمة (${skip} ث)"), Modifier.padding(start = 6.dp))
                }
                Casting.volume?.let { level ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { Casting.setVolume(level - 5) }) { Icon(Icons.AutoMirrored.Filled.VolumeDown, tr(app, "Volume down", "خفض الصوت"), tint = Color.White) }
                        Text("$level%", color = Color.White)
                        IconButton(onClick = { Casting.setVolume(level + 5) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, tr(app, "Volume up", "رفع الصوت"), tint = Color.White) }
                    }
                }
                TextButton(onClick = { Casting.stop() }) { Text(tr(app, "Stop casting and watch on the phone", "إيقاف الإرسال والمشاهدة على الهاتف"), color = Color.White) }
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
