package com.animeorbit.app.player

import com.animeorbit.app.data.Settings
import com.animeorbit.app.site.SiteSource

/** Small deterministic rules shared by playback, downloads and regression tests. */
object PlaybackPolicy {
    fun height(quality: String): Int = when (quality) { "4K" -> 2160; "FHD" -> 1080; "HD" -> 720; "SD" -> 480; "Auto" -> Int.MAX_VALUE; else -> 0 }

    fun ordered(sources: List<SiteSource>, settings: Settings): List<SiteSource> {
        val ceiling = height(settings.quality)
        return sources.filter { !settings.qualityCeiling || height(it.quality) <= ceiling }
            .sortedWith(compareBy<SiteSource>(
                { if ((it.version == "dub") == settings.preferDub) 0 else 1 },
                { if (settings.quality == "Auto") -height(it.quality) else if (it.quality == settings.quality) 0 else 1 },
                { if (settings.quality == "Auto") 0 else kotlin.math.abs(height(it.quality).toLong() - ceiling).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() },
                { settings.serverOrder.indexOf(it.label).let { index -> if (index < 0) 99 else index } }
            ))
    }

    fun next(episodes: List<Int>, current: Int, watched: Set<Int>, mode: String): Int? =
        if (mode == "unwatched") episodes.firstOrNull { it !in watched && it != current }
        else episodes.firstOrNull { it > current }

    fun watchedThrough(known: List<Int>, number: Int): Set<Int> =
        if (number == 0) setOf(0) else (if (known.isEmpty()) (1..number).toList() else known.filter { it <= number } + number).toSet()

    fun completed(position: Long, duration: Long, threshold: Int): Boolean =
        duration > 0 && position >= duration * threshold.coerceIn(50, 100) / 100
}
