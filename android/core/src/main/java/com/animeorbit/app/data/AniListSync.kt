package com.animeorbit.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Optional AniList GraphQL sync + standard MyAnimeList XML export.
 * Uses a user-provided AniList personal access token (stored only on this device).
 */
object AniListSync {
    private const val ENDPOINT = "https://graphql.anilist.co"
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val mediaIdCache = ConcurrentHashMap<String, Int>()

    /** Returns the authenticated AniList username, or throws on invalid/expired token. */
    fun verifyToken(token: String): String {
        val clean = token.trim()
        require(clean.isNotEmpty()) { "Token is empty" }
        val res = post(clean, "query { Viewer { id name } }", JSONObject())
        return res.optJSONObject("data")?.optJSONObject("Viewer")?.optString("name")?.takeIf { it.isNotBlank() }
            ?: error(res.optJSONArray("errors")?.optJSONObject(0)?.optString("message") ?: "Invalid AniList token")
    }

    /** Syncs one anime's episode progress, status, and optional 1..10 rating to AniList. */
    fun syncEntry(token: String, title: String, progress: Int?, status: String?, rating: Int? = null): Boolean {
        val clean = token.trim()
        if (clean.isEmpty() || title.isBlank()) return false
        val mediaId = findMediaId(clean, title) ?: return false
        val vars = JSONObject().put("mediaId", mediaId)
        progress?.takeIf { it >= 0 }?.let { vars.put("progress", it) }
        status?.let { mapStatus(it) }?.let { vars.put("status", it) }
        rating?.takeIf { it in 1..10 }?.let { vars.put("scoreRaw", it * 10) }
        val query = """
            mutation(${'$'}mediaId: Int, ${'$'}progress: Int, ${'$'}status: MediaListStatus, ${'$'}scoreRaw: Int) {
              SaveMediaListEntry(mediaId: ${'$'}mediaId, progress: ${'$'}progress, status: ${'$'}status, scoreRaw: ${'$'}scoreRaw) {
                id progress status
              }
            }
        """.trimIndent()
        val res = post(clean, query, vars)
        return res.optJSONObject("data")?.optJSONObject("SaveMediaListEntry") != null
    }

    /** Pushes the entire followed library to AniList; returns (synced, failed). */
    fun syncLibrary(token: String, library: LibraryData): Pair<Int, Int> {
        var ok = 0
        var fail = 0
        for (follow in library.follows.values) {
            val watchedCount = library.watched[follow.slug]?.size ?: 0
            val success = runCatching {
                syncEntry(token, follow.title, watchedCount, follow.status, follow.rating.takeIf { it in 1..10 })
            }.getOrDefault(false)
            if (success) ok++ else fail++
        }
        return ok to fail
    }

    internal fun mapStatus(status: String): String = when (status) {
        "Watching" -> "CURRENT"
        "Completed" -> "COMPLETED"
        "Planning" -> "PLANNING"
        "On hold" -> "PAUSED"
        "Dropped" -> "DROPPED"
        "Rewatching" -> "REPEATING"
        else -> "CURRENT"
    }

    /** Exports the user's library as a MyAnimeList-compatible XML import file. */
    fun exportMalXml(library: LibraryData): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("<myanimelist>")
        appendLine("  <myinfo>")
        appendLine("    <user_export_type>1</user_export_type>")
        appendLine("    <user_total_anime>${library.follows.size}</user_total_anime>")
        appendLine("  </myinfo>")
        for (f in library.follows.values.sortedBy { it.title.lowercase() }) {
            val watched = library.watched[f.slug]?.size ?: 0
            val malStatus = when (f.status) {
                "Watching" -> "Watching"
                "Completed" -> "Completed"
                "On hold" -> "On-Hold"
                "Dropped" -> "Dropped"
                "Planning" -> "Plan to Watch"
                "Rewatching" -> "Watching"
                else -> "Watching"
            }
            appendLine("  <anime>")
            appendLine("    <series_title><![CDATA[${f.title.replace("]]>", "]]]]><![CDATA[>")}]]></series_title>")
            appendLine("    <series_type>${if (f.isMovie) "Movie" else "TV"}</series_type>")
            appendLine("    <series_episodes>${f.knownEpisodes.size}</series_episodes>")
            appendLine("    <my_watched_episodes>$watched</my_watched_episodes>")
            appendLine("    <my_score>${f.rating.coerceIn(0, 10)}</my_score>")
            appendLine("    <my_status>$malStatus</my_status>")
            appendLine("    <my_comments><![CDATA[${f.notes.replace("]]>", "]]]]><![CDATA[>")}]]></my_comments>")
            appendLine("    <my_tags><![CDATA[${f.tags.joinToString(", ").replace("]]>", "]]]]><![CDATA[>")}]]></my_tags>")
            appendLine("    <update_on_import>1</update_on_import>")
            appendLine("  </anime>")
        }
        appendLine("</myanimelist>")
    }

    private fun findMediaId(token: String, title: String): Int? {
        val key = title.trim().lowercase()
        mediaIdCache[key]?.let { return it }
        val query = """
            query(${'$'}search: String) {
              Media(search: ${'$'}search, type: ANIME) { id }
            }
        """.trimIndent()
        val res = post(token, query, JSONObject().put("search", title.trim()))
        val id = res.optJSONObject("data")?.optJSONObject("Media")?.optInt("id", 0)?.takeIf { it > 0 } ?: return null
        if (mediaIdCache.size > 300) mediaIdCache.clear()
        mediaIdCache[key] = id
        return id
    }

    private fun post(token: String, query: String, variables: JSONObject): JSONObject {
        val payload = JSONObject().put("query", query).put("variables", variables).toString()
        val req = Request.Builder()
            .url(ENDPOINT)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_TYPE))
            .build()
        return client.newCall(req).execute().use { resp ->
            JSONObject(resp.body.string().ifBlank { "{}" })
        }
    }
}
