package com.animeorbit.app.ui

import android.content.pm.ActivityInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.zIndex
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.lifecycle.lifecycleScope
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.download.StreamStore
import com.animeorbit.app.site.AdBlock
import com.animeorbit.app.site.CapturedStream
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.SessionEngine
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.SiteSource
import com.animeorbit.app.site.configureWebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface PlayMode {
    data class Loading(val message: String) : PlayMode
    data class Native(val stream: CapturedStream, val server: SiteSource) : PlayMode
    data class Web(val token: String, val sandbox: Any?, val server: SiteSource) : PlayMode
    data class Failed(val message: String) : PlayMode
}

/** Landscape, no system bars, picture-in-picture allowed while this screen is shown. */
@Composable
private fun FullScreenEffect(activity: MainActivity, landscape: Boolean) {
    DisposableEffect(landscape) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        activity.fullScreenCount++
        if (landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity.fullScreenCount--
            if (activity.fullScreenCount > 0) return@onDispose
            // Tested: with auto-rotate off, "unspecified" keeps the player's landscape.
            // Force portrait, then hand rotation back to the system unless another player opened.
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            activity.window.decorView.postDelayed({
                if (activity.fullScreenCount == 0) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }, 800)
            activity.pipAllowed = false
            activity.refreshPip()
            activity.window.attributes = activity.window.attributes.apply {
                screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }
}

@Composable
fun PlayerScreen(app: OrbitApp, activity: MainActivity, navigator: Navigator, route: Route.Player) {
    val settings = app.library.value.settings
    // Only what the player shows: progress saved every few seconds must not redraw it.
    val enhance by rememberLibrary(app) { it.settings.enhance }
    val ref = route.ref
    var mode by remember(ref) { mutableStateOf<PlayMode>(PlayMode.Loading("Loading servers…")) }
    var servers by remember(ref) { mutableStateOf<List<SiteSource>>(emptyList()) }
    var episodes by remember(ref.slug) { mutableStateOf<List<Int>>(emptyList()) }
    var attempt by remember(ref) { mutableStateOf(0) }
    val failed = remember(ref) { mutableSetOf<String>() }
    var countdown by remember(ref) { mutableStateOf<Int?>(null) }
    val introStart by rememberLibrary(app, ref.slug) { it.introStarts[ref.slug] }
    var fromPrefetch by remember(ref) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    FullScreenEffect(activity, settings.landscapePlayer)

    val nextNumber = ref.number?.let { n -> episodes.firstOrNull { it > n } }
    val label = if (ref.number != null) "${route.title} · الحلقة ${ref.number}" else route.title
    fun goNext() { countdown = null; nextNumber?.let { navigator.replace(Route.Player(EpisodeRef(ref.slug, it), route.title, route.poster)) } }
    // "Next episode in 5…" after an episode ends.
    LaunchedEffect(countdown) {
        val value = countdown ?: return@LaunchedEffect
        if (value <= 0) goNext() else { delay(1_000); if (countdown == value) countdown = value - 1 }
    }

    suspend fun tryServer(server: SiteSource, nativeFirst: Boolean = true): Boolean {
        if (nativeFirst) {
            mode = PlayMode.Loading("Opening ${server.label} ${server.quality}…")
            val stream = runCatching { activity.engine.resolveStream(server.token, 15_000) }.getOrNull()
            if (stream != null) { mode = PlayMode.Native(stream, server); return true }
        }
        val sandbox = runCatching { activity.engine.prepareStream(server.token) }.getOrElse { return false }
        mode = PlayMode.Web(server.token, sandbox, server)
        return true
    }

    LaunchedEffect(ref, attempt) {
        if (!ref.isMovie && episodes.isEmpty()) launch { episodes = runCatching { app.pages.episodeList(ref.slug) }.getOrDefault(emptyList()) }
        if (attempt == 0) NextEpisode.take(ref)?.let { ready ->
            servers = ready.servers; fromPrefetch = true
            mode = PlayMode.Native(ready.stream, ready.server)
            return@LaunchedEffect
        }
        val all = runCatching { activity.engine.sources(ref) }.getOrElse { mode = PlayMode.Failed(it.message ?: "Could not load servers"); return@LaunchedEffect }
        val players = all.filter { it.kind == "players" }
        servers = players
        if (players.isEmpty()) { mode = PlayMode.Failed("This episode has no streaming servers yet"); return@LaunchedEffect }
        val ordered = orderServers(players, settings)
        // Native playback for servers known to expose a stream (tested: hgcloud gives HLS);
        // others go straight to their web player instead of costing a timeout each.
        for (server in ordered.filter { it.label in SessionEngine.NATIVE_SERVERS }.distinctBy { it.label }) {
            if (tryServerNativeOnly(server, activity) { mode = it }) return@LaunchedEffect
        }
        if (!tryServer(ordered.first(), nativeFirst = false)) mode = PlayMode.Failed("No server could be opened")
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        countdown?.let { value ->
            if (!activity.inPip) Column(
                Modifier.align(Alignment.Center).zIndex(2f).clip(RoundedCornerShape(16.dp)).background(Color(0xE6000000)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Next episode in $value", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                    androidx.compose.material3.OutlinedButton(onClick = { countdown = null }) { Text("Cancel", color = Color.White) }
                    Button(onClick = { goNext() }) { Text("Play now") }
                }
            }
        }
        when (val m = mode) {
            is PlayMode.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(m.message, color = Color.White, modifier = Modifier.padding(top = 12.dp))
            }
            is PlayMode.Failed -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(m.message, color = Color.White)
                Button(onClick = { mode = PlayMode.Loading("Retrying…"); attempt++ }, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
            }
            is PlayMode.Native -> NativeVideo(
                activity = activity,
                item = remember(m.stream.url) {
                    MediaItem.Builder().setUri(m.stream.url).apply { if (m.stream.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
                },
                headers = remember(m.stream.url) { m.stream.playbackHeaders() },
                userAgent = activity.engine.userAgent,
                startAt = app.library.value.progressOf(ref)?.takeIf { it.fraction < 0.95f }?.positionMs ?: 0L,
                skipSeconds = settings.skipSeconds,
                onProgress = { pos, dur ->
                    app.library.saveProgress(ref, route.title, route.poster, pos, dur)
                    // Halfway through, get the next episode's stream ready so it starts at once.
                    if (dur > 0 && pos > dur / 2 && nextNumber != null) {
                        NextEpisode.prepare(activity, EpisodeRef(ref.slug, nextNumber), settings)
                    }
                },
                onEnded = {
                    app.library.setWatchedThrough(ref)
                    if (settings.autoNext && nextNumber != null) countdown = 5
                },
                introStartMs = introStart,
                // Pressing skip early in an episode teaches where this anime's opening starts.
                onSkip = { position -> if (position in 1..6 * 60_000L) app.library.setIntroStart(ref.slug, position) },
                // A dead stream (tested: a host CDN answering 502) moves on to the next server.
                onError = {
                    // A prepared stream can expire: load this episode again the normal way.
                    if (fromPrefetch) { fromPrefetch = false; mode = PlayMode.Loading("Loading servers…"); attempt++; return@NativeVideo }
                    failed += m.server.label
                    val next = servers.sortedBy { settings.serverOrder.indexOf(it.label).let { i -> if (i < 0) 50 else i } }
                        .firstOrNull { it.label !in failed && it.quality == m.server.quality } ?: servers.firstOrNull { it.label !in failed }
                    if (next == null) mode = PlayMode.Failed("Every server failed for this episode")
                    else scope.launch { if (!tryServer(next, nativeFirst = next.label in SessionEngine.NATIVE_SERVERS)) mode = PlayMode.Failed("No server could be opened") }
                },
                enhance = enhance,
                overlay = { visible ->
                    if (visible) TopBar(label, servers, m.server, onBack = { navigator.back() },
                        onServer = { s -> scope.launch { tryServer(s) } }, onNext = nextNumber?.let { { goNext() } },
                        enhance = enhance, onEnhance = { app.library.settings { it.copy(enhance = nextEnhance(it.enhance)) } })
                }
            )
            is PlayMode.Web -> {
                WebVideo(m.token, m.sandbox)
                TopBar(label, servers, m.server, onBack = { navigator.back() }, onServer = { s -> scope.launch { tryServer(s) } },
                    onNext = nextNumber?.let { { goNext() } },
                    onWatched = { app.library.setWatchedThrough(ref); app.library.saveProgress(ref, route.title, route.poster, 1, 1) })
            }
        }
    }
}

/** Preferred version (sub/dub), then quality, then the server order from Settings. */
private fun orderServers(players: List<SiteSource>, settings: com.animeorbit.app.data.Settings): List<SiteSource> {
    val qualities = listOf(settings.quality) + listOf("FHD", "HD", "SD", "4K")
    return players.sortedWith(compareBy<SiteSource>(
        { if ((it.version == "dub") == settings.preferDub) 0 else 1 },
        { qualities.indexOf(it.quality).let { i -> if (i < 0) 99 else i } },
        { settings.serverOrder.indexOf(it.label).let { i -> if (i < 0) 50 else i } }
    ))
}

/**
 * The next episode's stream, found while the current one plays, so "next
 * episode" starts without the usual server lookup. Kept for 15 minutes.
 */
private object NextEpisode {
    class Ready(val ref: EpisodeRef, val servers: List<SiteSource>, val server: SiteSource, val stream: CapturedStream, val at: Long)
    private var ready: Ready? = null
    private var preparing: String? = null

    fun prepare(activity: MainActivity, next: EpisodeRef, settings: com.animeorbit.app.data.Settings) {
        if (preparing == next.key || ready?.ref?.key == next.key) return
        preparing = next.key
        activity.lifecycleScope.launch {
            runCatching {
                val players = activity.engine.sources(next).filter { it.kind == "players" }
                val server = orderServers(players, settings).firstOrNull { it.label in SessionEngine.NATIVE_SERVERS } ?: return@runCatching
                val stream = activity.engine.resolveStream(server.token, 15_000) ?: return@runCatching
                ready = Ready(next, players, server, stream, System.currentTimeMillis())
            }
            if (preparing == next.key) preparing = null
        }
    }

    fun take(ref: EpisodeRef): Ready? = ready?.takeIf { it.ref.key == ref.key && System.currentTimeMillis() - it.at < 15 * 60_000 }
        .also { if (ready?.ref?.key == ref.key) ready = null }
}

val ENHANCE_LABELS = mapOf("off" to "Original", "sharpen" to "Sharpen", "strong" to "Sharp+", "upscale" to "1440p")
private fun nextEnhance(current: String) = when (current) { "off" -> "sharpen"; "sharpen" -> "strong"; "strong" -> "upscale"; else -> "off" }

/** One native attempt; reports progress through [setMode]. */
private suspend fun tryServerNativeOnly(server: SiteSource, activity: MainActivity, setMode: (PlayMode) -> Unit): Boolean {
    setMode(PlayMode.Loading("Opening ${server.label} ${server.quality}…"))
    val stream = runCatching { activity.engine.resolveStream(server.token, 15_000) }.getOrNull() ?: return false
    setMode(PlayMode.Native(stream, server))
    return true
}

@Composable
private fun TopBar(
    title: String, servers: List<SiteSource>, current: SiteSource, onBack: () -> Unit, onServer: (SiteSource) -> Unit,
    onNext: (() -> Unit)?, onWatched: (() -> Unit)? = null, enhance: String? = null, onEnhance: (() -> Unit)? = null
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color(0x99000000)).safeDrawingPadding().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
        Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onWatched != null) IconButton(onClick = onWatched) { Icon(Icons.Filled.Check, "Mark watched", tint = Color.White) }
        if (onEnhance != null) androidx.compose.material3.TextButton(onClick = onEnhance) {
            Icon(Icons.Filled.AutoFixHigh, null, tint = if (enhance == "off") Color.White.copy(alpha = 0.6f) else MaterialTheme.colorScheme.primary)
            Text(" " + ENHANCE_LABELS[enhance].orEmpty(), color = Color.White)
        }
        Box {
            FilledTonalButton(onClick = { menu = true }) { Icon(Icons.Filled.Dns, null); Text(" ${current.label} ${current.quality}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val several = servers.map { it.version to it.lang }.distinct().size > 1
                servers.forEach { s ->
                    val extra = if (several) " · " + (if (s.version == "dub") "مدبلج" else "مترجم") + (if (s.lang != "jp") " " + s.lang.uppercase() else "") else ""
                    DropdownMenuItem(text = { Text("${s.label} · ${s.quality}$extra" + if (s.token == current.token) "  ✓" else "") },
                        onClick = { menu = false; onServer(s) })
                }
            }
        }
        if (onNext != null) IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, "Next episode", tint = Color.White) }
    }
}

