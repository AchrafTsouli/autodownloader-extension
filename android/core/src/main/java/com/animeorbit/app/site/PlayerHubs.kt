package com.animeorbit.app.site

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Servers whose WitAnime player is itself a small API in front of other
 * hosts (tested 8 Dec 2026):
 *
 * - yonaplay (`*.yonaplay.net/embed/<code>/`): opens a session, lists its own
 *   servers by quality, and hands each one's player address AES-GCM
 *   encrypted (key = SHA-256 of the session's page key). The address is then
 *   read like any WitAnime server (dotplay, MEGA, ...).
 * - dotplay (`dotplay.net/embed/<code>`): `/api.php?code=` returns the MP4
 *   address, base64 encoded with `|<time>` after it.
 * - videas (`app.videas.fr/embed/<id>/`, WitAnime's "videas"): the page's
 *   config holds a signed "opening"; the embed API turns it into a playback
 *   token, and `/playback/info/` into the HLS playlist. The page's own player
 *   waits for a tap, so the hidden frame never shows the playlist.
 */
object PlayerHubs {
    private val YONA = Regex("""^https?://([a-z0-9-]+\.)*yonaplay\.net/embed/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val DOT = Regex("""^https?://(?:www\.)?dotplay\.net/embed/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val VIDEAS = Regex("""^https?://(?:app\.)?videas\.fr/embed/([A-Za-z0-9-]+)""", RegexOption.IGNORE_CASE)
    private val JSON = "application/json".toMediaType()

    fun handles(url: String) = YONA.containsMatchIn(url) || DOT.containsMatchIn(url) || VIDEAS.containsMatchIn(url)

    fun resolve(url: String, userAgent: String, maxHeight: Int): CapturedStream? = when {
        DOT.containsMatchIn(url) -> Dotplay.resolve(url, userAgent)
        YONA.containsMatchIn(url) -> Yonaplay.resolve(url, userAgent, maxHeight)
        VIDEAS.containsMatchIn(url) -> Videas.resolve(url, userAgent)
        else -> null
    }

    /** Shared connection pool so hub API calls reuse warm TLS sockets instead of handshaking each time. */
    private val baseClient = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** A client that keeps the cookies a player page sets, for that page's API calls only. */
    private fun session(): OkHttpClient {
        val jar = object : CookieJar {
            private val cookies = mutableListOf<Cookie>()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                synchronized(this.cookies) { this.cookies.removeAll { old -> cookies.any { it.name == old.name && it.domain == old.domain } }; this.cookies += cookies }
            }
            override fun loadForRequest(url: HttpUrl) = synchronized(cookies) { cookies.filter { it.matches(url) } }
        }
        return baseClient.newBuilder().cookieJar(jar).build()
    }

    private fun OkHttpClient.text(request: Request): String = newCall(request).execute().use { response ->
        if (response.code == 404 || response.code == 410) throw HostGone("${request.url.host}: file removed (HTTP ${response.code})")
        if (!response.isSuccessful) throw IOException("${request.url.host}: HTTP ${response.code}")
        response.body.string()
    }

    object Dotplay {
        /** [referer]: the page that opened this player (yonaplay sends its own address, as its frame does). */
        fun resolve(embed: String, userAgent: String, referer: String = Site.ORIGIN + "/"): CapturedStream? {
            val code = DOT.find(embed)?.groupValues?.get(1) ?: return null
            val origin = embed.substringBefore("/embed/")
            val http = session()
            // The player page only opens for yonaplay's referrer; its API answers anyway, so the page is only for cookies.
            runCatching { http.text(Request.Builder().url(embed).header("User-Agent", userAgent).header("Referer", referer).build()) }
            val json = JSONObject(http.text(Request.Builder().url("$origin/api.php?code=$code").header("User-Agent", userAgent)
                .header("Referer", embed).header("Accept", "application/json").build()))
            if (!json.optBoolean("success")) throw HostGone("dotplay: content not available")
            val url = decode(json.optString("video_url")) ?: return null
            return CapturedStream(url, mapOf("Referer" to embed), embed, progressive = !url.contains(".m3u8", true))
        }

        /** base64("<address>|<time>") into the address. */
        fun decode(value: String): String? = runCatching {
            String(java.util.Base64.getDecoder().decode(value.replace("\\/", "/")), Charsets.UTF_8).substringBefore('|')
        }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    object Videas {
        private val CONFIG = Regex("""<script[^>]+id=["']videas-embed-config["'][^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

        fun resolve(embed: String, userAgent: String): CapturedStream? {
            val origin = embed.substringBefore("/embed/")
            val http = session()
            val page = http.text(Request.Builder().url(embed).header("User-Agent", userAgent).header("Referer", Site.ORIGIN + "/").build())
            val config = config(page) ?: return null
            val id = config.optString("embedId").ifEmpty { VIDEAS.find(embed)?.groupValues?.get(1).orEmpty() }
            val apiBase = config.optString("apiBaseUrl", "/api/visitor/embed").trimEnd('/')
            val info = JSONObject(http.text(Request.Builder().url("$origin$apiBase/$id/").header("User-Agent", userAgent)
                .header("Referer", embed).header("Accept", "application/json")
                .apply { config.optString("opening").takeIf(String::isNotEmpty)?.let { header("X-Embed-Opening", it) } }.build()))
            val token = info.optString("playback_token").ifEmpty { throw IOException("videas: no playback token") }
            val asset = info.optJSONArray("items")?.optJSONObject(0)?.optJSONObject("asset")?.optString("uid")?.takeIf(String::isNotEmpty) ?: id
            val body = JSONObject().put("asset_id", asset).put("playback_token", token)
            info.optString("session_id").takeIf(String::isNotEmpty)?.let { body.put("session_id", it) }
            val playback = JSONObject(http.text(Request.Builder().url("$origin/api/visitor/playback/info/").header("User-Agent", userAgent)
                .header("Referer", embed).header("Origin", origin).header("Accept", "application/json")
                .post(body.toString().toRequestBody(JSON)).build()))
            if (playback.optBoolean("blocked")) throw HostGone("videas: video blocked")
            val path = playback.optJSONObject("hls_url")?.optString("url")?.takeIf(String::isNotEmpty) ?: return null
            val url = if (path.startsWith("http")) path else origin + path
            return CapturedStream(url, mapOf("Referer" to "$origin/", "Origin" to origin), embed, progressive = false)
        }

        fun config(page: String): JSONObject? = CONFIG.find(page)?.groupValues?.get(1)?.let { runCatching { JSONObject(it.trim()) }.getOrNull() }
    }

    object Yonaplay {
        private val QUALITY = mapOf("4k" to 2160, "uhd" to 2160, "fhd" to 1080, "hd" to 720, "sd" to 480)
        private val API = Regex("""_E\s*=\s*\{\s*a\s*:\s*"([^"]+)"""")

        fun resolve(embed: String, userAgent: String, maxHeight: Int): CapturedStream? {
            val origin = embed.substringBefore("/embed/")
            val http = session()
            val page = http.text(Request.Builder().url(embed).header("User-Agent", userAgent).header("Referer", Site.ORIGIN + "/").build())
            val api = origin + (API.find(page)?.groupValues?.get(1) ?: "/api")
            fun post(path: String, body: JSONObject) = JSONObject(http.text(Request.Builder().url(api + path)
                .header("User-Agent", userAgent).header("Referer", embed).header("Origin", origin)
                .header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json")
                .post(body.toString().toRequestBody(JSON)).build()))
            val session = post("/init-session.php", JSONObject())
            if (!session.optBoolean("success")) throw IOException("yonaplay: ${session.optString("error", "no session")}")
            val code = session.getString("c")
            val key = session.getString("k")
            val sources = post("/sources.php", JSONObject().put("code", code))
            if (!sources.optBoolean("success")) throw HostGone("yonaplay: ${sources.optString("error", "unavailable")}")
            var lastError: Exception? = null
            for (token in order(sources.optJSONObject("qualities") ?: JSONObject(), maxHeight)) {
                try {
                    val answer = post("/api.php", JSONObject().put("code", code).put("token", token).put("key", key))
                    if (!answer.optBoolean("success")) continue
                    val player = decrypt(answer.getString("d"), key)
                    if (!player.startsWith("http")) continue
                    CoreLog.d("yonaplay server -> ${player.substringBefore('#').take(120)}")
                    (if (DOT.containsMatchIn(player)) Dotplay.resolve(player, userAgent, "$origin/") else HostStreams.resolve(player, userAgent, maxHeight))?.let { return it }
                } catch (e: IOException) { lastError = e }
            }
            lastError?.let { throw it }
            return null
        }

        /** Server tokens, best quality within [maxHeight] first (fast Mega ahead of slow archive.org Dotplay). */
        fun order(qualities: JSONObject, maxHeight: Int): List<String> {
            val groups = qualities.keys().asSequence().map { key -> key to (QUALITY[key.lowercase()] ?: 0) }.toList()
            val fitting = groups.filter { it.second in 1..maxHeight }.sortedByDescending { it.second }
            val rest = groups.filter { it !in fitting }.sortedBy { it.second }
            return (fitting + rest).flatMap { (key, _) ->
                val servers = qualities.optJSONObject(key)?.optJSONArray("servers") ?: return@flatMap emptyList()
                (0 until servers.length()).mapNotNull { index ->
                    val item = servers.optJSONObject(index) ?: return@mapNotNull null
                    val token = item.optString("token").takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    val name = item.optString("name").lowercase()
                    val rank = when {
                        "mega" in name -> 0
                        "dotplay" in name -> 2
                        else -> 1
                    }
                    Triple(rank, index, token)
                }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
            }
        }

        /** base64(iv[12] + tag[16] + ciphertext), AES-256-GCM with SHA-256(key). */
        fun decrypt(data: String, key: String): String {
            val raw = java.util.Base64.getMimeDecoder().decode(data)
            return decrypt(raw, key)
        }

        fun decrypt(raw: ByteArray, key: String): String {
            val iv = raw.copyOfRange(0, 12)
            val tag = raw.copyOfRange(12, 28)
            val body = raw.copyOfRange(28, raw.size) + tag
            val secret = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(key.toByteArray()), "AES")
            return Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv))
                String(doFinal(body), Charsets.UTF_8)
            }
        }
    }
}
