package com.animeorbit.app.cast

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The episode on the TV. */
data class CastEpisode(val ref: EpisodeRef, val title: String, val poster: String)

/** A source the phone already has: the stream its own player found, or a saved episode. */
sealed interface CastSource {
    data class Stream(val stream: CapturedStream) : CastSource
    data class Saved(val record: DownloadRecord) : CastSource
}

private class CastFailure(message: String) : Exception(message)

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
                load(episode, startMs, known)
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
                fail(error.message ?: text("The TV could not play this episode", "تعذر تشغيل الحلقة على التلفاز"))
            }
        }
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
        val source = relaySource(app, episode.ref, known)
        message = text("Sending to ${target.name}…", "جارٍ الإرسال إلى ${target.name}…")
        media?.let { Relay.release(it.id) }
        val height = PlaybackPolicy.height(app.library.value.settings.quality).takeIf { it > 0 } ?: 1080
        val published = Relay.publish(app, source, app.userAgent, height)
        media = published
        val subtitle = episode.ref.number?.let { "E$it" } ?: text("Movie", "فيلم")
        target.load(CastItem(episode.title, subtitle, episode.poster, published), startMs)
        message = null
        CastService.refresh()
        scope.launch { refreshEpisodes(app, episode.ref) }
    }

    private suspend fun relaySource(app: OrbitApp, ref: EpisodeRef, known: CastSource?): RelaySource {
        when (known) {
            is CastSource.Stream -> return RelaySource.Network(known.stream.url, known.stream.playbackHeaders(), known.stream.isHls)
            is CastSource.Saved -> return savedSource(app, known.record)
            null -> {}
        }
        withContext(Dispatchers.IO) { app.downloads.completed(ref.key) }?.let { record ->
            runCatching { return savedSource(app, record) }
        }
        val engine = engine ?: throw CastFailure(text("Open Anime Orbit to load this episode", "افتح التطبيق لتحميل هذه الحلقة"))
        val settings = app.library.value.settings
        val servers = engine.sources(ref).filter { it.kind == "players" }
        // Only servers that hand over a video address can be cast; the embedded players cannot.
        for (server in PlaybackPolicy.ordered(servers, settings).filter { NativeServers.worthTrying(it.label, app.library.value.settings) }) {
            message = text("Trying ${server.label} ${server.quality}…", "تجربة ${server.label} ${server.quality}…")
            val confirmed = NativeServers.confirmed(server.label, app.library.value.settings)
            val stream = try { engine.resolveStream(server.token, if (confirmed) 15_000 else 12_000) }
                catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            app.library.settings { it.copy(nativeScores = NativeServers.record(it.nativeScores, server.label, stream != null)) }
            if (stream != null) return RelaySource.Network(stream.url, stream.playbackHeaders(), stream.isHls)
        }
        throw CastFailure(text("None of this episode's servers can be cast. Use screen mirroring (Smart View) instead.",
            "لا يمكن إرسال أي سيرفر لهذه الحلقة. استخدم انعكاس الشاشة (Smart View)."))
    }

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
                if (now - lastVolume > 5_000) { lastVolume = now; volume = runCatching { target.volume() }.getOrNull() ?: volume }
                if (current.state == RemoteState.PLAYING && current.durationMs > 0 && now - lastSave >= 10_000) { lastSave = now; saveProgress(current) }
                when (current.state) {
                    RemoteState.ENDED -> if (!endedHandled) { endedHandled = true; finished(current) }
                    RemoteState.STOPPED -> { saveProgress(current); fail(text("Playback stopped on the TV", "توقف التشغيل على التلفاز")) }
                    RemoteState.ERROR -> fail(current.error ?: text("The TV could not play this source", "تعذر تشغيل السيرفر على التلفاز"))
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
