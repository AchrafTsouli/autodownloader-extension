package com.animeorbit.app.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.animeorbit.app.MainActivity
import com.animeorbit.app.R
import com.animeorbit.app.ui.tr
import com.animeorbit.app.OrbitApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Runs while casting. It keeps the app alive with the screen off (the TV
 * reads the video through the phone), and gives the cast session lock-screen
 * and notification controls; the phone's volume keys change the TV's volume.
 */
class CastService : Service() {
    companion object {
        private const val CHANNEL = "casting"
        private const val NOTIFICATION = 7301
        private const val ACTION_TOGGLE = "com.animeorbit.cast.TOGGLE"
        private const val ACTION_BACK = "com.animeorbit.cast.BACK"
        private const val ACTION_FORWARD = "com.animeorbit.cast.FORWARD"
        private const val ACTION_NEXT = "com.animeorbit.cast.NEXT"
        private const val ACTION_STOP = "com.animeorbit.cast.STOP"
        const val EXTRA_OPEN_CAST = "open-cast"

        @Volatile private var instance: CastService? = null

        fun start(context: Context) {
            context.startForegroundService(Intent(context, CastService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CastService::class.java))
        }

        fun refresh() { instance?.update() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var poster: String? = null
    private var art: Bitmap? = null
    private var volumeProvider: VolumeProvider? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Casting", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "orbit-cast").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Casting.play()
                override fun onPause() = Casting.pause()
                override fun onSeekTo(position: Long) = Casting.seekTo(position)
                override fun onFastForward() = Casting.seekBy(10_000)
                override fun onRewind() = Casting.seekBy(-10_000)
                override fun onSkipToNext() = Casting.playNext()
                override fun onStop() = Casting.stop()
            })
            setSessionActivity(openApp())
            isActive = true
        }
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        // The relay must keep serving with the screen off.
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AnimeOrbit:cast").apply { acquire(6 * 60 * 60 * 1000L) }
        @Suppress("DEPRECATION")
        wifiLock = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AnimeOrbit:cast").apply { setReferenceCounted(false); acquire() }
        update()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Casting.togglePause()
            ACTION_BACK -> Casting.seekBy(-10_000)
            ACTION_FORWARD -> Casting.seekBy(10_000)
            ACTION_NEXT -> Casting.playNext()
            ACTION_STOP -> Casting.stop()
        }
        if (!Casting.active) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        session.isActive = false
        session.release()
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        super.onDestroy()
    }

    private fun app() = application as OrbitApp
    private fun text(en: String, ar: String) = tr(app(), en, ar)

    private fun update() {
        val episode = Casting.episode ?: return
        if (episode.poster != poster) {
            poster = episode.poster
            art = null
            if (episode.poster.isNotEmpty()) scope.launch {
                val result = SingletonImageLoader.get(this@CastService)
                    .execute(ImageRequest.Builder(this@CastService).data(episode.poster).allowHardware(false).build())
                art = (result as? SuccessResult)?.image?.toBitmap()
                update()
            }
        }
        val status = Casting.status
        val duration = status?.durationMs ?: 0
        // Metadata only when it changes; the position goes in the playback state below.
        val described = listOf(episode.title, subtitle(), duration, art).toString()
        if (described != lastMetadata) {
            lastMetadata = described
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, episode.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                .build())
        }
        val state = when (status?.state) {
            RemoteState.PLAYING -> PlaybackState.STATE_PLAYING
            RemoteState.PAUSED -> PlaybackState.STATE_PAUSED
            RemoteState.LOADING, RemoteState.BUFFERING, null -> PlaybackState.STATE_BUFFERING
            RemoteState.ERROR -> PlaybackState.STATE_ERROR
            else -> PlaybackState.STATE_STOPPED
        }
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_STOP
        if (Casting.next != null) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        session.setPlaybackState(PlaybackState.Builder()
            .setState(state, status?.positionMs ?: 0, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
            .setActions(actions)
            .build())
        // Volume keys go to the TV.
        Casting.volume?.let { level ->
            val provider = volumeProvider
            if (provider == null) {
                volumeProvider = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, level) {
                    override fun onSetVolumeTo(volume: Int) { Casting.setVolume(volume); currentVolume = volume }
                    override fun onAdjustVolume(direction: Int) {
                        val target = ((Casting.volume ?: currentVolume) + direction * 3).coerceIn(0, 100)
                        Casting.setVolume(target); currentVolume = target
                    }
                }.also(session::setPlaybackToRemote)
            } else if (provider.currentVolume != level) provider.currentVolume = level
        }
        // The notification only changes when what it shows does (not every second).
        val shown = listOf(episode.title, subtitle(), status?.state == RemoteState.PLAYING, Casting.next, art != null).toString()
        if (shown != lastShown) { lastShown = shown; getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification()) }
    }

    private var lastShown = ""
    private var lastMetadata = ""

    private fun subtitle(): String {
        val episode = Casting.episode
        val number = episode?.ref?.number?.let { "E$it · " }.orEmpty()
        val countdown = Casting.countdown?.let { text(" · next in ${it}s", " · التالية بعد ${it} ث") }.orEmpty()
        return number + (if (Casting.problem) Casting.message.orEmpty() else text("On ${Casting.deviceName}", "على ${Casting.deviceName}")) + countdown
    }

    private fun notification(): Notification {
        val episode = Casting.episode
        val playing = Casting.status?.state == RemoteState.PLAYING
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(episode?.title ?: text("Casting", "إرسال إلى التلفاز"))
            .setContentText(subtitle())
            .setContentIntent(openApp())
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_rew, text("Back 10 s", "رجوع 10 ث"), ACTION_BACK))
            .addAction(if (playing) action(android.R.drawable.ic_media_pause, text("Pause", "إيقاف مؤقت"), ACTION_TOGGLE)
                else action(android.R.drawable.ic_media_play, text("Play", "تشغيل"), ACTION_TOGGLE))
            .addAction(action(android.R.drawable.ic_media_ff, text("Forward 10 s", "تقديم 10 ث"), ACTION_FORWARD))
            .addAction(if (Casting.next != null) action(android.R.drawable.ic_media_next, text("Next episode", "الحلقة التالية"), ACTION_NEXT)
                else action(android.R.drawable.ic_menu_close_clear_cancel, text("Stop casting", "إيقاف الإرسال"), ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        art?.let(builder::setLargeIcon)
        return builder.build()
    }

    private fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(
        android.graphics.drawable.Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, name.hashCode(), Intent(this, CastService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN_CAST, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
