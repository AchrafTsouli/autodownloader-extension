package com.animeorbit.app.ui
import android.content.pm.ActivityInfo
import android.webkit.*
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.cast.CastEpisode
import com.animeorbit.app.cast.CastSource
import com.animeorbit.app.cast.Casting
import com.animeorbit.app.download.StreamStore
import com.animeorbit.app.player.NativeServers
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.player.SleepTimer
import com.animeorbit.app.site.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface PlayMode {
    data class Loading(val message: String) : PlayMode
    data class Native(val stream: CapturedStream, val server: SiteSource) : PlayMode
    data class Local(val record: DownloadRecord) : PlayMode
    data class Web(val token: String, val sandbox: Any?, val server: SiteSource) : PlayMode
    data class Failed(val message: String) : PlayMode
}
private suspend fun <T> attempt(block: suspend () -> T): T? = try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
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


@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(app: OrbitApp, activity: MainActivity, navigator: Navigator, route: Route.Player, offlineOnly: Boolean = false) {
    val settings by rememberLibrary(app) { it.settings }
    val ref = route.ref
    var mode by remember(ref) { mutableStateOf<PlayMode>(PlayMode.Loading(tr(app, "Loading…", "جارٍ التحميل…"))) }
    var servers by remember(ref) { mutableStateOf<List<SiteSource>>(emptyList()) }
    var episodes by remember(ref.slug) { mutableStateOf(app.library.value.follows[ref.slug]?.knownEpisodes.orEmpty()) }
    var countdown by remember(ref) { mutableStateOf<Int?>(null) }
    var episodeSheet by remember { mutableStateOf(false) }
    var sourceSheet by remember { mutableStateOf(false) }
    var switching by remember(ref) { mutableStateOf(false) }
    var lastFailure by remember(ref) { mutableStateOf("") }
    var preferNetwork by remember(ref) { mutableStateOf(false) }
    var refreshUsed by remember(ref) { mutableStateOf(false) }
    var localEpisodes by remember(ref.slug) { mutableStateOf<List<DownloadRecord>>(emptyList()) }
    val failed = remember(ref) { mutableSetOf<String>() }
    val scope = rememberCoroutineScope()
    FullScreenEffect(activity, settings.landscapePlayer)
    val next = ref.number?.let { PlaybackPolicy.next(if (offlineOnly) localEpisodes.map { record -> record.number }.sorted() else episodes, it, app.library.value.watched[ref.slug].orEmpty(), settings.nextMode) }
    fun go(number: Int) {
        countdown = null
        val saved = localEpisodes.firstOrNull { it.number == number }
        if (offlineOnly && saved != null) navigator.replace(Route.OfflinePlayer(saved.id, saved.title, saved.key))
        else navigator.replace(Route.Player(EpisodeRef(ref.slug, number), route.title, route.poster))
    }
    fun nextEpisode() { next?.let { go(it) } }
    suspend fun local(): DownloadRecord? = withContext(Dispatchers.IO) { app.downloads.completed(ref.key) }
    /** Remembers whether [label] handed the app a playable stream (see player/NativeServers.kt). */
    fun learn(label: String, worked: Boolean) = app.library.settings { it.copy(nativeScores = NativeServers.record(it.nativeScores, label, worked)) }
    /** Tries [source] in the app's own player; untested servers get a shorter wait. */
    suspend fun playNative(source: SiteSource): Boolean {
        val confirmed = NativeServers.confirmed(source.label, app.library.value.settings)
        mode = PlayMode.Loading("${source.label} ${source.quality}" + if (confirmed) "…" else tr(app, " · testing native playback…", " · تجربة التشغيل الأصلي…"))
        val stream = attempt { activity.engine.resolveStream(source.token, if (confirmed) 15_000 else 12_000) }
        // A file the host removed says nothing about the server.
        if (stream != null || !activity.engine.isGone(source.token)) learn(source.label, stream != null)
        if (stream != null) { mode = PlayMode.Native(stream, source); return true }
        return false
    }
    suspend fun select(source: SiteSource, tryNative: Boolean = true): Boolean {
        if (tryNative && NativeServers.worthTrying(source.label, app.library.value.settings) && playNative(source)) return true
        if (activity.engine.isGone(source.token)) return false
        mode = PlayMode.Loading("${tr(app, "Opening", "جارٍ فتح")} ${source.label} ${source.quality}…")
        val sandbox = try { activity.engine.prepareStream(source.token) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { return false }
        mode = PlayMode.Web(source.token, sandbox, source)
        return true
    }
    suspend fun load(fresh: Boolean = false) {
        if (switching) return
        switching = true
        try {
            if (!preferNetwork) local()?.let { mode = PlayMode.Local(it); return }
            if (offlineOnly) { mode = PlayMode.Failed(tr(app, "This download is missing. Download it again from the anime page.", "التحميل غير موجود. أعد تنزيله من صفحة الأنمي.")); return }
            if (fresh || servers.isEmpty()) {
                mode = PlayMode.Loading(tr(app, "Refreshing sources…", "جارٍ تحديث السيرفرات…"))
                val all = attempt { activity.engine.sources(ref) }
                if (all == null) { mode = PlayMode.Failed(tr(app, "Could not load sources. Check your connection and retry.", "تعذر تحميل السيرفرات. تحقق من الاتصال وأعد المحاولة.")); return }
                servers = all.filter { it.kind == "players" }
            }
            val now = app.library.value.settings
            val ordered = PlaybackPolicy.ordered(servers, now).filter { it.token !in failed }
            // Native first: servers known to work, then at most one untested server per load (learning
            // stays cheap), then every source in the provider's embedded player.
            val native = ordered.filter { NativeServers.confirmed(it.label, now) } +
                ordered.filter { !NativeServers.confirmed(it.label, now) && NativeServers.worthTrying(it.label, now) }.take(1)
            for (source in native) if (playNative(source)) return
            for (source in ordered) if (select(source, tryNative = false)) return else failed.add(source.token)
            if (!refreshUsed && servers.isNotEmpty()) {
                refreshUsed = true; failed.clear(); switching = false; load(fresh = true); return
            }
            mode = PlayMode.Failed(tr(app, "No compatible source played. Retry to refresh expired links, or change quality preferences.", "تعذر تشغيل مصدر مناسب. أعد المحاولة لتحديث الروابط أو غيّر الجودة."))
        } finally { switching = false }
    }
    fun recover(reason: String, source: SiteSource?) {
        if (switching) return
        if (source != null && mode is PlayMode.Native) learn(source.label, false)
        lastFailure = reason; source?.let { failed += it.token }
        scope.launch { load() }
    }
    LaunchedEffect(ref) {
        launch { localEpisodes = withContext(Dispatchers.IO) { app.downloads.completedFor(ref.slug) } }
        launch { if (!ref.isMovie && !offlineOnly) attempt { app.pages.episodeList(ref.slug) }?.let { episodes = it } }
    }
    // While casting, the TV plays and this screen is its remote; afterwards the phone resumes from the saved position.
    val casting = Casting.active
    LaunchedEffect(ref, casting) {
        if (!casting) load(fresh = servers.isEmpty())
        else if (Casting.episode?.ref != ref) Casting.playEpisode(CastEpisode(ref, route.title, route.poster))
    }
    // The TV moved on by itself (auto-next): follow it, so back and the episode list stay right.
    val castRef = Casting.episode?.ref
    LaunchedEffect(castRef) {
        val episode = Casting.episode ?: return@LaunchedEffect
        if (episode.ref != ref) navigator.replace(Route.Player(episode.ref, episode.title, episode.poster))
    }
    var castSheet by remember { mutableStateOf(false) }
    var castFrom by remember { mutableLongStateOf(0L) }
    fun askCast(positionMs: Long) { castFrom = positionMs; castSheet = true }
    // Sleep timer by the clock. The embedded player cannot be paused from the app, so it is closed instead.
    LaunchedEffect(SleepTimer.endsAt) {
        val at = SleepTimer.endsAt ?: return@LaunchedEffect
        delay((at - System.currentTimeMillis()).coerceAtLeast(0))
        SleepTimer.fire()
        if (mode is PlayMode.Web) navigator.back()
    }
    LaunchedEffect(countdown) { countdown?.let { if (it <= 0) nextEpisode() else { delay(1_000); countdown = it - 1 } } }
    val title = route.title + (ref.number?.let { n -> " · E$n" + (episodes.takeIf { it.size > 1 && n in it }?.let { "/${it.last()}" } ?: "") } ?: "")
    var sleepSheet by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (casting) CastPanel(app, onBack = { navigator.back() }, onEpisodes = if (ref.isMovie) null else ({ episodeSheet = true }))
        else when (val current = mode) {
            is PlayMode.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Text(current.message, color = Color.White, modifier = Modifier.padding(12.dp))
                TextButton(onClick = { sourceSheet = true }) { Text(tr(app, "Sources", "السيرفرات")) }
            }
            is PlayMode.Failed -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(current.message, color = Color.White)
                if (lastFailure.isNotEmpty()) Text(lastFailure, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { failed.clear(); refreshUsed = false; scope.launch { load(fresh = true) } }) { Text(tr(app, "Retry", "إعادة المحاولة")) }
                    TextButton(onClick = { sourceSheet = true }) { Text(tr(app, "Sources", "السيرفرات")) }
                    TextButton(onClick = { navigator.back() }) { Text(tr(app, "Back", "رجوع")) }
                }
            }
            is PlayMode.Native, is PlayMode.Local -> {
                val record = (current as? PlayMode.Local)?.record
                val native = current as? PlayMode.Native
                val media = remember(current) {
                    native?.let { MediaItem.Builder().setUri(it.stream.url).setMimeType(if (it.stream.isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP4).build() }
                        ?: record?.let { if (it.isStream) StreamStore.mediaItem(it) else app.downloads.playableUri(it.id)?.let(MediaItem::fromUri) }
                }
                if (media != null) key(ref.key, media.localConfiguration?.uri) {
                    NativeVideo(app, activity, media, native?.stream?.playbackHeaders().orEmpty(),
                        startAt = app.library.value.progressOf(ref)?.takeIf { it.positionMs < it.durationMs - 1_000 }?.positionMs ?: 0,
                        quality = native?.server?.quality ?: record?.quality.orEmpty(),
                        sourceLabel = native?.server?.label ?: tr(app, "Offline", "بدون إنترنت"),
                        dataSource = remember(record?.id) { record?.takeIf { it.isStream }?.let { StreamStore.dataSource(activity, it, app.userAgent, offline = true) } },
                        onProgress = { pos, dur -> app.library.saveProgress(ref, route.title, route.poster, pos, dur) },
                        // A server still being learned might hand over a short advert instead of the episode.
                        minDurationMs = if (native != null && !ref.isMovie && native.server.label.lowercase() !in NativeServers.KNOWN) 75_000 else 0,
                        onCast = { position -> askCast(position) },
                        onEnded = {
                            app.library.setWatchedThrough(ref)
                            if (SleepTimer.endOfEpisode) SleepTimer.fire()
                            else if (app.library.value.settings.autoNext && next != null) countdown = app.library.value.settings.nextCountdown
                        },
                        onError = { reason -> if (record != null) { app.library.editDownload(record.id) { it.copy(state = "missing", error = reason) }; preferNetwork = true; mode = PlayMode.Failed(if (offlineOnly)
                            tr(app, "Saved media is incomplete or missing. Download this episode again.", "الملف المحفوظ غير مكتمل أو غير موجود. أعد تحميل الحلقة.")
                            else tr(app, "Saved media is unavailable. Retry to stream online.", "الملف المحفوظ غير متاح. أعد المحاولة للبث عبر الإنترنت.")) } else recover(reason, native?.server) },
                        overlay = { visible, actions -> if (visible) PlayerBar(app, title, onBack = { navigator.back() }, onEpisodes = if (ref.isMovie) null else ({ episodeSheet = true }),
                            onSources = { sourceSheet = true }, onNext = next?.let { { nextEpisode() } }) { actions(); SleepIcon(app) { sleepSheet = true } } }
                    )
                } else Text(tr(app, "File unavailable", "الملف غير متاح"), color = Color.White)
            }
            is PlayMode.Web -> {
                // Touches go to the provider's player; this only watches them (Initial pass, nothing consumed)
                // to bring the bar back together with the provider's own controls.
                var barVisible by remember(current.token) { mutableStateOf(true) }
                var touches by remember(current.token) { mutableIntStateOf(0) }
                // Leaving the app shrinks the provider's player into picture-in-picture too.
                DisposableEffect(current.token) {
                    activity.pipAllowed = true; activity.refreshPip()
                    onDispose { activity.pipAllowed = false; activity.refreshPip() }
                }
                LaunchedEffect(touches, barVisible) { if (barVisible) { delay(4_000); barVisible = false } }
                Box(Modifier.fillMaxSize().pointerInput(current.token) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.changedToDown() }) { barVisible = true; touches++ }
                        }
                    }
                }) {
                    WebVideo(current.token, current.sandbox, activity.engine.referrerPolicy(current.token))
                    AnimatedVisibility(barVisible && !activity.inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                        PlayerBar(app, title, { navigator.back() }, if (ref.isMovie) null else ({ episodeSheet = true }), { sourceSheet = true }, next?.let { { nextEpisode() } }) {
                            BarIcon(Icons.Filled.CheckCircle, tr(app, "Mark watched", "تمت المشاهدة")) {
                                app.library.setWatchedThrough(ref)
                                android.widget.Toast.makeText(activity, tr(app, "Marked watched", "تم تحديدها كمشاهدة"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                            BarIcon(Icons.Filled.SwapHoriz, tr(app, "Try another source", "تجربة سيرفر آخر")) { recover("Embedded source did not play", current.server) }
                            // The embedded player cannot be cast; casting finds a server that can.
                            BarIcon(Icons.Filled.Cast, tr(app, "Cast to a TV", "إرسال إلى التلفاز")) { askCast(app.library.value.progressOf(ref)?.positionMs ?: 0) }
                            SleepIcon(app) { sleepSheet = true }
                        }
                    }
                }
            }
        }
        countdown?.let { seconds -> if (!activity.inPip && next != null) UpNextCard(app, route.poster, route.title, next, seconds,
            settings.nextCountdown, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp),
            onPlay = { nextEpisode() }, onCancel = { countdown = null }) }
    }
    if (episodeSheet) EpisodePicker(app, episodes, ref, { episodeSheet = false }, { episodeSheet = false; go(it) })
    if (sourceSheet) SourcesSheet(app, settings, PlaybackPolicy.ordered(servers, settings), (mode as? PlayMode.Native)?.server ?: (mode as? PlayMode.Web)?.server,
        enabled = !switching, dismiss = { sourceSheet = false },
        pick = { source -> sourceSheet = false; failed.remove(source.token); scope.launch { switching = true; try { if (!select(source)) mode = PlayMode.Failed(if (activity.engine.isGone(source.token)) tr(app, "${source.label} removed this file. Pick another server.", "${source.label} حذف هذا الملف. اختر سيرفرًا آخر.") else tr(app, "Source unavailable", "المصدر غير متاح")) } finally { switching = false } } },
        refresh = { sourceSheet = false; failed.clear(); preferNetwork = true; scope.launch { load(fresh = true) } })
    if (sleepSheet) SleepSheet(app, endOfEpisodeAvailable = mode !is PlayMode.Web) { sleepSheet = false }
    if (castSheet) CastSheet(app, dismiss = { castSheet = false }) { device ->
        castSheet = false
        val known = when (val current = mode) {
            is PlayMode.Native -> CastSource.Stream(current.stream, current.server.label)
            is PlayMode.Local -> CastSource.Saved(current.record)
            else -> null
        }
        countdown = null
        // The phone's player closes (saving its position); the screen becomes the TV's remote.
        mode = PlayMode.Loading(tr(app, "Casting…", "جارٍ الإرسال…"))
        Casting.begin(app, device, CastEpisode(ref, route.title, route.poster), castFrom, known)
    }
}

