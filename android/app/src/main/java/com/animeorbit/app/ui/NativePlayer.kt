package com.animeorbit.app.ui

import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Replay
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
    /** When > 0, a stream shorter than this is treated as a failure (an advert captured instead of the episode). */
    minDurationMs: Long = 0,
    /** Cast button: called with the current position. */
    onCast: ((Long) -> Unit)? = null,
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
    var audioSessionId by remember(item) { mutableIntStateOf(C.AUDIO_SESSION_ID_UNSET) }
    var appliedEnhance by remember(item) { mutableStateOf(app.library.value.settings.enhance) }
    /** Brightness or volume being changed by a swipe: kind ("brightness"/"volume") and 0..1. */
    var level by remember { mutableStateOf<Pair<String, Float>?>(null) }
    /** Double-tap seek ripple: (isForward, accumulatedSeconds, seq). */
    var seekRipple by remember { mutableStateOf<Triple<Boolean, Int, Int>?>(null) }
    /** Floating scrubber preview capsule: (targetMs, durationMs, deltaMs). */
    var scrubPreview by remember { mutableStateOf<Triple<Long, Long, Long>?>(null) }
    /** "Resumed at 12:30 · Start over", for a few seconds after opening a half-watched episode. */
    var resumeChip by remember(item) { mutableStateOf(startAt > 10_000) }
    val player = remember(item) {
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(StreamStore.httpClient)
            .setUserAgent(app.userAgent).setDefaultRequestProperties(headers)
        val source = androidx.media3.datasource.DefaultDataSource.Factory(activity, dataSource ?: com.animeorbit.app.site.HostDataSourceFactory(http, readAhead = true))
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 50_000, 1_000, 2_000)
            .setTargetBufferBytes(48 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        ExoPlayer.Builder(activity, SubtitleRenderers(activity, delayUs).setEnableDecoderFallback(true))
            .setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(activity))
            .setMediaSourceFactory(DefaultMediaSourceFactory(source)).setLoadControl(load).build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setVideoEffects(Enhance.effects(app.library.value.settings.enhance))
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
    // Re-apply Picture Enhancement cleanly at runtime (Media3 needs re-prepare to rebuild GL effects).
    LaunchedEffect(player, settings.enhance) {
        if (settings.enhance == appliedEnhance) return@LaunchedEffect
        appliedEnhance = settings.enhance
        val pos = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        player.setVideoEffects(Enhance.effects(settings.enhance))
        player.prepare()
        player.seekTo(pos)
        player.playWhenReady = wasPlaying
    }
    // Hardware Audio Boost via LoudnessEnhancer bound to the player's real active audioSessionId.
    DisposableEffect(player, audioSessionId, settings.audioBoost) {
        val boost = settings.audioBoost.coerceIn(0, 200)
        val sid = audioSessionId.takeIf { it != C.AUDIO_SESSION_ID_UNSET && it > 0 }
        val enhancer = if (boost > 0 && sid != null) runCatching {
            LoudnessEnhancer(sid).apply {
                setTargetGain(boost * 10)
                enabled = true
            }
        }.getOrNull() else null
        onDispose { runCatching { enhancer?.release() } }
    }
    // Keep video scaling synced immediately (works with 1440p/Sharpen GL effects too!).
    LaunchedEffect(playerView, player, settings.resizeMode) {
        val view = playerView ?: return@LaunchedEffect
        applyVideoFit(view, player, settings.resizeMode)
    }
    LaunchedEffect(settings.subtitleDelayMs) { delayUs.set(settings.subtitleDelayMs * 1000); player.seekTo(player.currentPosition) }
    LaunchedEffect(feedback) { if (feedback != null) { delay(900); feedback = null } }
    LaunchedEffect(level) { if (level != null) { delay(900); level = null } }
    LaunchedEffect(seekRipple) { if (seekRipple != null) { delay(850); seekRipple = null } }
    LaunchedEffect(resumeChip) { if (resumeChip) { delay(8_000); resumeChip = false } }
    // Sleep timer: the clock runs in PlayerScreen; every native player pauses when it fires.
    val sleepFired = com.animeorbit.app.player.SleepTimer.fired
    LaunchedEffect(sleepFired) { if (sleepFired > 0 && player.isPlaying) { player.pause(); feedback = tr(app, "Sleep timer: paused", "مؤقت النوم: تم الإيقاف") } }
    BackHandler(locked) { locked = false }
    DisposableEffect(player, lifecycle) {
        com.animeorbit.app.player.PlaybackLoad.enter()
        val listener = object : Player.Listener {
            var checkedLength = false
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    if (player.audioSessionId != C.AUDIO_SESSION_ID_UNSET && player.audioSessionId > 0) {
                        audioSessionId = player.audioSessionId
                    }
                    if (!checkedLength && minDurationMs > 0 && player.duration != C.TIME_UNSET) {
                        checkedLength = true
                        if (player.duration < minDurationMs) { player.pause(); errorCallback("Stream too short (${player.duration / 1000}s): probably an advert"); return }
                    }
                }
                if (state == Player.STATE_ENDED) {
                    progressCallback(player.duration, player.duration); endedCallback()
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                playerView?.post { playerView?.let { applyVideoFit(it, player, app.library.value.settings.resizeMode) } }
            }
            override fun onAudioSessionIdChanged(id: Int) {
                if (id != C.AUDIO_SESSION_ID_UNSET && id > 0) audioSessionId = id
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
        var lastBuffered = 0L
        var lastSave = 0L
        var failed = false
        while (true) {
            delay(1_000)
            val now = android.os.SystemClock.elapsedRealtime()
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                // A slow stream that is still filling its buffer is not stuck.
                if (bufferSince == 0L || player.bufferedPosition > lastBuffered) bufferSince = now
                lastBuffered = player.bufferedPosition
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
        AndroidView(factory = { context ->
            (android.view.LayoutInflater.from(context).inflate(com.animeorbit.app.R.layout.orbit_player_view, null, false) as PlayerView).apply {
            this.player = player; playerView = this
            setShowNextButton(false); setShowPreviousButton(false)
            setShowSubtitleButton(true)
            // Keep internal frame at RESIZE_MODE_FIT so Media3 GL VideoEffects (1440p/Sharpen)
            // never pillarbox inside the surface, then scale exo_content_frame cleanly to Fill/Stretch.
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            clipChildren = true
            val contentFrame = findViewById<android.view.View>(androidx.media3.ui.R.id.exo_content_frame)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyVideoFit(this, player, app.library.value.settings.resizeMode)
            }
            contentFrame?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyVideoFit(this, player, app.library.value.settings.resizeMode)
            }
            // Speed, tracks and quality live in the app's own Playback options (top bar), so the
            // player's duplicate settings gear is hidden.
            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)?.visibility = android.view.View.GONE
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controls = it == android.view.View.VISIBLE })
            // Floating timestamp preview while dragging the ExoPlayer seek bar.
            (findViewById<android.view.View>(androidx.media3.ui.R.id.exo_progress) as? androidx.media3.ui.TimeBar)?.addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
                private var startPos = 0L
                override fun onScrubStart(timeBar: androidx.media3.ui.TimeBar, position: Long) {
                    startPos = player.currentPosition
                    scrubPreview = Triple(position, player.duration.coerceAtLeast(1L), position - startPos)
                }
                override fun onScrubMove(timeBar: androidx.media3.ui.TimeBar, position: Long) {
                    scrubPreview = Triple(position, player.duration.coerceAtLeast(1L), position - startPos)
                }
                override fun onScrubStop(timeBar: androidx.media3.ui.TimeBar, position: Long, canceled: Boolean) {
                    scrubPreview = null
                }
            })
            attachPlayerGestures(
                view = this, player = player, activity = activity, locked = { locked },
                seekSeconds = { app.library.value.settings.seekSeconds },
                level = { kind, value -> level = kind to value },
                onRipple = { forward, secs ->
                    val prev = seekRipple
                    val nextSecs = if (prev != null && prev.first == forward) prev.second + secs else secs
                    seekRipple = Triple(forward, nextSecs, (prev?.third ?: 0) + 1)
                },
                onScrub = { preview -> scrubPreview = preview },
                show = { feedback = it }
            )
        } }, update = { view ->
            view.keepScreenOn = player.playWhenReady
            view.useController = !locked && !activity.inPip
            applyVideoFit(view, player, settings.resizeMode)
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
                    onCast?.let { cast -> BarIcon(Icons.Filled.Cast, tr(app, "Cast to a TV", "إرسال إلى التلفاز")) { cast(player.currentPosition) } }
                    BarIcon(Icons.Filled.Lock, tr(app, "Lock screen", "قفل الشاشة")) { locked = true; playerView?.hideController() }
                    BarIcon(Icons.Filled.Tune, tr(app, "Playback options", "خيارات التشغيل")) { options = true }
                }
                // Small chips kept above the player's seek bar instead of on it.
                if (controls && level == null && settings.skipSeconds > 0) SkipChip(Icons.Filled.FastForward, "${settings.skipSeconds}s",
                    Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 16.dp, bottom = 112.dp)) {
                    val duration = player.duration
                    if (duration > 0) player.seekTo((player.currentPosition + settings.skipSeconds * 1000L).coerceAtMost(duration))
                }
                if (controls && level == null && showOutro) SkipChip(Icons.Filled.SkipNext, tr(app, "Skip ending", "تخطي النهاية"),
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
            if (buffering && !locked) Row(
                Modifier.align(Alignment.Center)
                    .celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Celestial.Violet)
                Text(tr(app, "Buffering…", "جارٍ التخزين المؤقت…"), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            // Double-tap seek ripple on left/right edge
            AnimatedVisibility(
                visible = seekRipple != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                seekRipple?.let { (forward, secs, _) ->
                    Box(Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                                .fillMaxHeight()
                                .fillMaxWidth(0.36f)
                                .clip(
                                    if (forward) RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50)
                                    else RoundedCornerShape(topEndPercent = 50, bottomEndPercent = 50)
                                )
                                .background(
                                    Brush.radialGradient(listOf(Celestial.Violet.copy(alpha = 0.34f), Color.Black.copy(alpha = 0.22f)))
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                                contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp)
                            )
                            Text(
                                (if (forward) "+" else "−") + "${secs}s",
                                color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
            // Floating frosted Scrubber Preview Capsule
            scrubPreview?.let { (pos, dur, delta) ->
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .safeDrawingPadding()
                        .padding(top = 68.dp)
                        .celestialGlass(RoundedCornerShape(18.dp), borderColor = Celestial.Violet.copy(alpha = 0.5f), fill = Celestial.GlassPhoto)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime(pos), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                        Text("/ ${formatTime(dur)}", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium)
                        val deltaSign = if (delta >= 0) "+" else "−"
                        Text(
                            "$deltaSign${formatTime(kotlin.math.abs(delta))}",
                            color = if (delta >= 0) Celestial.Aurora else Celestial.Amber,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold
                        )
                    }
                    OrbitalBar(
                        fraction = if (dur > 0) pos.toFloat() / dur else 0f,
                        modifier = Modifier.width(170.dp).height(4.dp)
                    )
                }
            }
            feedback?.let {
                Text(
                    it, color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center)
                        .celestialGlass(RoundedCornerShape(50), borderColor = Celestial.Violet.copy(alpha = 0.55f), fill = Celestial.GlassPhoto)
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
            level?.let { (kind, value) -> LevelBar(kind, value, Modifier.align(if (kind == "brightness") Alignment.CenterStart else Alignment.CenterEnd).safeDrawingPadding().padding(horizontal = 32.dp)) }
            if (resumeChip && !locked) SkipChip(Icons.Filled.Replay, tr(app, "Resumed at ${formatTime(startAt)} · Start over", "استئناف من ${formatTime(startAt)} · من البداية"),
                Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(start = 16.dp, bottom = 112.dp)) { player.seekTo(0); resumeChip = false }
        }

        // Translucent Landscape Side Sheet for Playback & Picture Enhancement (keeps video visible while tuning!)
        if (options && !activity.inPip) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).clickable { options = false })
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .widthIn(min = 280.dp, max = 330.dp)
                    .safeDrawingPadding()
                    .padding(10.dp)
                    .celestialGlass(RoundedCornerShape(22.dp), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Text(tr(app, "Cinema Engine", "خيارات التشغيل"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                    IconButton(onClick = { options = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, uiText("Done"), tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(app, "Speed (hold video for 2×)", "السرعة (اضغط مطولاً لـ 2×)"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    ChoiceRow(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f), settings.playbackSpeed, { "${it}×" }, darkSurface = true) { speed -> app.library.settings { it.copy(playbackSpeed = speed) } }
                    Text(tr(app, "Picture fit", "أبعاد الصورة"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    val fitLabels = mapOf("fit" to uiText("fit"), "fill" to uiText("fill"), "stretch" to uiText("stretch"))
                    val normalizedResize = if (settings.resizeMode == "original") "stretch" else settings.resizeMode
                    ChoiceRow(listOf("fit", "fill", "stretch"), normalizedResize, { fitLabels[it] ?: it }, darkSurface = true) { mode -> app.library.settings { it.copy(resizeMode = mode) } }
                    Text(tr(app, "Picture enhancement", "تحسين الصورة"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    val enhLabels = ENHANCE_LABELS.mapValues { (_, v) -> uiText(v) }
                    ChoiceRow(ENHANCE_LABELS.keys.toList(), settings.enhance, { enhLabels[it].orEmpty() }, darkSurface = true) { mode -> app.library.settings { it.copy(enhance = mode) } }
                    Text(tr(app, "Audio boost (for quiet episodes)", "تضخيم الصوت (للحلقات الهادئة)"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    val offLbl = tr(app, "Off", "إيقاف")
                    ChoiceRow(listOf(0, 50, 100, 150, 200), settings.audioBoost, { if (it == 0) offLbl else "+${it}%" }, darkSurface = true) { boost -> app.library.settings { it.copy(audioBoost = boost) } }
                    Text(tr(app, "Audio and subtitles", "الصوت والترجمة"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    key(tracksVersion) {
                        TrackChoices(player, C.TRACK_TYPE_AUDIO)
                        TrackChoices(player, C.TRACK_TYPE_TEXT)
                    }
                    TextButton(onClick = { subtitlePicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream", "*/*")) }) { Text(tr(app, "Import SRT / VTT / ASS", "استيراد SRT / VTT / ASS")) }
                    Text(tr(app, "Subtitle size", "حجم الترجمة"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    ChoiceRow(listOf(0.8f, 1f, 1.2f, 1.5f), settings.subtitleSize, { "${(it * 100).toInt()}%" }, darkSurface = true) { size -> app.library.settings { it.copy(subtitleSize = size) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(app, "Subtitle background", "خلفية الترجمة"), style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.weight(1f))
                        Switch(settings.subtitleBackground, { value -> app.library.settings { it.copy(subtitleBackground = value) } })
                    }
                    Text(tr(app, "Subtitle delay: ${settings.subtitleDelayMs} ms", "تأخير الترجمة: ${settings.subtitleDelayMs} مللي ثانية"), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
                    Row {
                        TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = (it.subtitleDelayMs - 250).coerceAtLeast(-10_000)) } }) { Text(uiText("−250 ms")) }
                        TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = 0) } }) { Text(uiText("0")) }
                        TextButton(onClick = { app.library.settings { it.copy(subtitleDelayMs = (it.subtitleDelayMs + 250).coerceAtMost(10_000)) } }) { Text(uiText("+250 ms")) }
                    }
                    Text(tr(app, "Burned-in subtitles cannot be changed. External subtitles apply to this playback session.", "لا يمكن تعديل الترجمة المدمجة في الصورة. الترجمة الخارجية تخص جلسة التشغيل الحالية."), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.55f))
                }
                if (status.isNotBlank()) {
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = Color.White.copy(alpha = 0.1f))
                    Text(status, style = MaterialTheme.typography.labelSmall, color = Celestial.Violet)
                }
            }
        }
    }
}

/** Frosted vertical level bar shown while swiping brightness (amber) or volume (violet). */
@Composable
private fun LevelBar(kind: String, value: Float, modifier: Modifier) {
    val tint = if (kind == "brightness") Celestial.Amber else Celestial.Violet
    Column(modifier.celestialGlass(RoundedCornerShape(50), borderColor = tint.copy(alpha = 0.45f), fill = Celestial.GlassPhoto).padding(vertical = 14.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(width = 6.dp, height = 136.dp).background(Color(0x33FFFFFF), RoundedCornerShape(50)), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(value.coerceIn(0f, 1f)).background(tint, RoundedCornerShape(50)))
        }
        Icon(if (kind == "brightness") Icons.Filled.LightMode else if (value <= 0f) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
            contentDescription = null, tint = tint, modifier = Modifier.padding(top = 10.dp).size(20.dp))
    }
}

/**
 * Scales PlayerView's content frame using exact video vs screen aspect ratio so Fill & Stretch
 * eliminate left/right black bars even when Media3 GL VideoEffects (1440p/Sharpen) pillarbox internally.
 */
@OptIn(UnstableApi::class)
private fun applyVideoFit(view: PlayerView, player: ExoPlayer, mode: String) {
    val frame = view.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    if (vw <= 0f || vh <= 0f) {
        frame.scaleX = 1f
        frame.scaleY = 1f
        return
    }
    val vs = player.videoSize
    val vf = player.videoFormat
    val videoAspect = when {
        vs.width > 0 && vs.height > 0 -> (vs.width.toFloat() * vs.pixelWidthHeightRatio) / vs.height.toFloat()
        vf != null && vf.width > 0 && vf.height > 0 -> (vf.width.toFloat() * vf.pixelWidthHeightRatio) / vf.height.toFloat()
        else -> 16f / 9f
    }
    val screenAspect = vw / vh
    when (mode) {
        "fill" -> {
            val scale = maxOf(screenAspect / videoAspect, videoAspect / screenAspect).coerceIn(1f, 3f)
            frame.scaleX = scale
            frame.scaleY = scale
        }
        "stretch", "original" -> {
            if (screenAspect >= videoAspect) {
                frame.scaleX = (screenAspect / videoAspect).coerceIn(1f, 3f)
                frame.scaleY = 1f
            } else {
                frame.scaleX = 1f
                frame.scaleY = (videoAspect / screenAspect).coerceIn(1f, 3f)
            }
        }
        else -> {
            frame.scaleX = 1f
            frame.scaleY = 1f
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return if (total >= 3600) "%d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60) else "%d:%02d".format(total / 60, total % 60)
}

/** A frosted translucent pill (icon + short label) for skip, resume, and unlock actions over video. */
@Composable
private fun SkipChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Celestial.Amber, modifier = Modifier.size(18.dp))
        Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
fun <T> ChoiceRow(values: List<T>, current: T, label: (T) -> String, darkSurface: Boolean = false, onPick: (T) -> Unit) {
    val idleInk = if (darkSurface) Color.White.copy(alpha = 0.85f) else Celestial.Ink.copy(alpha = 0.82f)
    val idleFill = if (darkSurface) Color.White.copy(alpha = 0.08f) else Celestial.SubtleFill
    val idleBorder = if (darkSurface) Color.White.copy(alpha = 0.14f) else Celestial.CardBorder
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(values.size) { index ->
            val value = values[index]
            val active = value == current
            Text(
                label(value),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                color = if (active) Celestial.OnViolet else idleInk,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) Celestial.Violet else idleFill)
                    .border(1.dp, if (active) Celestial.Violet else idleBorder, RoundedCornerShape(50))
                    .clickable { onPick(value) }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            )
        }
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
                                 seekSeconds: () -> Int, level: (String, Float) -> Unit,
                                 onRipple: (forward: Boolean, seconds: Int) -> Unit,
                                 onScrub: (Triple<Long, Long, Long>?) -> Unit,
                                 show: (String) -> Unit) {
    val audio = activity.getSystemService(android.media.AudioManager::class.java)
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var dragging = false; var doubleTap = false; var boosting = false; var speed = 1f
    var seeking = false; var seekFrom = 0L; var seekTo = 0L
    var brightness = 0.5f; var volume = 0
    fun stopBoost() { if (boosting) { boosting = false; player.setPlaybackSpeed(speed); show("${speed}×") } }
    val detector = android.view.GestureDetector(activity, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTap = true
            val seconds = seekSeconds().coerceIn(5, 60); val amount = seconds * 1000L
            when {
                e.x < view.width / 3f -> { player.seekTo((player.currentPosition - amount).coerceAtLeast(0)); onRipple(false, seconds) }
                e.x > view.width * 2 / 3f -> { player.seekTo((player.currentPosition + amount).coerceAtMost(player.duration.coerceAtLeast(0))); onRipple(true, seconds) }
                else -> if (player.isPlaying) player.pause() else player.play()
            }
            return true
        }
        override fun onLongPress(e: MotionEvent) { if (player.isPlaying) { speed = player.playbackParameters.speed; boosting = true; player.setPlaybackSpeed(2f); show("2×") } }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (e1 == null || boosting) return false
            val move = e1.y - e2.y
            val across = e2.x - e1.x
            if (!dragging && !seeking) {
                if (kotlin.math.abs(across) >= 40 && kotlin.math.abs(across) > kotlin.math.abs(move) * 1.5f && player.duration > 0) {
                    seeking = true; seekFrom = player.currentPosition
                }
            }
            if (seeking) {
                seekTo = (seekFrom + (across / view.width.coerceAtLeast(1) * 90_000).toLong()).coerceIn(0, player.duration.coerceAtLeast(0))
                onScrub(Triple(seekTo, player.duration.coerceAtLeast(1L), seekTo - seekFrom))
                return true
            }
            if (!dragging) {
                if (kotlin.math.abs(move) < 40 || kotlin.math.abs(move) < kotlin.math.abs(across)) return false
                dragging = true
                brightness = activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
                volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            }
            val fraction = move / view.height.coerceAtLeast(1) * 1.4f
            if (e1.x < view.width / 2f) {
                val value = (brightness + fraction).coerceIn(0.02f, 1f)
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = value }; level("brightness", value)
            } else {
                val value = (volume + fraction * maxVolume).toInt().coerceIn(0, maxVolume)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, value, 0); level("volume", value.toFloat() / maxVolume)
            }
            return true
        }
    })
    view.setOnTouchListener { _, event ->
        if (locked()) return@setOnTouchListener true
        detector.onTouchEvent(event)
        val consumed = dragging || doubleTap || boosting || seeking
        if (event.actionMasked == MotionEvent.ACTION_UP && seeking) { player.seekTo(seekTo); onScrub(null) }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            stopBoost(); if (seeking) onScrub(null)
            dragging = false; doubleTap = false; seeking = false
        }
        consumed
    }
}
