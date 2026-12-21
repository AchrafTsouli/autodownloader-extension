package com.animeorbit.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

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
