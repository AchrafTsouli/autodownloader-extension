package com.animeorbit.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import coil3.compose.AsyncImage
import com.animeorbit.app.player.NativeServers
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.site.CapturedStream
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.SiteSource
import com.animeorbit.desktop.OrbitDesktop
import com.animeorbit.desktop.player.VlcPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

private sealed interface PlayMode {
    data class Loading(val message: String) : PlayMode
    data class Native(val stream: CapturedStream, val server: SiteSource) : PlayMode
    data class Failed(val message: String) : PlayMode
}

private suspend fun <T> attempt(block: suspend () -> T): T? =
    try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(app: OrbitDesktop, navigator: Navigator, route: Route.Player, window: WindowState) {
    if (!VlcPlayer.available) { NoVlc(navigator); return }
    if (!app.edgeEnabled) { NoEngine(app, navigator, route.ref); return }
    val ref = route.ref
    val settings by rememberLibrary(app.library) { it.settings }
    val vlc = remember { VlcPlayer() }
    DisposableEffect(Unit) { onDispose { vlc.close() } }

    var mode by remember(ref) { mutableStateOf<PlayMode>(PlayMode.Loading("Starting…")) }
    var servers by remember(ref) { mutableStateOf<List<SiteSource>>(emptyList()) }
    var episodes by remember(ref.slug) { mutableStateOf(app.library.value.follows[ref.slug]?.knownEpisodes.orEmpty()) }
    var countdown by remember(ref) { mutableStateOf<Int?>(null) }
    var lastFailure by remember(ref) { mutableStateOf("") }
    var switching by remember(ref) { mutableStateOf(false) }
    var refreshUsed by remember(ref) { mutableStateOf(false) }
    var serverMenu by remember { mutableStateOf(false) }
    var episodeMenu by remember { mutableStateOf(false) }
    val failed = remember(ref) { mutableSetOf<String>() }
    val scope = rememberCoroutineScope()

    val next = ref.number?.let { PlaybackPolicy.next(episodes, it, app.library.value.watched[ref.slug].orEmpty(), settings.nextMode) }
    fun go(number: Int) {
        countdown = null
        navigator.replace(Route.Player(EpisodeRef(ref.slug, number), route.title, route.poster))
    }
    fun learn(label: String, worked: Boolean) = app.library.settings { it.copy(nativeScores = NativeServers.record(it.nativeScores, label, worked)) }

    suspend fun playNative(source: SiteSource): Boolean {
        val confirmed = NativeServers.confirmed(source.label, app.library.value.settings)
        mode = PlayMode.Loading("${source.label} ${source.quality}" + if (confirmed) "…" else " · testing…")
        val maxHeight = PlaybackPolicy.height(app.library.value.settings.quality).coerceIn(480, 2160)
        val stream = attempt { app.engine.resolveStream(source.token, if (confirmed) 20_000 else 14_000, maxHeight) }
        app.log("server ${source.label} ${source.quality} -> ${stream?.url?.take(100) ?: "nothing"}")
        if (stream != null || !app.engine.isGone(source.token)) learn(source.label, stream != null)
        if (stream == null) { failed += source.token; return false }
        mode = PlayMode.Native(stream, source)
        return true
    }

    suspend fun load(fresh: Boolean = false) {
        if (switching) return
        switching = true
        try {
            if (fresh || servers.isEmpty()) {
                mode = PlayMode.Loading(if (app.engine.userAgent == com.animeorbit.desktop.engine.EdgeEngine.DEFAULT_UA) "Starting the browser engine…" else "Loading servers…")
                val all = try { app.engine.sources(ref) } catch (cancelled: CancellationException) { throw cancelled } catch (e: Exception) {
                    app.log("sources failed: $e")
                    mode = PlayMode.Failed("Could not load this episode's servers.\n${e.message ?: e}")
                    return
                }
                servers = all.filter { it.kind == "players" }
                if (servers.isEmpty()) { mode = PlayMode.Failed("WitAnime lists no streaming server for this episode yet."); return }
            }
            val now = app.library.value.settings
            val ordered = PlaybackPolicy.ordered(servers, now).filter { it.token !in failed && it.label.lowercase() !in BLOCKS_AUTOMATION }
            val native = ordered.filter { NativeServers.confirmed(it.label, now) } +
                ordered.filter { !NativeServers.confirmed(it.label, now) && NativeServers.worthTrying(it.label, now) }
            for (source in native) if (playNative(source)) return
            if (!refreshUsed && servers.isNotEmpty()) {
                // Tokens expire: one fresh list of servers before giving up.
                refreshUsed = true; failed.clear(); switching = false; load(fresh = true); return
            }
            mode = PlayMode.Failed("No server played in the app. Pick one in Servers, retry, or open the episode on WitAnime.")
        } finally { switching = false }
    }

    fun recover(reason: String, source: SiteSource?) {
        app.log("playback failed: $reason (${source?.label})")
        if (source != null) { learn(source.label, false); failed += source.token }
        lastFailure = reason
        scope.launch { load() }
    }

    LaunchedEffect(ref) {
        launch { if (!ref.isMovie) attempt { app.pages.episodeList(ref.slug) }?.takeIf { it.isNotEmpty() }?.let { episodes = it } }
        load()
    }

    // Start VLC when a stream is found; resume from the saved position.
    val current = mode
    LaunchedEffect(current) {
        if (current !is PlayMode.Native) return@LaunchedEffect
        val start = app.library.value.progressOf(ref)?.takeIf { it.positionMs < it.durationMs - 10_000 && it.fraction < 0.95f }?.positionMs ?: 0L
        vlc.onFinished = {
            app.library.setWatchedThrough(ref)
            if (app.library.value.settings.autoNext && next != null) countdown = app.library.value.settings.nextCountdown
        }
        vlc.onError = { reason -> recover(reason, current.server) }
        vlc.play(app.proxy.address(current.stream), start)
        // Nothing within 30 s: this server is not going to play.
        delay(30_000)
        if (!vlc.started && mode == current) recover("The stream did not start", current.server)
    }
    // A server still being learned might hand over a short advert instead of the episode.
    LaunchedEffect(vlc.lengthMs, current) {
        val native = current as? PlayMode.Native ?: return@LaunchedEffect
        if (!ref.isMovie && vlc.lengthMs in 1..74_999 && native.server.label.lowercase() !in NativeServers.KNOWN) {
            vlc.stop(); recover("Too short to be the episode (an advert?)", native.server)
        }
    }
    // Progress, every few seconds while playing.
    LaunchedEffect(current) {
        if (current !is PlayMode.Native) return@LaunchedEffect
        while (true) {
            delay(4_000)
            if (vlc.started && vlc.lengthMs > 0) app.library.saveProgress(ref, route.title, route.poster, vlc.timeMs, vlc.lengthMs)
            if (vlc.started) app.log("player: ${ref.key} ${formatTime(vlc.timeMs)} / ${formatTime(vlc.lengthMs)} ${if (vlc.playing) "playing" else "paused"} frames=${vlc.frame}")
        }
    }
    DisposableEffect(ref) {
        onDispose { if (vlc.started && vlc.lengthMs > 0) app.library.saveProgress(ref, route.title, route.poster, vlc.timeMs, vlc.lengthMs) }
    }
    LaunchedEffect(countdown) { countdown?.let { if (it <= 0) next?.let(::go) else { delay(1_000); countdown = it - 1 } } }

    // ---- controls visibility: shown on mouse movement, hidden after 3 s of stillness while playing ----
    var controlsVisible by remember { mutableStateOf(true) }
    var lastMove by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var moves by remember { mutableIntStateOf(0) }
    LaunchedEffect(moves, vlc.playing, serverMenu, episodeMenu) {
        controlsVisible = true
        if (vlc.playing && !serverMenu && !episodeMenu) { delay(3_000); controlsVisible = false }
    }
    val fullscreen = window.placement == WindowPlacement.Fullscreen
    fun toggleFullscreen() { window.placement = if (fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen }
    fun skipIntro() {
        val skip = app.library.value.settings.skipSeconds * 1000L
        app.library.setIntroStart(ref.slug, vlc.timeMs)
        vlc.seekBy(skip)
    }

    // ---- keyboard ----
    DisposableEffect(Unit) {
        Keys.handler = handler@{ event ->
            if (event.type != KeyEventType.KeyDown) return@handler false
            moves++
            val seek = app.library.value.settings.seekSeconds.coerceAtLeast(5) * 1000L
            when (event.key) {
                Key.Spacebar, Key.K -> vlc.togglePause()
                Key.DirectionLeft, Key.J -> vlc.seekBy(if (event.isCtrlPressed) -60_000 else -seek)
                Key.DirectionRight, Key.L -> vlc.seekBy(if (event.isCtrlPressed) 60_000 else seek)
                Key.DirectionUp -> vlc.changeVolume(vlc.volume + 5)
                Key.DirectionDown -> vlc.changeVolume(vlc.volume - 5)
                Key.M -> vlc.toggleMute()
                Key.F, Key.F11 -> toggleFullscreen()
                Key.N -> next?.let(::go)
                Key.S -> skipIntro()
                Key.Escape -> if (fullscreen) toggleFullscreen() else navigator.back()
                else -> return@handler false
            }
            true
        }
        onDispose { Keys.handler = null; if (window.placement == WindowPlacement.Fullscreen) window.placement = WindowPlacement.Floating }
    }

    val title = route.title + (ref.number?.let { n -> " · Episode $n" + (episodes.takeIf { it.size > 1 && n in it }?.let { " of ${it.last()}" } ?: "") } ?: "")
    val nativeServer = (mode as? PlayMode.Native)?.server

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPointerEvent(PointerEventType.Move) { moves++ }
            .pointerHoverIcon(if (controlsVisible || mode !is PlayMode.Native) PointerIcon.Default else HiddenCursor)
    ) {
        // The video.
        if (mode is PlayMode.Native) {
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(onTap = { vlc.togglePause(); moves++ }, onDoubleTap = { toggleFullscreen() })
            }) {
                vlc.frame // redraw on every frame
                val image = vlc.image ?: return@Canvas
                val boxRatio = size.width / size.height
                val (w, h) = if (vlc.aspect > boxRatio) size.width to size.width / vlc.aspect else size.height * vlc.aspect to size.height
                drawImage(image, IntOffset.Zero, IntSize(image.width, image.height),
                    IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), IntSize(w.toInt(), h.toInt()),
                    filterQuality = FilterQuality.Medium)
            }
        }
        when (val m = mode) {
            is PlayMode.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(m.message, color = Color.White, modifier = Modifier.padding(14.dp))
                if (lastFailure.isNotEmpty()) Text(lastFailure, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            is PlayMode.Failed -> Column(Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 620.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(m.message, color = Color.White, style = MaterialTheme.typography.titleMedium)
                if (lastFailure.isNotEmpty()) Text(lastFailure, color = Color.LightGray, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { failed.clear(); refreshUsed = false; scope.launch { load(fresh = true) } }) { Text("Retry") }
                    if (servers.isNotEmpty()) OutlinedButton(onClick = { serverMenu = true }) { Text("Servers") }
                    OutlinedButton(onClick = { openInBrowser(ref) }) { Icon(Icons.Filled.OpenInBrowser, null); Spacer(Modifier.width(6.dp)); Text("Open on WitAnime") }
                    TextButton(onClick = { navigator.back() }) { Text("Back") }
                }
            }
            is PlayMode.Native -> if (vlc.buffering || !vlc.started) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                if (!vlc.started) Text("${m.server.label} ${m.server.quality}", color = Color.White, modifier = Modifier.padding(10.dp))
            }
        }

        // Top bar.
        AnimatedVisibility(controlsVisible || mode !is PlayMode.Native, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BarButton(Icons.AutoMirrored.Filled.ArrowBack, "Back (Esc)") { navigator.back() }
                Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                nativeServer?.let { Text("${it.label} · ${it.quality}", color = Color(0xCCFFFFFF), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 8.dp)) }
                BarButton(Icons.Filled.CheckCircle, "Mark watched") { app.library.setWatchedThrough(ref) }
                if (!ref.isMovie) BarButton(Icons.AutoMirrored.Filled.List, "Episodes") { episodeMenu = !episodeMenu; serverMenu = false }
                BarButton(Icons.Filled.Dns, "Servers") { serverMenu = !serverMenu; episodeMenu = false }
                BarButton(Icons.Filled.OpenInBrowser, "Open on WitAnime") { openInBrowser(ref) }
            }
        }

        // Bottom controls.
        if (mode is PlayMode.Native) AnimatedVisibility(controlsVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Controls(vlc, fullscreen, hasNext = next != null, onNext = { next?.let(::go) }, onSkip = { skipIntro() },
                skipSeconds = settings.skipSeconds, onFullscreen = { toggleFullscreen() }, onAny = { moves++ })
        }

        if (serverMenu) Panel("Servers", Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 12.dp), onClose = { serverMenu = false }) {
            val ordered = PlaybackPolicy.ordered(servers, settings)
            if (ordered.isEmpty()) Text("No servers loaded yet.", color = Color.LightGray)
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(ordered, key = { it.token }) { source ->
                    val status = NativeServers.status(source.label, settings)
                    val playing = source.token == nativeServer?.token
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !switching) {
                        serverMenu = false; failed.remove(source.token)
                        scope.launch { switching = true; try { vlc.stop(); if (!playNative(source)) mode = PlayMode.Failed("${source.label} did not play in the app.") } finally { switching = false } }
                    }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${source.label}", color = if (playing) Accent else Color.White, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        Text("${source.quality} · ${source.version}", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(10.dp))
                        val (label, color) = when (status) {
                            "native" -> "Works ✓" to Color(0xFF7BD88F)
                            "web" -> "Browser only" to Color(0xFFB0B0B0)
                            "failed-once" -> "Failed once" to Color(0xFFE0B060)
                            else -> "Untested" to Color(0xFFB0B0B0)
                        }
                        Text(label, color = color, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            TextButton(onClick = { serverMenu = false; failed.clear(); refreshUsed = false; scope.launch { vlc.stop(); load(fresh = true) } }) { Text("Reload server list") }
        }

        if (episodeMenu) Panel("Episodes", Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 12.dp), onClose = { episodeMenu = false }) {
            val watched = app.library.value.watched[ref.slug].orEmpty()
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(episodes) { number ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { episodeMenu = false; go(number) }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Episode $number", color = if (number == ref.number) Accent else Color.White, modifier = Modifier.weight(1f),
                            fontWeight = if (number == ref.number) FontWeight.Bold else FontWeight.Normal)
                        if (number in watched) Text("✓", color = Color(0xFF7BD88F))
                    }
                }
            }
        }

        countdown?.let { seconds ->
            if (next != null) UpNext(route.poster, route.title, next, seconds, Modifier.align(Alignment.BottomEnd).padding(bottom = 110.dp, end = 28.dp),
                onPlay = { go(next) }, onCancel = { countdown = null })
        }
    }
}

