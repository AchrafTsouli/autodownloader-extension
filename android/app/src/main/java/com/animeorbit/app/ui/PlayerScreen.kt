package com.animeorbit.app.ui
import android.content.pm.ActivityInfo
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.zIndex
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
    data class Native(val stream: CapturedStream, val server: SiteSource?) : PlayMode
    data object Resolving : PlayMode
    data class Local(val record: DownloadRecord) : PlayMode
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
        val prevCutout = activity.window.attributes.layoutInDisplayCutoutMode
        activity.window.attributes = activity.window.attributes.apply {
            layoutInDisplayCutoutMode = if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        activity.fullScreenCount++
        if (landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity.fullScreenCount--
            if (activity.fullScreenCount > 0) return@onDispose
            activity.window.attributes = activity.window.attributes.apply {
                layoutInDisplayCutoutMode = prevCutout
            }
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
    var targetSource by remember(ref) { mutableStateOf<SiteSource?>(null) }
    var requestSeq by remember(ref) { mutableIntStateOf(0) }
    var reload by remember(ref) { mutableIntStateOf(0) }
    var resolverPhase by remember(ref) { mutableStateOf(ResolverPhase.LoadingSources) }
    var connecting by remember(ref) { mutableStateOf<SiteSource?>(null) }
    var sourceSheet by remember { mutableStateOf(false) }
    var lastFailure by remember(ref) { mutableStateOf("") }
    var preferNetwork by remember(ref) { mutableStateOf(false) }
    var localEpisodes by remember(ref.slug) { mutableStateOf<List<DownloadRecord>>(emptyList()) }
    val failed = remember(ref) { mutableSetOf<String>() }
    var prewarmedNext by remember(ref) { mutableStateOf(false) }
    var postWatchDone by remember(ref) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    FullScreenEffect(activity, settings.landscapePlayer)
    val next = ref.number?.let { PlaybackPolicy.next(if (offlineOnly) localEpisodes.map { record -> record.number }.sorted() else episodes, it, app.library.value.watched[ref.slug].orEmpty(), settings.nextMode) }
    fun onMarkedWatched() {
        if (postWatchDone) return
        postWatchDone = true
        val curSettings = app.library.value.settings
        if (curSettings.autoDeleteWatchedDownloads) {
            scope.launch(Dispatchers.IO) {
                app.downloads.completed(ref.key)?.let { app.downloads.deleteAny(it, app.userAgent) }
            }
        }
        val token = curSettings.anilistToken.trim()
        if (token.isNotEmpty()) {
            val follow = app.library.value.follows[ref.slug]
            val epNum = ref.number ?: 1
            scope.launch(Dispatchers.IO) {
                runCatching {
                    com.animeorbit.app.data.AniListSync.syncEntry(
                        token = token,
                        title = route.title,
                        progress = epNum,
                        status = follow?.status ?: "Watching",
                        rating = follow?.rating?.takeIf { it in 1..10 }
                    )
                }
            }
        }
    }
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

    suspend fun load(fresh: Boolean = false) {
        if (!preferNetwork) local()?.let { mode = PlayMode.Local(it); return }
        if (offlineOnly) {
            mode = PlayMode.Failed(tr(app, "This download is missing. Download it again from the anime page.", "التحميل غير موجود. أعد تنزيله من صفحة الأنمي."))
            return
        }
        if (fresh) {
            failed.clear()
            targetSource = null
            connecting = null
            reload++
        }
        requestSeq++
        mode = PlayMode.Resolving
    }

    fun recover(reason: String, source: SiteSource?, gone: Boolean = false, stale: Boolean = false) {
        lastFailure = reason
        if (source != null && !gone) learn(source.label, false)
        source?.let { failed += it.token }
        val nextCandidate = PlaybackPolicy.ordered(servers, app.library.value.settings).firstOrNull { it.token !in failed }
        if (stale && nextCandidate == null) {
            targetSource = null
            connecting = null
            mode = PlayMode.Failed(tr(app, "Session expired or servers unavailable. Tap Retry to reload.", "انتهت الجلسة أو تعذر تحميل السيرفرات. اضغط إعادة المحاولة."))
            return
        }
        if (nextCandidate != null) {
            targetSource = nextCandidate
            if (stale) reload++
            requestSeq++
            mode = PlayMode.Resolving
        } else {
            targetSource = null
            mode = PlayMode.Failed(
                if (gone && source != null) tr(app, "${source.label} removed this file. Pick another server or retry.", "${source.label} حذف هذا الملف. اختر سيرفرًا آخر أو أعد المحاولة.")
                else tr(app, "No compatible stream played. Retry or choose another server.", "لا يوجد بث متوافق. أعد المحاولة أو اختر سيرفرًا آخر.")
            )
        }
    }

    LaunchedEffect(ref) {
        launch { localEpisodes = withContext(Dispatchers.IO) { app.downloads.completedFor(ref.slug) } }
        launch { if (!ref.isMovie && !offlineOnly) attempt { app.pages.episodeList(ref.slug) }?.let { episodes = it } }
    }
    // While casting, the TV plays and this screen is its remote; afterwards the phone resumes from the saved position.
    val casting = Casting.active
    LaunchedEffect(ref, casting) {
        if (!casting) load(fresh = false)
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
    // Sleep timer by the clock.
    LaunchedEffect(SleepTimer.endsAt) {
        val at = SleepTimer.endsAt ?: return@LaunchedEffect
        delay((at - System.currentTimeMillis()).coerceAtLeast(0))
        SleepTimer.fire()
        if (mode is PlayMode.Resolving) navigator.back()
    }
    LaunchedEffect(countdown) { countdown?.let { if (it <= 0) nextEpisode() else { delay(1_000); countdown = it - 1 } } }
    val title = route.title + (ref.number?.let { n -> " · E$n" + (episodes.takeIf { it.size > 1 && n in it }?.let { "/${it.last()}" } ?: "") } ?: "")
    var sleepSheet by remember { mutableStateOf(false) }

    val mountResolver = !casting && !offlineOnly && mode !is PlayMode.Local && (mode is PlayMode.Resolving || mode is PlayMode.Native || mode is PlayMode.Failed)
    val interactiveWebView = mode is PlayMode.Resolving && (resolverPhase == ResolverPhase.AwaitingTap || resolverPhase == ResolverPhase.Challenge)
    val aura = rememberPosterAura(route.poster.takeIf { it.isNotBlank() })

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Single persistent resolver slot per episode: never detached/recreated across phases, so
        // server switches and automatic fallbacks reuse the user-activated page without another tap.
        if (mountResolver) {
            key(ref, reload) {
                NativeResolver(
                    ref = ref, settings = settings, active = mode is PlayMode.Resolving,
                    target = targetSource, requestSeq = requestSeq,
                    playLabel = tr(app, "▶  Play", "▶  تشغيل"),
                    rtl = settings.language == "ar",
                    onSources = { servers = it },
                    onSelected = { connecting = it },
                    onPhase = { resolverPhase = it },
                    onStream = { stream, source ->
                        lastFailure = ""
                        learn(source.label, true)
                        mode = PlayMode.Native(stream, source)
                    },
                    onFailure = { reason, source, gone, stale ->
                        if (source != null) recover(reason, source, gone = gone, stale = stale)
                        else { lastFailure = reason; mode = PlayMode.Failed(reason) }
                    },
                    modifier = Modifier.align(Alignment.Center).zIndex(if (interactiveWebView) 2f else -1f)
                )
            }
        }

        if (casting) CastPanel(app, onBack = { navigator.back() }, onEpisodes = if (ref.isMovie) null else ({ episodeSheet = true }))
        else when (val current = mode) {
            is PlayMode.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(); Text(current.message, color = Color.White, modifier = Modifier.padding(12.dp))
                TextButton(onClick = { sourceSheet = true }) { Text(tr(app, "Sources", "السيرفرات")) }
            }
            is PlayMode.Failed -> {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(current.message, color = Color.White)
                    if (lastFailure.isNotEmpty()) Text(lastFailure, color = Color.LightGray, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    Row(Modifier.padding(top = 8.dp)) {
                        TextButton(onClick = { scope.launch { load(fresh = true) } }) { Text(tr(app, "Retry", "إعادة المحاولة")) }
                        TextButton(onClick = { sourceSheet = true }) { Text(tr(app, "Sources", "السيرفرات")) }
                        TextButton(onClick = { navigator.back() }) { Text(tr(app, "Back", "رجوع")) }
                    }
                }
                PlayerBar(app, title, { navigator.back() }, if (ref.isMovie) null else ({ episodeSheet = true }),
                    { sourceSheet = true }, next?.let { { nextEpisode() } })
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
                        sourceLabel = native?.let { it.server?.label ?: "WitAnime" } ?: tr(app, "Offline", "بدون إنترنت"),
                        dataSource = remember(record?.id) { record?.takeIf { it.isStream }?.let { StreamStore.dataSource(activity, it, app.userAgent, offline = true) } },
                        onProgress = { pos, dur ->
                            app.library.saveProgress(ref, route.title, route.poster, pos, dur)
                            if (dur > 0) {
                                val pct = pos.toFloat() / dur
                                if (pct >= settings.watchedThreshold / 100f) onMarkedWatched()
                                if (!prewarmedNext && !offlineOnly && next != null && pct >= 0.80f) {
                                    prewarmedNext = true
                                    val nextUrl = Site.ORIGIN + EpisodeRef(ref.slug, next).path
                                    scope.launch(Dispatchers.IO) {
                                        runCatching {
                                            StreamStore.httpClient.newCall(
                                                okhttp3.Request.Builder().url(nextUrl).header("User-Agent", app.userAgent).build()
                                            ).execute().close()
                                        }
                                    }
                                }
                            }
                        },
                        // A server still being learned might hand over a short advert instead of the episode.
                        minDurationMs = if (native != null && !ref.isMovie && native.server?.label?.lowercase() !in NativeServers.KNOWN) 75_000 else 0,
                        onCast = { position -> askCast(position) },
                        onEnded = {
                            app.library.setWatchedThrough(ref)
                            onMarkedWatched()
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
            PlayMode.Resolving -> {
                // Orbital Lock-On Atmosphere: softly dimmed poster + adaptive nebula + animated orbital rings.
                if (route.poster.isNotBlank()) {
                    AsyncImage(
                        route.poster, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().alpha(0.20f)
                    )
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)))
                CelestialAuraBackdrop(aura, Modifier.fillMaxSize(), intensity = 0.42f)

                if (interactiveWebView) {
                    if (resolverPhase == ResolverPhase.AwaitingTap) {
                        OrbitalLockRings(
                            primary = aura.primary,
                            secondary = aura.secondary,
                            modifier = Modifier.align(Alignment.Center).size(220.dp).zIndex(1f)
                        )
                    }
                    Column(Modifier.align(Alignment.Center).zIndex(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.height(64.dp), contentAlignment = Alignment.BottomCenter) {
                            Text(
                                when (resolverPhase) {
                                    ResolverPhase.Challenge -> tr(app, "Complete verification to continue", "أكمل التحقق للمتابعة")
                                    else -> connecting?.let { "${it.label} · ${it.quality}" }
                                        ?: tr(app, "Loading sources…", "جارٍ تحميل السيرفرات…")
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(bottom = 14.dp)
                                    .celestialGlass(RoundedCornerShape(50), borderColor = aura.primary.copy(alpha = 0.45f), fill = Celestial.GlassPhoto)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(Modifier.height(if (resolverPhase == ResolverPhase.Challenge) 132.dp else 72.dp))
                        Box(Modifier.height(48.dp), contentAlignment = Alignment.TopCenter) {
                            Text(
                                if (resolverPhase == ResolverPhase.Challenge) tr(app, "Complete the check above to play", "أكمل التحقق أعلاه للتشغيل")
                                else tr(app, "Auto-selected fastest native server", "تم اختيار أسرع سيرفر تلقائياً"),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.65f),
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                    }
                } else {
                    OrbitalLockRings(
                        primary = aura.primary,
                        secondary = aura.secondary,
                        modifier = Modifier.align(Alignment.Center).size(190.dp)
                    )
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = aura.primary, strokeWidth = 3.dp)
                        Text(
                            connecting?.let { "${it.label} · ${it.quality}" }
                                ?: tr(app, "Loading sources…", "جارٍ تحميل السيرفرات…"),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 14.dp)
                        )
                        TextButton(onClick = { sourceSheet = true }) {
                            Text(tr(app, "Sources", "السيرفرات"), color = aura.primary)
                        }
                    }
                }
                PlayerBar(app, title, { navigator.back() }, if (ref.isMovie) null else ({ episodeSheet = true }),
                    { sourceSheet = true }, next?.let { { nextEpisode() } })
            }
        }
        countdown?.let { seconds -> if (!activity.inPip && next != null) UpNextCard(app, route.poster, route.title, next, seconds,
            settings.nextCountdown, Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(24.dp),
            onPlay = { nextEpisode() }, onCancel = { countdown = null }) }
    }
    if (episodeSheet) EpisodePicker(app, episodes, ref, { episodeSheet = false }, { episodeSheet = false; go(it) })
    if (sourceSheet) SourcesSheet(app, settings, PlaybackPolicy.ordered(servers, settings), (mode as? PlayMode.Native)?.server ?: connecting,
        enabled = true, dismiss = { sourceSheet = false },
        pick = { source ->
            sourceSheet = false
            failed.clear()
            targetSource = source
            requestSeq++
            mode = PlayMode.Resolving
        },
        refresh = {
            sourceSheet = false
            preferNetwork = true
            scope.launch { load(fresh = true) }
        })
    if (sleepSheet) SleepSheet(app, endOfEpisodeAvailable = true) { sleepSheet = false }
    if (castSheet) CastSheet(app, dismiss = { castSheet = false }) { device ->
        castSheet = false
        val known = when (val current = mode) {
            is PlayMode.Native -> CastSource.Stream(current.stream, current.server?.label ?: "WitAnime")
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
 * Zero-Chrome Cinema HUD top bar: floating frosted glass capsules over the video
 * so the frame stays open and unobstructed.
 */
@Composable
private fun PlayerBar(app: OrbitApp, title: String, onBack: () -> Unit, onEpisodes: (() -> Unit)?, onSources: () -> Unit, onNext: (() -> Unit)?,
                      extra: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xA6000000), Color.Transparent)))
            .safeDrawingPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Left floating glass capsule: Back + Title
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                .padding(end = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BarIcon(Icons.AutoMirrored.Filled.ArrowBack, uiText("Back"), onBack)
            Text(
                title,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.weight(1f))
        // Right floating glass action capsule
        Row(
            modifier = Modifier
                .celestialGlass(RoundedCornerShape(50), borderColor = Color.White.copy(alpha = 0.2f), fill = Celestial.GlassPhoto)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            extra()
            onEpisodes?.let { BarIcon(Icons.AutoMirrored.Filled.List, tr(app, "Episodes", "الحلقات"), it) }
            BarIcon(Icons.Filled.Dns, tr(app, "Quality and sources", "الجودة والسيرفرات"), onSources)
            onNext?.let { BarIcon(Icons.Filled.SkipNext, tr(app, "Next episode", "الحلقة التالية"), it) }
        }
    }
}

