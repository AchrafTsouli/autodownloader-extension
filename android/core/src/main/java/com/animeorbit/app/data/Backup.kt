package com.animeorbit.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.*

/**
 * Restores a backup. Accepts this app's own export, and the Anime Orbit
 * browser extension's export (`format: "anime-orbit"`, `schema: 1`), so the
 * library can move from the laptop to the phone. Extension titles are merged
 * into the current library; existing titles are kept.
 */
object Backup {
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.optString(key: String, fallback: String = ""): String = (this[key] as? JsonPrimitive)?.contentOrNull ?: fallback
    private fun JsonObject.optInt(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    fun restore(text: String, current: LibraryData): Pair<LibraryData, String> {
        require(text.length <= 10 * 1024 * 1024) { "Backup must be smaller than 10 MB" }
        val root = json.parseToJsonElement(text).jsonObject
        if (root.optString("format") == "anime-orbit") return fromExtension(root, current)
        require(root["follows"] is JsonObject && root["watched"] is JsonObject && root["settings"] is JsonObject) { "Not an Anime Orbit backup" }
        val parsed = json.decodeFromString(LibraryData.serializer(), text)
        require(parsed.follows.size <= 5000 && parsed.progress.size <= 10000) { "Backup is too large" }
        require(parsed.follows.all { (slug, item) -> slug == item.slug && slug.matches(Regex("[a-zA-Z0-9_-]{1,250}")) && item.status in STATUSES && item.rating in 0..10 }) { "Invalid anime metadata" }
        require(parsed.watched.values.all { numbers -> numbers.all { it in 0..100000 } }) { "Invalid watched episodes" }
        require(parsed.progress.values.all { it.positionMs >= 0 && it.durationMs >= 0 }) { "Invalid playback position" }
        // Downloads are device-local. Never restore another phone's file IDs or queue/automation.
        val data = parsed.copy(downloads = current.downloads, queue = emptyList(), pendingAuto = emptyList(),
            settings = parsed.settings.copy(autoDownload = false, askedNotifications = current.settings.askedNotifications,
                siteOrigin = current.settings.siteOrigin, // the address that works on this phone now
                watchedThreshold = parsed.settings.watchedThreshold.coerceIn(50, 100),
                playbackSpeed = parsed.settings.playbackSpeed.takeIf { it.isFinite() }?.coerceIn(0.25f, 3f) ?: 1f,
                downloadConnections = parsed.settings.downloadConnections.coerceIn(1, 32),
                subtitleSize = parsed.settings.subtitleSize.takeIf { it.isFinite() }?.coerceIn(0.5f, 2f) ?: 1f))
        return data to "Restored ${data.follows.size} anime and ${data.progress.size} watch positions"
    }

    private fun fromExtension(root: JsonObject, current: LibraryData): Pair<LibraryData, String> {
        require(root.optInt("schema") == 1) { "Unsupported extension backup version" }
        val list = root["list"] as? JsonArray ?: error("This extension backup has no library")
        require(list.size <= 5000) { "Backup is too large" }
        var follows = current.follows
        var watched = current.watched
        var added = 0
        for (index in 0 until list.size) {
            val item = list[index] as? JsonObject ?: continue
            val slug = Regex("/anime/([^/?#]+)").find(item.optString("url"))?.groupValues?.get(1) ?: continue
            val known = (item["knownEpisodes"] as? JsonArray)?.let { a -> a.mapNotNull { (it as? JsonPrimitive)?.intOrNull } }.orEmpty().filter { it > 0 }
            val seen = (item["watchedEpisodes"] as? JsonArray)?.let { a -> a.mapNotNull { (it as? JsonPrimitive)?.intOrNull } }.orEmpty().filter { it > 0 }
            if (slug !in follows) {
                follows = follows + (slug to FollowedAnime(
                    slug = slug,
                    title = item.optString("title", slug).take(150),
                    poster = item.optString("poster"),
                    status = item.optString("watchStatus").takeIf { it in STATUSES } ?: "Watching",
                    rating = item.optInt("rating").coerceIn(0, 10),
                    notes = item.optString("notes").take(2000),
                    favorite = (item["favorite"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    tags = (item["tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(40) }?.take(20).orEmpty(),
                    knownEpisodes = known.distinct().sorted(),
                    notify = item.optString("notificationMode") != "muted"
                ))
                added++
            }
            else follows[slug]?.let { existing ->
                // Already followed here: keep its details, learn episodes the extension has seen.
                val merged = (existing.knownEpisodes + known).distinct().sorted()
                if (merged != existing.knownEpisodes) follows = follows + (slug to existing.copy(knownEpisodes = merged))
            }
            if (seen.isNotEmpty()) watched = watched + (slug to (watched[slug].orEmpty() + seen))
        }
        return current.copy(follows = follows, watched = watched) to "Imported $added anime from the extension backup; watched episodes combined"
    }

    /**
     * The library in the browser extension's backup format (`format: "anime-orbit"`,
     * `schema: 1`), for its Settings > Restore a backup. Movies are left out because
     * the extension follows anime pages only. No settings are included, so a
     * merge there changes only the library. [origin] must match the address the
     * extension uses, or it rejects the file.
     */
    fun toExtension(data: LibraryData, origin: String, now: Long = System.currentTimeMillis()): Pair<String, Int> {
        val anime = data.follows.values.filter { !it.isMovie }.sortedBy { it.addedAt }.take(2000)
        val list = buildJsonArray {
            for (item in anime) {
                val seen = data.watched[item.slug].orEmpty().filter { it > 0 }
                val known = (item.knownEpisodes.filter { it in 1..100000 } + seen).distinct().sorted()
                val added = java.time.Instant.ofEpochMilli(item.addedAt).atZone(java.time.ZoneOffset.UTC)
                val lastWatched = data.progress.values.filter { it.slug == item.slug }.maxOfOrNull { it.updatedAt } ?: 0
                add(buildJsonObject {
                    put("url", "$origin/anime/${item.slug}")
                    put("title", item.title.take(150))
                    // Android does not store the airing season; the follow date stands in for it.
                    put("season", listOf("Winter", "Spring", "Summer", "Fall")[(added.monthValue - 1) / 3])
                    put("year", added.year)
                    putJsonArray("knownEpisodes") { known.forEach { add(it) } }
                    putJsonArray("watchedEpisodes") { seen.distinct().sorted().forEach { add(it) } }
                    put("watchStatus", item.status.takeIf { it in STATUSES } ?: "Watching")
                    put("rating", item.rating.coerceIn(0, 10))
                    put("notes", item.notes.take(2000))
                    put("favorite", item.favorite)
                    putJsonArray("tags") { item.tags.take(20).forEach { add(it.take(40)) } }
                    put("notificationMode", if (item.notify) "instant" else "muted")
                    put("poster", item.poster)
                    put("lastWatchedAt", lastWatched)
                })
            }
        }
        val root = buildJsonObject {
            put("format", "anime-orbit"); put("schema", 1); put("source", "android"); put("exportedAt", now)
            put("list", list)
        }
        return root.toString() to anime.size
    }
}
