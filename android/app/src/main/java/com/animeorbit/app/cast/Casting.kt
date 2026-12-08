package com.animeorbit.app.cast

import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.player.NativeServers
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.player.SleepTimer
import com.animeorbit.app.site.CapturedStream
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.SessionEngine
import com.animeorbit.app.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The episode on the TV. */
data class CastEpisode(val ref: EpisodeRef, val title: String, val poster: String)

/** A source the phone already has: the stream its own player found, or a saved episode. */
sealed interface CastSource {
    data class Stream(val stream: CapturedStream, val server: String? = null) : CastSource
    data class Saved(val record: DownloadRecord) : CastSource
}

/** [serverProblem]: the TV reached the video but could not play it, so another server may work. */
private class CastFailure(message: String, val serverProblem: Boolean = false) : Exception(message)

/**
 * The site engine times out with TimeoutCancellationException, a kind of
 * cancellation: let through, it would end the cast silently and leave the
 * panel on "Trying…" forever. Turned into an ordinary failure instead.
 */
private suspend fun <T> timeoutAsFailure(block: suspend () -> T): T =
    try { block() } catch (timeout: TimeoutCancellationException) { throw CastFailure("The site did not answer in time") }

private const val LOCAL_NETWORK ="android.permission.ACCESS_LOCAL_NETWORK"
/** How long the TV may take to start a video before the panel says what went wrong. */
private const val LOAD_TIMEOUT_MS = 45_000L

/**
 * The cast session: one TV, one episode at a time. It lives outside any
 * screen, so it keeps going with the phone locked (CastService keeps the app
 * running) and survives leaving the player. Compose reads its state directly.
 */
object Casting {
    private const val TAG = "OrbitCasting"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The site session, kept by MainActivity: needed to find the stream of the next episode. */
    @Volatile var engine: SessionEngine? = null

    var episode by mutableStateOf<CastEpisode?>(null); private set
    var deviceName by mutableStateOf(""); private set
    var deviceKind by mutableStateOf(CastKind.DLNA); private set
    var target by mutableStateOf<CastTarget?>(null); private set
    var status by mutableStateOf<RemoteStatus?>(null); private set
    /** What is happening while the TV is not playing yet ("Finding a source…"). */
    var message by mutableStateOf<String?>(null); private set
    /** A problem the user must act on (retry or stop); [message] says what. */
    var problem by mutableStateOf(false); private set
    var countdown by mutableStateOf<Int?>(null); private set
    var volume by mutableStateOf<Int?>(null); private set
    var next by mutableStateOf<Int?>(null); private set

    /** A session exists (connecting included). */
    val active get() = episode != null

    private var app: OrbitApp? = null
    private var media: RelayMedia? = null
    private var loadJob: Job? = null
    private var pollJob: Job? = null
    private var countdownJob: Job? = null
    private var sleepJob: Job? = null
    private var episodes: List<Int> = emptyList()
    private var endedHandled = false
    /** When the TV accepted the current video; null once it has started playing. */
    private var waitingSince: Long? = null
    /** The server on the TV now (null: the phone's saved copy). */
    private var server: String? = null
    /** Servers that failed on the TV for this episode; the next try skips them. */
    private val failedServers = mutableSetOf<String>()
    private var failedFor: String? = null
    /** At most this many automatic server changes per episode. */
    private const val MAX_SWITCHES = 3

    private fun text(en: String, ar: String) = app?.let { tr(it, en, ar) } ?: en

