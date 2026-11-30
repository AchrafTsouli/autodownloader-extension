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
import com.animeorbit.app.download.StreamStore
import com.animeorbit.app.player.PlaybackPolicy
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
    suspend fun select(source: SiteSource): Boolean {
        mode = PlayMode.Loading("${tr(app, "Opening", "جارٍ فتح")} ${source.label} ${source.quality}…")
        if (source.label in SessionEngine.NATIVE_SERVERS) {
            val stream = attempt { activity.engine.resolveStream(source.token, 15_000) }
            if (stream != null) { mode = PlayMode.Native(stream, source); return true }
        }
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
            val ordered = PlaybackPolicy.ordered(servers, app.library.value.settings).filter { it.token !in failed }
            for (source in ordered.filter { it.label in SessionEngine.NATIVE_SERVERS }) {
                mode = PlayMode.Loading("${source.label} ${source.quality}…")
                val stream = attempt { activity.engine.resolveStream(source.token, 15_000) }
                if (stream != null) { mode = PlayMode.Native(stream, source); return }
                failed += source.token
            }
            for (source in ordered.filter { it.label !in SessionEngine.NATIVE_SERVERS }) if (select(source)) return else failed.add(source.token)
            if (!refreshUsed && servers.isNotEmpty()) {
                refreshUsed = true; failed.clear(); switching = false; load(fresh = true); return
            }
            mode = PlayMode.Failed(tr(app, "No compatible source played. Retry to refresh expired links, or change quality preferences.", "تعذر تشغيل مصدر مناسب. أعد المحاولة لتحديث الروابط أو غيّر الجودة."))
        } finally { switching = false }
    }
    fun recover(reason: String, source: SiteSource?) {
        if (switching) return
        lastFailure = reason; source?.let { failed += it.token }
        scope.launch { load() }
    }
    LaunchedEffect(ref) {
        launch { localEpisodes = withContext(Dispatchers.IO) { app.downloads.completedFor(ref.slug) } }
        launch { if (!ref.isMovie && !offlineOnly) attempt { app.pages.episodeList(ref.slug) }?.let { episodes = it } }
        load(fresh = true)
    }
    LaunchedEffect(countdown) { countdown?.let { if (it <= 0) nextEpisode() else { delay(1_000); countdown = it - 1 } } }
    val title = route.title + (ref.number?.let { " · E$it" } ?: "")
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (val current = mode) {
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
                    native?.let { MediaItem.Builder().setUri(it.stream.url).apply { if (it.stream.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build() }
                        ?: record?.let { if (it.isStream) StreamStore.mediaItem(it) else app.downloads.playableUri(it.id)?.let(MediaItem::fromUri) }
                }
                if (media != null) key(ref.key, media.localConfiguration?.uri) {
                    NativeVideo(app, activity, media, native?.stream?.playbackHeaders().orEmpty(),
                        startAt = app.library.value.progressOf(ref)?.takeIf { it.positionMs < it.durationMs - 1_000 }?.positionMs ?: 0,
                        quality = native?.server?.quality ?: record?.quality.orEmpty(),
                        sourceLabel = native?.server?.label ?: tr(app, "Offline", "بدون إنترنت"),
                        dataSource = remember(record?.id) { record?.takeIf { it.isStream }?.let { StreamStore.dataSource(activity, it, app.userAgent, offline = true) } },
                        onProgress = { pos, dur -> app.library.saveProgress(ref, route.title, route.poster, pos, dur) },
                        onEnded = { app.library.setWatchedThrough(ref); if (app.library.value.settings.autoNext && next != null) countdown = app.library.value.settings.nextCountdown },
                        onError = { reason -> if (record != null) { app.library.editDownload(record.id) { it.copy(state = "missing", error = reason) }; preferNetwork = true; mode = PlayMode.Failed(if (offlineOnly)
                            tr(app, "Saved media is incomplete or missing. Download this episode again.", "الملف المحفوظ غير مكتمل أو غير موجود. أعد تحميل الحلقة.")
                            else tr(app, "Saved media is unavailable. Retry to stream online.", "الملف المحفوظ غير متاح. أعد المحاولة للبث عبر الإنترنت.")) } else recover(reason, native?.server) },
                        overlay = { visible, actions -> if (visible) PlayerBar(app, title, onBack = { navigator.back() }, onEpisodes = if (ref.isMovie) null else ({ episodeSheet = true }),
                            onSources = { sourceSheet = true }, onNext = next?.let { { nextEpisode() } }, extra = actions) }
                    )
                } else Text(tr(app, "File unavailable", "الملف غير متاح"), color = Color.White)
            }
            is PlayMode.Web -> {
                // Touches go to the provider's player; this only watches them (Initial pass, nothing consumed)
                // to bring the bar back together with the provider's own controls.
                var barVisible by remember(current.token) { mutableStateOf(true) }
                var touches by remember(current.token) { mutableIntStateOf(0) }
                LaunchedEffect(touches, barVisible) { if (barVisible) { delay(4_000); barVisible = false } }
                Box(Modifier.fillMaxSize().pointerInput(current.token) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.changedToDown() }) { barVisible = true; touches++ }
                        }
                    }
                }) {
                    WebVideo(current.token, current.sandbox)
                    AnimatedVisibility(barVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                        PlayerBar(app, title, { navigator.back() }, if (ref.isMovie) null else ({ episodeSheet = true }), { sourceSheet = true }, next?.let { { nextEpisode() } }) {
                            BarIcon(Icons.Filled.CheckCircle, tr(app, "Mark watched", "تمت المشاهدة")) {
                                app.library.setWatchedThrough(ref)
                                android.widget.Toast.makeText(activity, tr(app, "Marked watched", "تم تحديدها كمشاهدة"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                            BarIcon(Icons.Filled.SwapHoriz, tr(app, "Try another source", "تجربة سيرفر آخر")) { recover("Embedded source did not play", current.server) }
                        }
                    }
                }
            }
        }
        countdown?.let { seconds -> if (!activity.inPip) Column(Modifier.align(Alignment.Center).background(Color(0xE6000000)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr(app, "Next episode in $seconds", "الحلقة التالية خلال $seconds"), color = Color.White)
            Row { TextButton(onClick = { countdown = null }) { Text(tr(app, "Cancel", "إلغاء")) }; TextButton(onClick = { nextEpisode() }) { Text(tr(app, "Play now", "شغّل الآن")) } }
        } }
    }
    if (episodeSheet) EpisodePicker(app, episodes, ref, { episodeSheet = false }, { episodeSheet = false; go(it) })
    if (sourceSheet) AlertDialog(onDismissRequest = { sourceSheet = false }, title = { Text(tr(app, "Quality and sources", "الجودة والسيرفرات")) }, text = {
        Column(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChoiceRow(listOf("Auto", "4K", "FHD", "HD", "SD"), settings.quality, { it }) { q -> app.library.settings { it.copy(quality = q) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(app, "Never exceed selected quality", "عدم تجاوز الجودة المختارة"), Modifier.weight(1f)); Switch(settings.qualityCeiling, { value -> app.library.settings { it.copy(qualityCeiling = value) } }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(app, "Prefer dubbed", "تفضيل المدبلج"), Modifier.weight(1f)); Switch(settings.preferDub, { value -> app.library.settings { it.copy(preferDub = value) } }) }
            Text(tr(app, "Native: resume, gestures, subtitles. Embedded: provider controls; mark watched manually.", "المشغل الأصلي: استئناف وإيماءات وترجمة. المضمن: تحكم المزود وتحديد المشاهدة يدوياً."), style = MaterialTheme.typography.bodySmall)
            LazyColumn { items(PlaybackPolicy.ordered(servers, settings), key = { it.token }) { source ->
                TextButton(enabled = !switching, onClick = { sourceSheet = false; failed.remove(source.token); scope.launch { switching = true; try { if (!select(source)) mode = PlayMode.Failed("Source unavailable") } finally { switching = false } } }) {
                    Text("${source.label} · ${source.quality} · ${source.version}/${source.lang}" + if (source.label in SessionEngine.NATIVE_SERVERS) " · Native" else " · Web")
                }
            } }
        }
    }, confirmButton = { TextButton(onClick = { sourceSheet = false; failed.clear(); preferNetwork = true; scope.launch { load(fresh = true) } }) { Text(tr(app, "Apply / refresh", "تطبيق / تحديث")) } })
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
private fun WebVideo(token: String, sandbox: Any?) {
    val html = """
        <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
        iframe{position:fixed;top:0;left:0;width:100%;height:100%;border:0}</style></head>
        <body>
        <iframe src="/watch/stream-gate/$token" ${SessionEngine.sandboxAttr(sandbox)} referrerpolicy="no-referrer"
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