@Composable
private fun Controls(vlc: VlcPlayer, fullscreen: Boolean, hasNext: Boolean, onNext: () -> Unit, onSkip: () -> Unit, skipSeconds: Int, onFullscreen: () -> Unit, onAny: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000)))).padding(horizontal = 20.dp, vertical = 10.dp)) {
        val length = vlc.lengthMs.coerceAtLeast(1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(dragging?.let { (it * length).toLong() } ?: vlc.timeMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
            Slider(
                value = dragging ?: (vlc.timeMs.toFloat() / length).coerceIn(0f, 1f),
                onValueChange = { dragging = it; onAny() },
                onValueChangeFinished = { dragging?.let { vlc.seekTo((it * length).toLong()) }; dragging = null },
                colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0x55FFFFFF)),
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
            )
            Text(formatTime(vlc.lengthMs), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BarButton(if (vlc.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (vlc.playing) "Pause (Space)" else "Play (Space)", big = true) { vlc.togglePause() }
            BarButton(Icons.Filled.Replay10, "Back 10 s (←)") { vlc.seekBy(-10_000) }
            BarButton(Icons.Filled.Forward10, "Forward 10 s (→)") { vlc.seekBy(10_000) }
            if (hasNext) BarButton(Icons.Filled.SkipNext, "Next episode (N)") { onNext() }
            Spacer(Modifier.width(8.dp))
            BarButton(if (vlc.muted || vlc.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute (M)") { vlc.toggleMute() }
            Slider(vlc.volume.toFloat(), { vlc.changeVolume(it.toInt()); onAny() }, valueRange = 0f..150f,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x55FFFFFF)),
                modifier = Modifier.width(130.dp))
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onSkip, modifier = Modifier.height(36.dp)) {
                Icon(Icons.Filled.FastForward, null, tint = Color.White); Spacer(Modifier.width(6.dp)); Text("Skip ${skipSeconds}s (S)", color = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            BarButton(if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Fullscreen (F)") { onFullscreen() }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BarButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, big: Boolean = false, onClick: () -> Unit) {
    androidx.compose.foundation.TooltipArea(tooltip = {
        Surface(color = Color(0xEE16131F), shape = RoundedCornerShape(6.dp)) { Text(label, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium) }
    }) {
        IconButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(if (big) 34.dp else 26.dp))
        }
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier, onClose: () -> Unit, content: @Composable () -> Unit) {
    Surface(modifier.width(380.dp), shape = RoundedCornerShape(16.dp), color = Color(0xF016131F), contentColor = Color.White, tonalElevation = 6.dp) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close") }
            }
            content()
        }
    }
}