/**
 * The player's top bar: icons instead of words so it stays thin over the
 * video, on a fade rather than a solid band. [extra] adds screen-specific
 * actions (lock and playback options, or the embedded player's actions).
 */
@Composable
private fun PlayerBar(app: OrbitApp, title: String, onBack: () -> Unit, onEpisodes: (() -> Unit)?, onSources: () -> Unit, onNext: (() -> Unit)?,
                      extra: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
        .safeDrawingPadding().padding(start = 4.dp, end = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), onBack)
        Text(title, Modifier.weight(1f).padding(start = 4.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium)
        extra()
        onEpisodes?.let { BarIcon(Icons.AutoMirrored.Filled.List, tr(app, "Episodes", "الحلقات"), it) }
        BarIcon(Icons.Filled.Dns, tr(app, "Quality and sources", "الجودة والسيرفرات"), onSources)
        onNext?.let { BarIcon(Icons.Filled.SkipNext, tr(app, "Next episode", "الحلقة التالية"), it) }
    }
}

/** One white icon button of the player bar; [label] is read by TalkBack. */
@Composable
fun BarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = label, tint = Color.White) }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EpisodePicker(app: OrbitApp, episodes: List<Int>, current: EpisodeRef, dismiss: () -> Unit, play: (Int) -> Unit) {
    val data by rememberLibrary(app) { Triple(it.watched[current.slug].orEmpty(), it.progress.filterValues { p -> p.slug == current.slug }, it.downloads) }
    var saved by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(data.third) { saved = withContext(Dispatchers.IO) { app.downloads.completedFor(current.slug).map { it.number }.toSet() } }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Text(tr(app, "Episodes", "الحلقات"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = episodes.indexOf(current.number).coerceAtLeast(0))
        LazyColumn(state = state, modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            items(episodes, key = { it }) { number ->
                val p = data.second["${current.slug}/$number"]
                Row(Modifier.fillMaxWidth().clickable { play(number) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text((if (number == current.number) "▶ " else "") + "E$number", Modifier.weight(1f))
                    if (number in data.first) Text(uiText("✓ "))
                    if (number in saved) Text(tr(app, "Offline ", "محمل "))
                    if (p != null && number !in data.first) Text("${(p.fraction * 100).toInt()}%")
                }
            }
        }
    }
}

val ENHANCE_LABELS = mapOf("off" to "Original", "sharpen" to "Sharpen", "strong" to "Sharp+", "upscale" to "1440p")
@Composable
fun OfflinePlayerScreen(app: OrbitApp, activity: MainActivity, navigator: Navigator, route: Route.OfflinePlayer) {
    val record = remember(route.downloadId) { app.library.value.downloads.firstOrNull { it.id == route.downloadId } }
    val ref = EpisodeRef(route.key.substringBefore('/'), route.key.substringAfter('/').toIntOrNull()?.takeIf { it > 0 })
    PlayerScreen(app, activity, navigator, Route.Player(ref, record?.title ?: route.title, record?.poster.orEmpty()), offlineOnly = true)
}
/**
 * Fallback: the host's own player, inside a page on WitAnime's origin that
 * mounts the stream gate the way the site does. Pop-ups, new windows, ad
 * hosts and navigations away are blocked.
 */
@Composable
private fun WebVideo(token: String, sandbox: Any?, referrerPolicy: String) {
    val html = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
        iframe{position:fixed;top:0;left:0;width:100%;height:100%;border:0}</style></head>
        <body>
        <iframe src="/watch/stream-gate/$token" ${SessionEngine.sandboxAttr(sandbox)} referrerpolicy="$referrerPolicy"
          allow="autoplay *; encrypted-media *; picture-in-picture *; fullscreen *" allowfullscreen></iframe></body></html>
    """.trimIndent()
    key(token) { AndroidView(
        factory = { context ->
            WebView(context).apply {
                configureWebView(this, autoplay = true)
                // The provider's video cannot tell the app it is playing, so keep the screen on while it is shown.
                keepScreenOn = true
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
    ) }
}
