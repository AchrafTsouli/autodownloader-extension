package com.animeorbit.app.data

import kotlinx.serialization.json.Json
import org.json.JSONObject

/**
 * Restores a backup. Accepts this app's own export, and the Anime Orbit
 * browser extension's export (`format: "anime-orbit"`, `schema: 1`), so the
 * library can move from the laptop to the phone. Extension titles are merged
 * into the current library; existing titles are kept.
 */
object Backup {
    private val json = Json { ignoreUnknownKeys = true }

    fun restore(text: String, current: LibraryData): Pair<LibraryData, String> {
        val root = JSONObject(text)
        if (root.optString("format") == "anime-orbit") return fromExtension(root, current)
        val data = json.decodeFromString(LibraryData.serializer(), text)
        return data to "Restored ${data.follows.size} anime and ${data.progress.size} watch positions"
    }

    private fun fromExtension(root: JSONObject, current: LibraryData): Pair<LibraryData, String> {
        val list = root.optJSONArray("list") ?: error("This extension backup has no library")
        var follows = current.follows
        var watched = current.watched
        var added = 0
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val slug = Regex("/anime/([^/?#]+)").find(item.optString("url"))?.groupValues?.get(1) ?: continue
            val known = item.optJSONArray("knownEpisodes")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty().filter { it > 0 }
            val seen = item.optJSONArray("watchedEpisodes")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty().filter { it > 0 }
            if (slug !in follows) {
                follows = follows + (slug to FollowedAnime(
                    slug = slug,
                    title = item.optString("title", slug).take(150),
                    poster = item.optString("poster"),
                    status = item.optString("watchStatus").takeIf { it in STATUSES } ?: "Watching",
                    rating = item.optInt("rating").coerceIn(0, 10),
                    notes = item.optString("notes").take(2000),
                    knownEpisodes = known.distinct().sorted(),
                    notify = item.optString("notificationMode") != "muted"
                ))
                added++
            }
            if (seen.isNotEmpty()) watched = watched + (slug to (watched[slug].orEmpty() + seen))
        }
        return current.copy(follows = follows, watched = watched) to "Imported $added anime from the extension backup"
    }
}