/** One crisp icon button inside the floating player glass capsule. */
@Composable
fun BarIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EpisodePicker(app: OrbitApp, episodes: List<Int>, current: EpisodeRef, dismiss: () -> Unit, play: (Int) -> Unit) {
    val data by rememberLibrary(app) { Triple(it.watched[current.slug].orEmpty(), it.progress.filterValues { p -> p.slug == current.slug }, it.downloads) }
    var saved by remember { mutableStateOf<Set<Int>>(emptySet()) }
    LaunchedEffect(data.third) { saved = withContext(Dispatchers.IO) { app.downloads.completedFor(current.slug).map { it.number }.toSet() } }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Text(
            tr(app, "Episodes", "الحلقات"),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
        )
        val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = episodes.indexOf(current.number).coerceAtLeast(0))
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
        ) {
            items(episodes, key = { it }) { number ->
                val p = data.second["${current.slug}/$number"]
                val isCurrent = number == current.number
                val isWatched = number in data.first
                val isOffline = number in saved
                Row(
                    Modifier
                        .fillMaxWidth()
                        .celestialCard(
                            RoundedCornerShape(14.dp),
                            borderColor = if (isCurrent) Celestial.Violet else Celestial.CardBorder
                        )
                        .clickable { play(number) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        (if (isCurrent) "▶ " else "") + "${tr(app, "Episode", "الحلقة")} $number",
                        fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (isCurrent) Celestial.Violet else Celestial.Ink,
                        modifier = Modifier.weight(1f)
                    )
                    if (isOffline) {
                        Text(
                            tr(app, "Offline", "محمل"),
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Celestial.Aurora,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Celestial.Aurora.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    if (isWatched) {
                        Text("✓", color = Celestial.Aurora, fontWeight = FontWeight.ExtraBold)
                    } else if (p != null) {
                        Text("${(p.fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Celestial.Amber)
                    }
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
