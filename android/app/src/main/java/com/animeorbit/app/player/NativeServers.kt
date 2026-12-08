package com.animeorbit.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.animeorbit.app.data.Settings

/**
 * Which streaming servers play in the app's own player (resume, gestures,
 * progress, auto-next, downloads) rather than the provider's embedded page.
 *
 * The servers in [KNOWN] were verified by hand. Any new server is tried natively once
 * per playback and the result is remembered in [Settings.nativeScores]: a
 * server that hands over a playable .m3u8/.mp4 becomes native, one that fails
 * twice goes straight to the embedded player afterwards, so learning never
 * makes loading slower for long.
 */
object NativeServers {
    /**
     * Every WitAnime player server, read by the app itself (each tested on the
     * phone 8 Dec 2026): hgcloud and soraplay by the playlist/file their page
     * loads, MEGA and videa by HostStreams, google (Drive), mail, mp4upload,
     * yourupload and 4shared by EmbedHosts, yonaplay and videas by PlayerHubs.
     * A removed file on one of them does not count against it.
     */
    val KNOWN = setOf("hgcloud", "mega", "videa", "videas", "yonaplay", "google", "yourupload", "mail", "mp4upload", "soraplay", "4shared")

    /** Servers the app knows it cannot play itself. (MEGA and videa are read by HostStreams since 8 Dec 2026.) */
    val NEVER = emptySet<String>()

    private fun key(label: String) = label.trim().lowercase()

    fun confirmed(label: String, settings: Settings): Boolean =
        key(label) in KNOWN || (settings.nativeScores[key(label)] ?: 0) > 0

    fun worthTrying(label: String, settings: Settings): Boolean =
        key(label) !in NEVER && (confirmed(label, settings) || (settings.nativeScores[key(label)] ?: 0) > -2)

    /** "native", "web", "failed-once" or "untested", for the sources list. */
    fun status(label: String, settings: Settings): String = when {
        confirmed(label, settings) -> "native"
        !worthTrying(label, settings) -> "web"
        (settings.nativeScores[key(label)] ?: 0) < 0 -> "failed-once"
        else -> "untested"
    }

    /**
     * Success makes a server native. A failure of a native server only puts it
     * back to untested (it may just be down today); a failure of an untested one
     * counts down to -2, after which it is no longer tried.
     */
    fun record(scores: Map<String, Int>, label: String, worked: Boolean): Map<String, Int> {
        val k = key(label)
        if (k in KNOWN || k in NEVER) return scores
        val old = scores[k] ?: 0
        val next = if (worked) 1 else if (old > 0) 0 else (old - 1).coerceAtLeast(-2)
        return if (next == old) scores else scores + (k to next)
    }
}

/**
 * Pauses playback after a while, across episodes (it lives outside any one
 * player). [endOfEpisode] stops at the end of the current native episode
 * instead of a clock time.
 */
object SleepTimer {
    var endsAt by androidx.compose.runtime.mutableStateOf<Long?>(null)
        private set
    var endOfEpisode by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** Incremented when the timer fires; native players pause when it changes. */
    var fired by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    val active get() = endsAt != null || endOfEpisode

    fun set(minutes: Int) { endOfEpisode = false; endsAt = System.currentTimeMillis() + minutes * 60_000L }
    fun setEndOfEpisode() { endsAt = null; endOfEpisode = true }
    fun clear() { endsAt = null; endOfEpisode = false }
    fun fire() { clear(); fired++ }

    /** Minutes left, rounded up, or null. */
    fun minutesLeft(now: Long = System.currentTimeMillis()): Int? = endsAt?.let { ((it - now + 59_999) / 60_000).toInt().coerceAtLeast(0) }
}
