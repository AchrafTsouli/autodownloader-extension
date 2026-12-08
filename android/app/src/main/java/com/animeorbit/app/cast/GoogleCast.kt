package com.animeorbit.app.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.HlsVideoSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google Cast with Google's own receiver app (no receiver of our own). The
 * framework's notification and media session are off: CastService shows one
 * set of controls for Cast and DLNA alike.
 */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build())
        .setStopReceiverApplicationWhenEndingSession(true)
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

object GoogleCast {
    private const val TAG = "OrbitCast"

    val selector: MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
        .build()

    /** Null when Google Play services cannot cast on this phone. Main thread. */
    suspend fun context(context: Context): CastContext? = withContext(Dispatchers.Main) {
        runCatching {
            suspendCancellableCoroutine { continuation ->
                CastContext.getSharedInstance(context.applicationContext, Executors.newSingleThreadExecutor())
                    .addOnSuccessListener { continuation.resume(it) }
                    .addOnFailureListener { continuation.resumeWithException(it) }
            }
        }.onFailure { Log.w(TAG, "Google Cast unavailable", it) }.getOrNull()
    }

    /**
     * Lists Cast devices while [onChange] is wanted; returns a function that
     * stops looking. Main thread.
     */
    fun watch(context: Context, onChange: (List<CastDevice>) -> Unit): () -> Unit {
        val router = MediaRouter.getInstance(context.applicationContext)
        fun publish() = onChange(router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }.map { route ->
            CastDevice("cast:${route.id}", route.name, route.description?.toString() ?: "Google Cast", CastKind.GOOGLE_CAST) { connect(context, route.id) }
        })
        val callback = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = publish()
            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = publish()
            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = publish()
        }
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        hold(router)
        publish()
        return {
            router.removeCallback(callback)
            // Not at once: picking a TV closes the sheet just before connect() takes
            // its own hold, and a gap with no discovery makes Android drop the route.
            main.postDelayed({ release(router) }, 5_000)
        }
    }

    // ---- Keeping Cast routes alive -------------------------------------------
    // Android drops a Cast route ("no longer selectable") and ends its session as
    // soon as no one asks for Cast discovery. The sheet asks while open; holds
    // keep asking while connecting and casting. Main thread only.

    private val main = Handler(Looper.getMainLooper())
    private var holds = 0
    private val keeper = object : MediaRouter.Callback() {}

    private fun hold(router: MediaRouter) {
        if (holds++ == 0) router.addCallback(selector, keeper, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
    }

    private fun release(router: MediaRouter) {
        if (holds > 0 && --holds == 0) router.removeCallback(keeper)
    }

    /** Selects the route and waits until its Cast session is up. */
    private suspend fun connect(context: Context, routeId: String): CastTarget = withContext(Dispatchers.Main) {
        val router = MediaRouter.getInstance(context.applicationContext)
        // Held for the whole cast session; released by disconnect() or on failure.
        hold(router)
        var released = false
        val release = { if (!released) { released = true; release(router) } }
        val cast = context(context) ?: run { release(); throw IllegalStateException("Google Cast is not available on this phone") }
        val route = router.routes.firstOrNull { it.id == routeId } ?: run { release(); throw IllegalStateException("The TV is no longer available") }
        cast.sessionManager.currentCastSession?.takeIf { it.isConnected && it.castDevice?.deviceId?.let { id -> routeId.contains(id) } == true }
            ?.let { return@withContext GoogleCastTarget(cast, it, route.name, release) }
        val session = try { withTimeoutOrNull(30_000) {
            suspendCancellableCoroutine<CastSession> { continuation ->
                val listener = object : SessionManagerListener<CastSession> {
                    override fun onSessionStarted(session: CastSession, sessionId: String) {
                        cast.sessionManager.removeSessionManagerListener(this, CastSession::class.java)
                        if (continuation.isActive) continuation.resume(session)
                    }
                    override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = onSessionStarted(session, "")
                    override fun onSessionStartFailed(session: CastSession, error: Int) {
                        cast.sessionManager.removeSessionManagerListener(this, CastSession::class.java)
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("The TV refused the connection ($error)"))
                    }
                    override fun onSessionStarting(session: CastSession) {}
                    override fun onSessionEnding(session: CastSession) {}
                    override fun onSessionEnded(session: CastSession, error: Int) {
                        cast.sessionManager.removeSessionManagerListener(this, CastSession::class.java)
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("The TV closed the connection ($error)"))
                    }
                    override fun onSessionResuming(session: CastSession, sessionId: String) {}
                    override fun onSessionResumeFailed(session: CastSession, error: Int) {}
                    override fun onSessionSuspended(session: CastSession, reason: Int) {}
                }
                cast.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
                continuation.invokeOnCancellation { cast.sessionManager.removeSessionManagerListener(listener, CastSession::class.java) }
                router.selectRoute(route)
            }
        } } catch (error: Exception) { release(); throw error }
        // A timeout must not pass for a cancellation: callers would show "Connecting…" forever.
        if (session == null) { release(); throw IllegalStateException("The TV did not answer. Check that it is on and on the same Wi-Fi.") }
        GoogleCastTarget(cast, session, route.name, release)
    }
}