/** ExoPlayer in a PlayerView, with resume, progress saving, skip and picture-in-picture. */
@OptIn(UnstableApi::class)
@Composable
fun NativeVideo(
    activity: MainActivity,
    item: MediaItem,
    headers: Map<String, String>,
    userAgent: String,
    startAt: Long,
    skipSeconds: Int,
    onProgress: (Long, Long) -> Unit,
    onEnded: () -> Unit,
    onError: () -> Unit = {},
    dataSource: androidx.media3.datasource.DataSource.Factory? = null,
    enhance: String = "off",
    introStartMs: Long? = null,
    onSkip: (Long) -> Unit = {},
    overlay: @Composable (controlsVisible: Boolean) -> Unit
) {
    var gesture by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(gesture) { if (gesture != null) { delay(700); gesture = null } }
    var atIntro by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var controlsVisible by remember { mutableStateOf(true) }
    // Changing the enhancement rebuilds the player and continues from the same position.
    var resumeAt by remember(item) { androidx.compose.runtime.mutableLongStateOf(startAt) }
    val player = remember(item, enhance) {
        // One shared connection pool: segments reuse open connections instead of a new handshake each.
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(StreamStore.httpClient)
            .setUserAgent(userAgent).setDefaultRequestProperties(headers)
        val local = dataSource ?: androidx.media3.datasource.DefaultDataSource.Factory(context, http)
        // Start after 1 s of video instead of 2.5 s; keep up to 2 minutes buffered ahead.
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_000, 2_000).build()
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(local)).setLoadControl(load)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().apply {
                setMediaItem(item)
                Enhance.effects(enhance).takeIf { it.isNotEmpty() }?.let { setVideoEffects(it) }
                if (resumeAt > 0) seekTo(resumeAt)
                prepare()
                playWhenReady = true
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) { onProgress(player.duration, player.duration); onEnded() }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.d("AnimeOrbit", "playback error: ${error.errorCodeName} ${error.cause?.message}")
                onError()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activity.pipAllowed = isPlaying
                activity.refreshPip()
            }
        }
        player.addListener(listener)
        onDispose {
            resumeAt = player.currentPosition
            if (player.duration > 0) onProgress(player.currentPosition, player.duration)
            player.removeListener(listener)
            player.release()
        }
    }
    val currentPlayer by androidx.compose.runtime.rememberUpdatedState(player)
    // Redraws only when the "Skip intro" button should appear or go away.
    LaunchedEffect(player, introStartMs, skipSeconds) {
        val start = introStartMs ?: return@LaunchedEffect
        while (true) {
            atIntro = skipSeconds > 0 && player.currentPosition in (start - 3_000)..(start + 45_000)
            delay(500)
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(5_000)
            if (player.isPlaying && player.duration > 0) onProgress(player.currentPosition, player.duration)
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    keepScreenOn = true
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controlsVisible = v == android.view.View.VISIBLE })
                    attachGestures(this, { currentPlayer }, activity) { gesture = it }
                }
            },
            // Changing the enhancement builds a new player: point the view at it.
            update = { view -> if (view.player !== player) view.player = player; view.useController = !activity.inPip },
            modifier = Modifier.fillMaxSize()
        )
        if (!activity.inPip) {
            overlay(controlsVisible)
            gesture?.let {
                Text(it, color = Color.White, style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(Color(0xAA000000)).padding(horizontal = 18.dp, vertical = 10.dp))
            }
            val skip = { onSkip(player.currentPosition); player.seekTo((player.currentPosition + skipSeconds * 1000L).coerceAtMost(player.duration.coerceAtLeast(0))) }
            if (atIntro) {
                Button(onClick = skip, modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 16.dp, bottom = 72.dp)) {
                    Icon(Icons.Filled.FastForward, null); Text(" Skip intro")
                }
            } else if (controlsVisible && skipSeconds > 0) {
                FilledTonalButton(
                    onClick = skip,
                    modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 16.dp, bottom = 72.dp)
                ) { Icon(Icons.Filled.FastForward, null); Text(" +${skipSeconds}s") }
            }
        }
    }
}

