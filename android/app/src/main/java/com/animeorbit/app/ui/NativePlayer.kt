package com.animeorbit.app.ui

import android.net.Uri
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.download.StreamStore
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.player.SubtitleRenderers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** PlayerView owns frame/seekbar updates. Compose observes only controls and coarse status. */
@OptIn(UnstableApi::class)
@Composable
fun NativeVideo(
    app: OrbitApp, activity: MainActivity, item: MediaItem, headers: Map<String, String>,
    startAt: Long, quality: String, sourceLabel: String,
    onProgress: (Long, Long) -> Unit, onEnded: () -> Unit, onError: (String) -> Unit,
    dataSource: DataSource.Factory? = null,
    /** The top bar, shown while the controls are; it places the given actions (lock, options) in its row. */
    overlay: @Composable (visible: Boolean, actions: @Composable RowScope.() -> Unit) -> Unit
) {
    val settings by rememberLibrary(app) { it.settings }
    val progressCallback by rememberUpdatedState(onProgress)
    val endedCallback by rememberUpdatedState(onEnded)
    val errorCallback by rememberUpdatedState(onError)
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val delayUs = remember { AtomicLong(settings.subtitleDelayMs * 1000) }
    var locked by remember(item) { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var options by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }
    var externalSubtitle by remember(item.mediaId, item.localConfiguration?.uri) { mutableStateOf<Uri?>(null) }
    var externalMime by remember { mutableStateOf(MimeTypes.APPLICATION_SUBRIP) }
    var showOutro by remember { mutableStateOf(false) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    val player = remember(item) {
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(StreamStore.httpClient)
            .setUserAgent(app.userAgent).setDefaultRequestProperties(headers)
        val source = androidx.media3.datasource.DefaultDataSource.Factory(activity, dataSource ?: http)
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 1_000, 2_000)
            .setTargetBufferBytes(48 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        ExoPlayer.Builder(activity, SubtitleRenderers(activity, delayUs).setEnableDecoderFallback(true))
            .setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(activity))
            .setMediaSourceFactory(DefaultMediaSourceFactory(source)).setLoadControl(load).build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setMediaItem(item, startAt.coerceAtLeast(0))
                prepare(); playWhenReady = true
            }
    }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { activity.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = runCatching { activity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else ""
            } }.getOrDefault("").orEmpty()
            externalMime = when (name.substringAfterLast('.').lowercase()) {
                "vtt" -> MimeTypes.TEXT_VTT; "ass", "ssa" -> MimeTypes.TEXT_SSA; else -> MimeTypes.APPLICATION_SUBRIP
            }
            externalSubtitle = uri
        }
    }
    LaunchedEffect(player, externalSubtitle) {
        val uri = externalSubtitle ?: return@LaunchedEffect
        val config = MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(externalMime)
            .setLabel("Imported subtitles").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        val position = player.currentPosition
        val playing = player.playWhenReady
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
        player.setMediaItem(item.buildUpon().setSubtitleConfigurations(listOf(config)).build(), position)
        player.prepare(); player.playWhenReady = playing
    }
    LaunchedEffect(player, settings.playbackSpeed) { player.setPlaybackSpeed(settings.playbackSpeed.coerceIn(0.25f, 3f)) }
    LaunchedEffect(player, settings.quality, settings.qualityCeiling) {
        val height = PlaybackPolicy.height(settings.quality)
        val selector = player.trackSelector as androidx.media3.exoplayer.trackselection.DefaultTrackSelector
        selector.setParameters(selector.buildUponParameters()
            .setMaxVideoSize(Int.MAX_VALUE, if (settings.quality == "Auto") Int.MAX_VALUE else height)
            .setExceedVideoConstraintsIfNecessary(!settings.qualityCeiling))
    }
    LaunchedEffect(player, settings.enhance) { player.setVideoEffects(Enhance.effects(settings.enhance)) }
    LaunchedEffect(settings.subtitleDelayMs) { delayUs.set(settings.subtitleDelayMs * 1000); player.seekTo(player.currentPosition) }
    LaunchedEffect(feedback) { if (feedback != null) { delay(900); feedback = null } }
    BackHandler(locked) { locked = false }
    DisposableEffect(player, lifecycle) {
        com.animeorbit.app.player.PlaybackLoad.enter()
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    progressCallback(player.duration, player.duration); endedCallback()
                }
            }
            override fun onTracksChanged(tracks: Tracks) { tracksVersion++ }
            override fun onPlayerError(error: PlaybackException) { if (player.duration > 0) progressCallback(player.currentPosition, player.duration); errorCallback(error.errorCodeName) }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activity.pipAllowed = isPlaying; activity.refreshPip()
            }
        }
        var resume = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !activity.isInPictureInPictureMode) {
                resume = player.playWhenReady; player.pause()
                if (player.duration > 0) progressCallback(player.currentPosition, player.duration)
            } else if (event == Lifecycle.Event.ON_START && resume) { resume = false; player.play() }
        }
        player.addListener(listener); lifecycle.addObserver(observer)
        onDispose {
            if (player.duration > 0) progressCallback(player.currentPosition, player.duration)
            lifecycle.removeObserver(observer); player.removeListener(listener); player.release()
            playerView = null
            com.animeorbit.app.player.PlaybackLoad.leave()
        }
    }
    // One lightweight watchdog; no library updates on every second/frame.
    LaunchedEffect(player) {
        var bufferSince = 0L
        var lastSave = 0L
        var failed = false
        while (true) {
            delay(1_000)
            val now = android.os.SystemClock.elapsedRealtime()
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                if (bufferSince == 0L) bufferSince = now
                if (!failed && now - bufferSince >= 25_000) { failed = true; if (player.duration > 0) progressCallback(player.currentPosition, player.duration); errorCallback("Buffering timed out"); player.pause() }
            } else bufferSince = 0L
            if (player.isPlaying && player.duration > 0 && now - lastSave >= 10_000) {
                progressCallback(player.currentPosition, player.duration); lastSave = now
            }
            showOutro = player.duration > 180_000 && player.duration - player.currentPosition in 1..90_000
            if (controls || options || buffering) {
                val format = player.videoFormat
                status = "$sourceLabel · ${format?.height?.takeIf { it > 0 }?.let { "${it}p" } ?: quality}" +
                    (format?.bitrate?.takeIf { it > 0 }?.let { " · ${it / 1000} kb/s" } ?: "") +
                    tr(app, " · buffer ${player.totalBufferedDuration / 1000}s", " · مخزن ${player.totalBufferedDuration / 1000} ث")
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { context -> PlayerView(context).apply {
            this.player = player; playerView = this
            setShowNextButton(false); setShowPreviousButton(false)
            setShowSubtitleButton(true)
            // Speed, tracks and quality live in the app's own Playback options (top bar), so the
            // player's duplicate settings gear is hidden.
            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)?.visibility = android.view.View.GONE
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controls = it == android.view.View.VISIBLE })
            attachPlayerGestures(this, player, activity, { locked }, { app.library.value.settings.seekSeconds }) { feedback = it }
        } }, update = { view ->
            view.keepScreenOn = player.playWhenReady
            view.useController = !locked && !activity.inPip
            view.resizeMode = when (settings.resizeMode) { "fill" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; "original" -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT; else -> AspectRatioFrameLayout.RESIZE_MODE_FIT }
            view.subtitleView?.apply {
                setFractionalTextSize(0.0533f * settings.subtitleSize)
                setStyle(CaptionStyleCompat(android.graphics.Color.WHITE,
                    if (settings.subtitleBackground) 0x99000000.toInt() else android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
            }
        }, modifier = Modifier.fillMaxSize())
        if (!activity.inPip) {
            if (!locked) {
                overlay(controls) {
                    BarIcon(Icons.Filled.Lock, tr(app, "Lock screen", "قفل الشاشة")) { locked = true; playerView?.hideController() }
                    BarIcon(Icons.Filled.Tune, tr(app, "Playback options", "خيارات التشغيل")) { options = true }
                }
                // Small chips kept above the player's seek bar instead of on it.
                if (controls && settings.skipSeconds > 0) SkipChip(Icons.Filled.FastForward, "${settings.skipSeconds}s",
                    Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 16.dp, bottom = 112.dp)) {
                    val duration = player.duration
                    if (duration > 0) player.seekTo((player.currentPosition + settings.skipSeconds * 1000L).coerceAtMost(duration))
                }
                if (controls && showOutro) SkipChip(Icons.Filled.SkipNext, tr(app, "Skip ending", "تخطي النهاية"),
                    Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 16.dp, bottom = 160.dp)) {
                    player.seekTo(player.duration.coerceAtLeast(0)); feedback = tr(app, "Skipped ending", "تم تخطي النهاية")
                }
            } else {
                // This layer consumes touches over the native view, including its child controls.
                Box(Modifier.fillMaxSize().background(Color.Transparent).playerTouchBlock())
                SkipChip(Icons.Filled.LockOpen, tr(app, "Unlock", "فتح القفل"), Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(16.dp)) {
                    locked = false; playerView?.showController()
                }
            }
            if (buffering && !locked) Column(Modifier.align(Alignment.Center).background(Color(0xB3000000)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Text(tr(app, "Buffering…", "جارٍ التخزين المؤقت…"), color = Color.White)
            }
            feedback?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color(0xB3000000)).padding(14.dp)) }
        }
    }
    if (options) AlertDialog(onDismissRequest = { options = false }, title = { Text(tr(app, "Playback", "التشغيل")) },
        text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr(app, "Speed (hold the video for 2×)", "السرعة (اضغط مطولاً لسرعة 2×)"))
            ChoiceRow(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f), settings.playbackSpeed, { "${it}×" }) { speed -> app.library.settings { it.copy(playbackSpeed = speed) } }
            Text(tr(app, "Picture fit", "أبعاد الصورة"))
            ChoiceRow(listOf("fit", "fill", "original"), settings.resizeMode, { it }) { mode -> app.library.settings { it.copy(resizeMode = mode) } }
            Text(tr(app, "Picture enhancement", "تحسين الصورة"))
            ChoiceRow(ENHANCE_LABELS.keys.toList(), settings.enhance, { ENHANCE_LABELS[it].orEmpty() }) { mode -> app.library.settings { it.copy(enhance = mode) } }
            Text(tr(app, "Audio and subtitles", "الصوت والترجمة"))
            key(tracksVersion) {
                TrackChoices(player, C.TRACK_TYPE_AUDIO)
                TrackChoices(player, C.TRACK_TYPE_TEXT)
            }
            TextButton(onClick = { subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream", "*/*")) }) { Text(tr(app, "Import SRT / VTT / ASS", "استيراد SRT / VTT / ASS")) }
            Text(tr(app, "Subtitle size", "حجم الترجمة"))
            ChoiceRow(listOf(0.8f, 1f, 1.2f, 1.5f), settings.subtitleSize, { "${(it * 100).toInt()}%" }) { size -> app.library.settings { it.copy(subtitleSize = size) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(app, "Subtitle background", "خلفية الترجمة"), Modifier.weight(1f))
                Switch(settings.subtitleBackground, { value -> app.library.settings { it.copy(subtitleBackground = value) } })
            }
            Text(tr(app, "Subtitle delay: ${settings.subtitleDelayMs} ms", "تأخير الترجمة: ${settings.subtitleDelayMs} مللي ثانية"))
            Row {
                TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = (it.subtitleDelayMs - 250).coerceAtLeast(-10_000)) } }) { Text(uiText("−250 ms")) }
                TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = 0) } }) { Text(uiText("0")) }
                TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = (it.subtitleDelayMs + 250).coerceAtMost(10_000)) } }) { Text(uiText("+250 ms")) }
            }
            Text(tr(app, "Burned-in subtitles cannot be changed. External subtitles apply to this playback session.", "لا يمكن تعديل الترجمة المدمجة في الصورة. الترجمة الخارجية تخص جلسة التشغيل الحالية."), style = MaterialTheme.typography.bodySmall)
            Text(status, style = MaterialTheme.typography.bodySmall)
        } }, confirmButton = { TextButton(onClick = { options = false }) { Text(tr(app, "Done", "تم")) } })
}

/** A compact translucent pill (icon + short label) for skip and unlock actions over the video. */
@Composable
private fun SkipChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = Color(0x99000000),
        contentColor = Color.White, modifier = modifier) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun <T> ChoiceRow(values: List<T>, current: T, label: (T) -> String, onPick: (T) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(values.size) { index -> val value = values[index]; FilterChip(value == current, { onPick(value) }, { Text(label(value)) }) }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TrackChoices(player: ExoPlayer, type: Int) {
    val groups = player.currentTracks.groups.filter { it.type == type }
    TextButton(onClick = { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .clearOverridesOfType(type).setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT).build() }) { Text(if (type == C.TRACK_TYPE_TEXT) "Subtitles off" else "Audio: automatic") }
    groups.forEach { group -> (0 until group.length).filter { group.isTrackSupported(it) }.forEach { index ->
        val format = group.getTrackFormat(index)
        TextButton(onClick = { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build() }) {
            Text((if (group.isTrackSelected(index)) "✓ " else "") + (format.label ?: format.language ?: "Track ${index + 1}"))
        }
    } }
}

private fun Modifier.playerTouchBlock(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) { val event = awaitPointerEvent(); event.changes.forEach { it.consume() } } }
}