/** One connected Cast device. Every call runs on the main thread, as the framework requires. */
class GoogleCastTarget(
    private val cast: CastContext,
    private val session: CastSession,
    override val name: String,
    private val releaseRoutes: () -> Unit
) : CastTarget {
    override val kind = CastKind.GOOGLE_CAST
    private var loadedDuration = 0L
    private var started = false

    private val client get() = session.remoteMediaClient ?: throw IllegalStateException("Lost the connection to the TV")

    override suspend fun load(item: CastItem, startMs: Long) = withContext(Dispatchers.Main) {
        val media = item.media
        val url = media.hlsUrl ?: media.fileUrl ?: throw IllegalStateException("Nothing to cast")
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_TV_SHOW).apply {
            putString(MediaMetadata.KEY_TITLE, item.title)
            putString(MediaMetadata.KEY_SUBTITLE, item.subtitle)
            if (item.poster.startsWith("http")) addImage(WebImage(Uri.parse(item.poster)))
        }
        val info = MediaInfo.Builder(url).setContentUrl(url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(if (media.hlsUrl != null) Mime.HLS else media.fileMime ?: "video/mp4")
            .setMetadata(metadata)
            .apply {
                if (media.durationMs > 0) setStreamDuration(media.durationMs)
                if (media.hlsUrl != null) {
                    if (media.fmp4) { setHlsSegmentFormat(HlsSegmentFormat.FMP4); setHlsVideoSegmentFormat(HlsVideoSegmentFormat.FMP4) }
                    else { setHlsSegmentFormat(HlsSegmentFormat.TS); setHlsVideoSegmentFormat(HlsVideoSegmentFormat.MPEG2_TS) }
                }
            }.build()
        loadedDuration = media.durationMs
        started = false
        val result = suspendCancellableCoroutine { continuation ->
            client.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).setCurrentTime(startMs.coerceAtLeast(0)).build())
                .setResultCallback { continuation.resume(it) }
        }
        if (!result.status.isSuccess) throw IllegalStateException("The TV could not open the video (${result.status.statusCode})")
    }

    override suspend fun play() = withContext(Dispatchers.Main) { client.play(); Unit }
    override suspend fun pause() = withContext(Dispatchers.Main) { client.pause(); Unit }
    override suspend fun seek(positionMs: Long) = withContext(Dispatchers.Main) {
        client.seek(MediaSeekOptions.Builder().setPosition(positionMs.coerceAtLeast(0)).build()); Unit
    }
    override suspend fun stop() = withContext(Dispatchers.Main) { runCatching { client.stop() }; Unit }

    override suspend fun status(): RemoteStatus = withContext(Dispatchers.Main) {
        if (!session.isConnected) return@withContext RemoteStatus(RemoteState.STOPPED, 0, loadedDuration, "Disconnected from the TV")
        val remote = client
        val status = remote.mediaStatus
        val duration = remote.streamDuration.takeIf { it > 0 } ?: loadedDuration
        val position = remote.approximateStreamPosition
        val state = when (status?.playerState) {
            MediaStatus.PLAYER_STATE_PLAYING -> RemoteState.PLAYING.also { started = true }
            MediaStatus.PLAYER_STATE_PAUSED -> RemoteState.PAUSED.also { started = true }
            MediaStatus.PLAYER_STATE_BUFFERING -> RemoteState.BUFFERING
            MediaStatus.PLAYER_STATE_LOADING, null -> RemoteState.LOADING
            else -> when (status.idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> RemoteState.ENDED
                MediaStatus.IDLE_REASON_ERROR -> RemoteState.ERROR
                MediaStatus.IDLE_REASON_NONE -> if (started) RemoteState.STOPPED else RemoteState.LOADING
                else -> RemoteState.STOPPED
            }
        }
        RemoteStatus(state, if (state == RemoteState.ENDED) duration else position, duration,
            if (state == RemoteState.ERROR) "The TV could not play this source" else null)
    }

    override suspend fun volume(): Int? = withContext(Dispatchers.Main) { runCatching { (session.volume * 100).toInt() }.getOrNull() }
    override suspend fun setVolume(percent: Int) = withContext(Dispatchers.Main) { runCatching { session.volume = percent.coerceIn(0, 100) / 100.0 }; Unit }

    override suspend fun disconnect() = withContext(Dispatchers.Main) {
        cast.sessionManager.endCurrentSession(true)
        releaseRoutes()
    }
}