@Composable
private fun UpNext(poster: String, title: String, number: Int, seconds: Int, modifier: Modifier, onPlay: () -> Unit, onCancel: () -> Unit) {
    Surface(modifier.width(380.dp), shape = RoundedCornerShape(16.dp), color = Color(0xF016131F), contentColor = Color.White) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(poster, null, Modifier.size(width = 64.dp, height = 92.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("Up next in $seconds s", style = MaterialTheme.typography.labelMedium, color = Accent)
                Text("$title · Episode $number", maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 6.dp)) {
                    Button(onClick = onPlay) { Text("Play now") }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun NoVlc(navigator: Navigator) {
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("VLC media player is needed to play videos", style = MaterialTheme.typography.headlineSmall)
        Text("Install the 64-bit VLC from videolan.org, then open the episode again.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { runCatching { Desktop.getDesktop().browse(URI("https://www.videolan.org/vlc/")) } }) { Text("Get VLC") }
            OutlinedButton(onClick = { navigator.back() }) { Text("Back") }
        }
    }
}

/**
 * Hosts whose players refuse a browser driven by another program ("Automated and headless
 * browsers are blocked", hgcloud, 21 Dec 2026). They are skipped instead of waited on; the
 * Servers panel and "Open on WitAnime" still reach them.
 */
private val BLOCKS_AUTOMATION = setOf("hgcloud")

@Composable
private fun NoEngine(app: OrbitDesktop, navigator: Navigator, ref: EpisodeRef) {
    Column(Modifier.fillMaxSize().padding(40.dp).widthIn(max = 720.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Playing needs the browser engine", style = MaterialTheme.typography.headlineSmall)
        Text(
            "WitAnime only gives its video servers to a real web browser. Anime Orbit can run Microsoft Edge hidden " +
                "in the background for this, with its own separate profile (your browser profile is not used). " +
                "You can turn it off again in Settings at any time.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
        )
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { app.setEdge(true) }) { Text("Use Edge and play") }
            OutlinedButton(onClick = { openInBrowser(ref) }) { Text("Watch on WitAnime instead") }
            TextButton(onClick = { navigator.back() }) { Text("Back") }
        }
    }
}

private fun openInBrowser(ref: EpisodeRef) {
    runCatching { Desktop.getDesktop().browse(URI(Site.ORIGIN + ref.path)) }
}

/** No mouse pointer over the video while the controls are hidden. */
private val HiddenCursor by lazy {
    PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(
        java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none"))
}