/**
 * Fallback: the host's own player, inside a page on WitAnime's origin that
 * mounts the stream gate the way the site does. Pop-ups, new windows, ad
 * hosts and navigations away are blocked.
 */
@Composable
private fun WebVideo(token: String, sandbox: Any?) {
    val html = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
        iframe{position:fixed;top:0;left:0;width:100%;height:100%;border:0}</style></head>
        <body>
        <iframe src="/watch/stream-gate/$token" ${SessionEngine.sandboxAttr(sandbox)} referrerpolicy="no-referrer"
          allow="autoplay *; encrypted-media *; picture-in-picture *; fullscreen *" allowfullscreen></iframe></body></html>
    """.trimIndent()
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                configureWebView(this, autoplay = true)
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (AdBlock.isBlocked(request.url)) AdBlock.emptyResponse() else null
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame
                }
                loadDataWithBaseURL("${Site.ORIGIN}/", html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
        modifier = Modifier.fillMaxSize()
    )
}

@OptIn(UnstableApi::class)
@Composable
fun OfflinePlayerScreen(app: OrbitApp, activity: MainActivity, route: Route.OfflinePlayer, onBack: () -> Unit) {
    val enhance by rememberLibrary(app) { it.settings.enhance }
    FullScreenEffect(activity, app.library.value.settings.landscapePlayer)
    val record = remember(route.downloadId) { app.library.value.downloads.firstOrNull { it.id == route.downloadId } }
    val slug = route.key.substringBefore('/')
    val number = route.key.substringAfter('/').toIntOrNull() ?: 0
    val ref = EpisodeRef(slug, number.takeIf { it > 0 })
    // A saved stream plays from the app's own storage; a host file from Movies/.
    val source = remember(route.downloadId) {
        when {
            record == null -> null
            record.isStream -> StreamStore.mediaItem(record) to StreamStore.dataSource(activity, record, app.userAgent)
            else -> app.downloads.playableUri(route.downloadId)?.let { MediaItem.fromUri(it) to null }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (source == null) Text("The file is not available any more.", color = Color.White, modifier = Modifier.align(Alignment.Center))
        else NativeVideo(
            activity = activity,
            item = source.first,
            headers = emptyMap(),
            userAgent = app.userAgent,
            startAt = app.library.value.progressOf(ref)?.takeIf { it.fraction < 0.95f }?.positionMs ?: 0L,
            skipSeconds = app.library.value.settings.skipSeconds,
            onProgress = { pos, dur -> app.library.saveProgress(ref, record?.title ?: route.title, record?.poster.orEmpty(), pos, dur) },
            onEnded = { app.library.setWatchedThrough(ref) },
            dataSource = source.second,
            enhance = enhance,
            overlay = { visible ->
                if (visible) Row(
                    Modifier.fillMaxWidth().background(Color(0x99000000)).safeDrawingPadding().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                    Text(route.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { app.library.settings { it.copy(enhance = nextEnhance(it.enhance)) } }) {
                        Icon(Icons.Filled.AutoFixHigh, null, tint = if (enhance == "off") Color.White.copy(alpha = 0.6f) else MaterialTheme.colorScheme.primary)
                        Text(" " + ENHANCE_LABELS[enhance].orEmpty(), color = Color.White)
                    }
                }
            }
        )
    }
}

/**
 * Player gestures: double-tap the left / right third to go back / forward
 * 10 s (middle: pause), swipe up or down on the left half for brightness and
 * on the right half for volume. Single taps still show or hide the controls.
 */
@android.annotation.SuppressLint("ClickableViewAccessibility")
private fun attachGestures(view: PlayerView, playerNow: () -> ExoPlayer, activity: MainActivity, show: (String) -> Unit) {
    val audio = activity.getSystemService(android.media.AudioManager::class.java)
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
    var dragging = false
    var doubleTap = false
    var leftSide = false
    var startBrightness = 0.5f
    var startVolume = 0
    val detector = android.view.GestureDetector(activity, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
            doubleTap = true
            val player = playerNow()
            val third = view.width / 3f
            when {
                e.x < third -> { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)); show("« 10s") }
                e.x > third * 2 -> { player.seekTo((player.currentPosition + 10_000).coerceAtMost(player.duration.coerceAtLeast(0))); show("10s »") }
                else -> { if (player.isPlaying) player.pause() else player.play(); show(if (player.isPlaying) "▶" else "❚❚") }
            }
            return true
        }

        override fun onScroll(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, dx: Float, dy: Float): Boolean {
            if (e1 == null) return false
            val moveY = e1.y - e2.y
            if (!dragging) {
                if (kotlin.math.abs(moveY) < 40 || kotlin.math.abs(moveY) < kotlin.math.abs(e2.x - e1.x)) return false
                dragging = true
                leftSide = e1.x < view.width / 2f
                val current = activity.window.attributes.screenBrightness
                startBrightness = if (current >= 0) current else runCatching {
                    android.provider.Settings.System.getInt(activity.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
                }.getOrDefault(0.5f)
                startVolume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            }
            val fraction = moveY / view.height * 1.4f
            if (leftSide) {
                val value = (startBrightness + fraction).coerceIn(0.02f, 1f)
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = value }
                show("☀ ${(value * 100).toInt()}%")
            } else {
                val value = (startVolume + fraction * maxVolume).toInt().coerceIn(0, maxVolume)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, value, 0)
                show("🔊 ${value * 100 / maxVolume.coerceAtLeast(1)}%")
            }
            return true
        }
    })
    view.setOnTouchListener { _, event ->
        detector.onTouchEvent(event)
        val consumed = dragging || doubleTap
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP || event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) {
            dragging = false
            doubleTap = false
        }
        consumed
    }
}