    /** Connects to [device] and plays [episode] there from [startMs]. */
    fun begin(app: OrbitApp, device: CastDevice, episode: CastEpisode, startMs: Long, known: CastSource?) {
        if (active) stop()
        this.app = app
        this.episode = episode
        deviceName = device.name
        deviceKind = device.kind
        status = null
        problem = false
        message = text("Connecting to ${device.name}…", "جارٍ الاتصال بـ ${device.name}…")
        CastService.start(app)
        watchSleepTimer()
        loadJob = scope.launch {
            try {
                target = device.connect()
                try { load(episode, startMs, known) } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                    if (error is CastFailure && error.serverProblem && tryAnotherServer(startMs)) { poll(); return@launch } else throw error
                }
                poll()
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                Log.w(TAG, "cast start failed", error)
                fail(error.message ?: text("Could not connect to the TV", "تعذر الاتصال بالتلفاز"))
            }
        }
    }

    /** Plays another episode on the same TV (next episode, episode list, or a new player screen). */
    fun playEpisode(episode: CastEpisode, startMs: Long? = null, known: CastSource? = null) {
        val app = app ?: return
        if (target == null) return
        countdownJob?.cancel(); countdown = null
        this.episode = episode
        val from = startMs ?: app.library.value.progressOf(episode.ref)?.takeIf { it.positionMs < it.durationMs - 30_000 }?.positionMs ?: 0
        loadJob?.cancel()
        loadJob = scope.launch {
            try { load(episode, from, known) } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                Log.w(TAG, "cast load failed", error)
                if (error is CastFailure && error.serverProblem && tryAnotherServer(from)) return@launch
                fail(error.message ?: text("The TV could not play this episode", "تعذر تشغيل الحلقة على التلفاز"))
            }
        }
    }

    /**
     * The server failed on the TV (it could not open it, got stuck, or stopped
     * with an error mid-episode): try the episode's next server from the same
     * position, as the phone's player does. False when nothing is left to try.
     */
    private fun tryAnotherServer(positionMs: Long): Boolean {
        val current = episode ?: return false
        val failed = server ?: return false
        if (failedFor != current.ref.key) { failedServers.clear(); failedFor = current.ref.key }
        if (failedServers.size >= MAX_SWITCHES) return false
        failedServers += failed
        Log.w(TAG, "$failed failed on the TV, trying another server at ${positionMs / 1000}s")
        problem = false
        playEpisode(current, positionMs.coerceAtLeast(0))
        message = text("$failed did not work on the TV, trying another server…", "لم يعمل $failed على التلفاز، تجربة سيرفر آخر…")
        return true
    }

    /** Tries again from the last known position, with freshly found sources. */
    fun retry() {
        val current = episode ?: return
        playEpisode(current, status?.positionMs?.takeIf { it > 0 } ?: app?.library?.value?.progressOf(current.ref)?.positionMs)
    }

    private suspend fun load(episode: CastEpisode, startMs: Long, known: CastSource?) {
        val app = app ?: return
        val target = target ?: return
        problem = false
        endedHandled = false
        status = RemoteStatus(RemoteState.LOADING, startMs, 0)
        message = text("Finding a source…", "جارٍ البحث عن سيرفر…")
        // Without it Android 17 silently drops the TV's requests to the phone.
        if (Build.VERSION.SDK_INT >= 37 && app.checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED)
            throw CastFailure(text("Allow Anime Orbit to use the local network (Settings › Apps › Anime Orbit › Permissions), then try again",
                "اسمح لـ Anime Orbit باستخدام الشبكة المحلية (الإعدادات › التطبيقات › Anime Orbit › الأذونات) ثم أعد المحاولة"))
        val started = System.currentTimeMillis()
        val source = relaySource(app, episode.ref, known)
        message = text("Sending to ${target.name}…", "جارٍ الإرسال إلى ${target.name}…")
        media?.let { Relay.release(it.id) }
        val published = try { Relay.publish(app, source, app.userAgent, castHeight(app)) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { throw CastFailure(error.message ?: text("Could not read this server", "تعذرت قراءة السيرفر"), serverProblem = true) }
        media = published
        val subtitle = episode.ref.number?.let { "E$it" } ?: text("Movie", "فيلم")
        waitingSince = null
        val loaded = try { withTimeoutOrNull(LOAD_TIMEOUT_MS) { target.load(CastItem(episode.title, subtitle, episode.poster, published), startMs) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { throw CastFailure(error.message ?: text("The TV could not open the video", "تعذر على التلفاز فتح الفيديو"), serverProblem = true) }
        loaded ?: throw CastFailure(stuckReason(published), serverProblem = Relay.requests(published.id) > 0)
        Log.i(TAG, "${server ?: "saved copy"} sent to the TV in ${System.currentTimeMillis() - started} ms")
        waitingSince = System.currentTimeMillis()
        message = null
        CastService.refresh()
        scope.launch { refreshEpisodes(app, episode.ref) }
    }

    private suspend fun relaySource(app: OrbitApp, ref: EpisodeRef, known: CastSource?): RelaySource {
        val skip = if (failedFor == ref.key) failedServers.toSet() else emptySet()
        when (known) {
            is CastSource.Stream -> if (known.server == null || known.server !in skip) {
                server = known.server
                return RelaySource.Network(known.stream.url, known.stream.playbackHeaders(), known.stream.isHls)
            }
            is CastSource.Saved -> { server = null; return savedSource(app, known.record) }
            null -> {}
        }
        withContext(Dispatchers.IO) { app.downloads.completed(ref.key) }?.let { record ->
            runCatching { return savedSource(app, record).also { server = null } }
        }
        val engine = engine ?: throw CastFailure(text("Open Anime Orbit to load this episode", "افتح التطبيق لتحميل هذه الحلقة"))
        // The TV's own quality (Settings > Playback), not the phone's.
        val settings = app.library.value.settings.let { it.copy(quality = it.castQuality) }
        val servers = timeoutAsFailure { engine.sources(ref) }.filter { it.kind == "players" && it.label !in skip }
        // Only servers that hand over a video address can be cast; the embedded players cannot.
        for (candidate in PlaybackPolicy.ordered(servers, settings).filter { NativeServers.worthTrying(it.label, app.library.value.settings) }) {
            message = text("Trying ${candidate.label} ${candidate.quality}…", "تجربة ${candidate.label} ${candidate.quality}…")
            val confirmed = NativeServers.confirmed(candidate.label, app.library.value.settings)
            val stream = try { timeoutAsFailure { engine.resolveStream(candidate.token, if (confirmed) 15_000 else 12_000, castHeight(app)) } }
                catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            app.library.settings { it.copy(nativeScores = NativeServers.record(it.nativeScores, candidate.label, stream != null)) }
            if (stream != null) {
                server = candidate.label
                return RelaySource.Network(stream.url, stream.playbackHeaders(), stream.isHls)
            }
        }
        throw CastFailure(text("None of this episode's servers can be cast. Use screen mirroring (Smart View) instead.",
            "لا يمكن إرسال أي سيرفر لهذه الحلقة. استخدم انعكاس الشاشة (Smart View)."))
    }

    private fun castHeight(app: OrbitApp) = PlaybackPolicy.height(app.library.value.settings.castQuality).takeIf { it in 1..4320 } ?: 1080

    private fun savedSource(app: OrbitApp, record: DownloadRecord): RelaySource =
        if (record.isStream) RelaySource.Saved(record)
        else RelaySource.File(
            app.downloads.playableUri(record.id) ?: throw CastFailure(text("The saved file is missing", "الملف المحفوظ غير موجود")),
            Mime.forFileName(record.fileName) ?: throw CastFailure(text("This saved file type cannot be cast", "لا يمكن إرسال هذا النوع من الملفات"))
        )

    private suspend fun refreshEpisodes(app: OrbitApp, ref: EpisodeRef) {
        val number = ref.number ?: run { next = null; return }
        if (episodes.isEmpty() || number !in episodes) {
            episodes = app.library.value.follows[ref.slug]?.knownEpisodes.orEmpty()
            runCatching { app.pages.episodeList(ref.slug) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { episodes = it }
        }
        next = PlaybackPolicy.next(episodes, number, app.library.value.watched[ref.slug].orEmpty(), app.library.value.settings.nextMode)
    }

    /** Reads the TV's state every second; saves progress, notices the end of the episode. */
    private fun poll() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var lastSave = 0L
            var lastVolume = 0L
            var errors = 0
            while (isActive) {
                delay(1_000)
                val target = target ?: break
                if (loadJob?.isActive == true || problem) continue
                val now = System.currentTimeMillis()
                val current = try { target.status().also { errors = 0 } } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                    if (++errors >= 6) fail(text("Lost contact with the TV", "انقطع الاتصال بالتلفاز"))
                    continue
                }
                status = current
                // A TV that never starts would otherwise show "loading" forever.
                val since = waitingSince
                if (current.state == RemoteState.PLAYING || current.state == RemoteState.PAUSED) waitingSince = null
                else if (since != null && now - since > LOAD_TIMEOUT_MS &&
                    (current.state == RemoteState.LOADING || current.state == RemoteState.BUFFERING)) {
                    waitingSince = null
                    val reason = media?.let(::stuckReason) ?: text("The TV did not start the video", "لم يبدأ التلفاز تشغيل الفيديو")
                    // Only a TV that reached the phone may do better with another server.
                    if (media?.let { Relay.requests(it.id) } == 0 || !tryAnotherServer(current.positionMs)) fail(reason)
                    continue
                }
                if (now - lastVolume > 5_000) { lastVolume = now; volume = runCatching { target.volume() }.getOrNull() ?: volume }
                if (current.state == RemoteState.PLAYING && current.durationMs > 0 && now - lastSave >= 10_000) { lastSave = now; saveProgress(current) }
                when (current.state) {
                    RemoteState.ENDED -> if (!endedHandled) { endedHandled = true; finished(current) }
                    RemoteState.STOPPED -> { saveProgress(current); fail(text("Playback stopped on the TV", "توقف التشغيل على التلفاز")) }
                    RemoteState.ERROR -> {
                        val at = current.positionMs.takeIf { it > 0 } ?: episode?.ref?.let { app?.library?.value?.progressOf(it)?.positionMs } ?: 0
                        if (!tryAnotherServer(at)) fail(current.error ?: text("The TV could not play this source", "تعذر تشغيل السيرفر على التلفاز"))
                    }
                    else -> {}
                }
                CastService.refresh()
            }
        }
    }

    private fun saveProgress(current: RemoteStatus) {
        val app = app ?: return
        val episode = episode ?: return
        if (current.durationMs > 0 && current.positionMs > 0)
            app.library.saveProgress(episode.ref, episode.title, episode.poster, current.positionMs.coerceAtMost(current.durationMs), current.durationMs)
    }

    private fun finished(current: RemoteStatus) {
        val app = app ?: return
        val episode = episode ?: return
        if (current.durationMs > 0) app.library.saveProgress(episode.ref, episode.title, episode.poster, current.durationMs, current.durationMs)
        app.library.setWatchedThrough(episode.ref)
        if (SleepTimer.endOfEpisode) { SleepTimer.fire(); message = text("Sleep timer: stopped", "مؤقت النوم: تم الإيقاف"); return }
        val following = next
        if (app.library.value.settings.autoNext && following != null) startCountdown(following, app.library.value.settings.nextCountdown)
        else message = text("Finished", "انتهت")
        CastService.refresh()
    }

    private fun startCountdown(number: Int, seconds: Int) {
        countdownJob?.cancel()
        countdownJob = scope.launch {
            for (left in seconds downTo 1) { countdown = left; CastService.refresh(); delay(1_000) }
            countdown = null
            playNext()
        }
    }

    fun cancelCountdown() { countdownJob?.cancel(); countdown = null; message = text("Finished", "انتهت"); CastService.refresh() }

    fun playNext() {
        val current = episode ?: return
        val number = next ?: return
        playEpisode(CastEpisode(EpisodeRef(current.ref.slug, number), current.title, current.poster), startMs = null)
    }

    /** Why the TV is stuck: it never reached the phone, or it got the video and could not play it. */
    private fun stuckReason(published: RelayMedia): String {
        val requests = Relay.requests(published.id)
        Log.w(TAG, "TV stuck loading; it made $requests requests to the phone")
        return if (requests == 0) text(
            "The TV never reached the phone. Put both on the same Wi-Fi (not a guest network) and allow Anime Orbit to use the local network.",
            "لم يتصل التلفاز بالهاتف. ضع الجهازين على نفس شبكة Wi-Fi (ليست شبكة ضيوف) واسمح لـ Anime Orbit باستخدام الشبكة المحلية.")
        else text(
            "The TV reached the phone but could not play this server. Try again, or use screen mirroring.",
            "اتصل التلفاز بالهاتف لكنه لم يستطع تشغيل هذا السيرفر. أعد المحاولة أو استخدم انعكاس الشاشة.")
    }

    private fun fail(reason: String) {
        message = reason
        problem = true
        CastService.refresh()
    }

    fun togglePause() {
        val target = target ?: return
        val playing = status?.state == RemoteState.PLAYING
        status = status?.copy(state = if (playing) RemoteState.PAUSED else RemoteState.PLAYING)
        scope.launch { runCatching { if (playing) target.pause() else target.play() } }
        CastService.refresh()
    }

    fun pause() { if (status?.state == RemoteState.PLAYING) togglePause() }
    fun play() { if (status?.state == RemoteState.PAUSED) togglePause() }

    fun seekTo(positionMs: Long) {
        val target = target ?: return
        val duration = status?.durationMs ?: 0
        val position = if (duration > 0) positionMs.coerceIn(0, duration - 1_000) else positionMs.coerceAtLeast(0)
        status = status?.copy(positionMs = position)
        scope.launch { runCatching { target.seek(position) }.onFailure { Log.w(TAG, "seek failed", it) } }
    }

    fun seekBy(deltaMs: Long) = seekTo((status?.positionMs ?: 0) + deltaMs)

    fun setVolume(percent: Int) {
        val target = target ?: return
        volume = percent.coerceIn(0, 100)
        scope.launch { runCatching { target.setVolume(percent) } }
        CastService.refresh()
    }

    /** Ends the session: the TV stops, progress is saved, and the phone's player can resume from it. */
    fun stop() {
        val target = target
        status?.let(::saveProgress)
        loadJob?.cancel(); pollJob?.cancel(); countdownJob?.cancel(); sleepJob?.cancel()
        media?.let { Relay.release(it.id) }
        media = null
        this.target = null
        episode = null
        status = null
        message = null
        problem = false
        countdown = null
        next = null
        episodes = emptyList()
        app?.let { CastService.stop(it) }
        // Disconnecting stops the TV too (DLNA: Stop; Google Cast: ends the receiver app).
        if (target != null) scope.launch { withContext(NonCancellable) { runCatching { target.disconnect() } } }
    }

    private fun watchSleepTimer() {
        sleepJob?.cancel()
        sleepJob = scope.launch { snapshotFlow { SleepTimer.fired }.drop(1).collect { pause() } }
    }
}