@android.annotation.SuppressLint("ClickableViewAccessibility")
private fun attachPlayerGestures(view: PlayerView, player: ExoPlayer, activity: MainActivity, locked: () -> Boolean,
                                 seekSeconds: () -> Int, show: (String) -> Unit) {
    val audio = activity.getSystemService(android.media.AudioManager::class.java)
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var dragging = false; var doubleTap = false; var boosting = false; var speed = 1f
    var brightness = 0.5f; var volume = 0
    fun stopBoost() { if (boosting) { boosting = false; player.setPlaybackSpeed(speed); show("${speed}×") } }
    val detector = android.view.GestureDetector(activity, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTap = true
            val seconds = seekSeconds().coerceIn(5, 60); val amount = seconds * 1000L
            when {
                e.x < view.width / 3f -> { player.seekTo((player.currentPosition - amount).coerceAtLeast(0)); show("−${seconds}s") }
                e.x > view.width * 2 / 3f -> { player.seekTo((player.currentPosition + amount).coerceAtMost(player.duration.coerceAtLeast(0))); show("+${seconds}s") }
                else -> if (player.isPlaying) player.pause() else player.play()
            }
            return true
        }
        override fun onLongPress(e: MotionEvent) { if (player.isPlaying) { speed = player.playbackParameters.speed; boosting = true; player.setPlaybackSpeed(2f); show("2×") } }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (e1 == null || boosting) return false
            val move = e1.y - e2.y
            if (!dragging) {
                if (kotlin.math.abs(move) < 40 || kotlin.math.abs(move) < kotlin.math.abs(e2.x - e1.x)) return false
                dragging = true
                brightness = activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            }
            val fraction = move / view.height.coerceAtLeast(1) * 1.4f
            if (e1.x < view.width / 2f) {
                val value = (brightness + fraction).coerceIn(0.02f, 1f)
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = value }; show("☀ ${(value * 100).toInt()}%")
            } else {
                val value = (volume + fraction * maxVolume).toInt().coerceIn(0, maxVolume)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, value, 0); show("Volume ${value * 100 / maxVolume}%")
            }
            return true
        }
    })
    view.setOnTouchListener { _, event ->
        if (locked()) return@setOnTouchListener true
        detector.onTouchEvent(event)
        val consumed = dragging || doubleTap || boosting
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) { stopBoost(); dragging = false; doubleTap = false }
        consumed
    }
}
