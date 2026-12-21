package com.animeorbit.app.site

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Servers whose players never hand the page a plain video address, read by
 * the app itself from the player's own address (tested 8 Dec 2026: every
 * WitAnime episode offers mega and videa, while hgcloud is often missing).
 *
 * - videa: the player asks videa.hu/player/xml for an RC4-scrambled list of
 *   MP4 files; the app does the same and picks one.
 * - MEGA: the file is AES-CTR encrypted, the key is in the embed address
 *   after `#`. The app gives it a `mega://` address that each app's player
 *   (Android: HostDataSources, desktop: its stream proxy) downloads and
 *   decrypts, so it is treated like any MP4.
 */
object HostStreams {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val VIDEA = Regex("""^https?://(?:www\.)?videa\.hu/player\b""", RegexOption.IGNORE_CASE)
    private val MEGA_EMBED = Regex("""^https?://(?:www\.)?mega\.(?:nz|io|co\.nz)/(?:embed|file)/?([A-Za-z0-9_-]{8})[#!]+([A-Za-z0-9_-]{43})""", RegexOption.IGNORE_CASE)
    private val MEGA_OLD = Regex("""^https?://(?:www\.)?mega\.(?:nz|io|co\.nz)/(?:embed)?#!([A-Za-z0-9_-]{8})!([A-Za-z0-9_-]{43})""", RegexOption.IGNORE_CASE)

    /** A player page this class can read. */
    fun handles(frameUrl: String): Boolean = VIDEA.containsMatchIn(frameUrl) || megaParts(frameUrl) != null || EmbedHosts.handles(frameUrl)
    fun isVideaPlayer(url: String) = VIDEA.containsMatchIn(url)
    fun isMegaFrame(url: String) = Regex("""^https?://(?:www\.)?mega\.(?:nz|io|co\.nz)/""", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /** The video behind a player page, or null when it cannot be read. [maxHeight] caps videa's quality. */
    fun resolve(frameUrl: String, userAgent: String, maxHeight: Int = 1080): CapturedStream? = when {
        VIDEA.containsMatchIn(frameUrl) -> Videa.resolve(frameUrl, userAgent, maxHeight)?.let { CapturedStream(it, mapOf("Referer" to "https://videa.hu/"), frameUrl, progressive = true) }
        // Asks MEGA for the file now (cached), so a removed file is known before the player opens it.
        megaParts(frameUrl) != null -> megaParts(frameUrl)?.let { (id, key) -> Mega.link(id); CapturedStream(Mega.address(id, key), emptyMap(), null, progressive = true) }
        else -> EmbedHosts.resolve(frameUrl, userAgent, maxHeight)
    }

    private fun megaParts(url: String): Pair<String, String>? =
        (MEGA_EMBED.find(url) ?: MEGA_OLD.find(url))?.let { it.groupValues[1] to it.groupValues[2] }

    // ---- videa ---------------------------------------------------------------

    object Videa {
        private const val SECRET = "xHb0ZvME5q8CBcoQi6AngerDu3FGO9fkUlwPmLVY_RTzj2hJIS4NasXWKy1td7p"
        private val NONCE = Regex("""_xt\s*=\s*"([^"]+)"""")
        private val random = java.security.SecureRandom()

        fun resolve(playerUrl: String, userAgent: String, maxHeight: Int): String? {
            val page = get(playerUrl, userAgent).use { it.body.string() }
            val nonce = NONCE.find(page)?.groupValues?.get(1) ?: return null
            val token = unscramble(nonce)
            val seed = (1..8).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"[random.nextInt(62)] }.joinToString("")
            val query = playerUrl.toHttpUrl().let { url -> url.queryParameterNames.associateWith { url.queryParameter(it).orEmpty() } }
            val xml = "https://videa.hu/player/xml".toHttpUrl().newBuilder().apply {
                query.forEach { (k, v) -> addQueryParameter(k, v) }
                addQueryParameter("_s", seed)
                addQueryParameter("_t", token.substring(0, 16))
            }.build().toString()
            val text = get(xml, userAgent, playerUrl).use { response ->
                val body = response.body.string()
                if (body.startsWith("<?xml")) body
                else rc4(java.util.Base64.getMimeDecoder().decode(body), token.substring(16) + seed + (response.header("x-videa-xs") ?: return null))
            }
            return pick(text, maxHeight)
        }

        /** The page's 64-character nonce into the 32-character token (videa's own scramble). */
        fun unscramble(nonce: String): String {
            val l = nonce.substring(0, 32)
            val s = nonce.substring(32)
            return buildString {
                for (i in 0 until 32) {
                    val index = i - (SECRET.indexOf(l[i]) - 31)
                    append(s[Math.floorMod(index, s.length)])
                }
            }
        }

        fun rc4(data: ByteArray, key: String): String {
            val state = IntArray(256) { it }
            var j = 0
            for (i in 0 until 256) {
                j = (j + state[i] + key[i % key.length].code) and 0xff
                state[i] = state[j].also { state[j] = state[i] }
            }
            var i = 0
            j = 0
            val out = ByteArray(data.size)
            for (m in data.indices) {
                i = (i + 1) and 0xff
                j = (j + state[i]) and 0xff
                state[i] = state[j].also { state[j] = state[i] }
                out[m] = (state[(state[i] + state[j]) and 0xff] xor data[m].toInt()).toByte()
            }
            return String(out, Charsets.UTF_8)
        }

        /** The best MP4 no taller than [maxHeight] (or the smallest), with its signature. */
        fun pick(xml: String, maxHeight: Int): String? {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
            val hashes = doc.getElementsByTagName("hash_values").item(0) as? Element
            val sources = doc.getElementsByTagName("video_source")
            data class Option(val url: String, val height: Int)
            val options = (0 until sources.length).mapNotNull { index ->
                val source = sources.item(index) as Element
                var url = source.textContent?.trim().orEmpty()
                val name = source.getAttribute("name")
                if (url.isEmpty() || name.isEmpty()) return@mapNotNull null
                val hash = hashes?.getElementsByTagName("hash_value_$name")?.item(0)?.textContent
                val expires = source.getAttribute("exp")
                if (url.startsWith("//")) url = "https:$url"
                if (!hash.isNullOrEmpty() && expires.isNotEmpty())
                    url = url.toHttpUrl().newBuilder().addQueryParameter("md5", hash).addQueryParameter("expires", expires).build().toString()
                Option(url, source.getAttribute("height").toIntOrNull() ?: name.filter(Char::isDigit).toIntOrNull() ?: 0)
            }
            return (options.filter { it.height in 1..maxHeight }.maxByOrNull { it.height } ?: options.minByOrNull { it.height })?.url
        }

        private fun get(url: String, userAgent: String, referer: String? = null) = client.newCall(
            Request.Builder().url(url).header("User-Agent", userAgent).apply { referer?.let { header("Referer", it) } }.build()
        ).execute().also { if (!it.isSuccessful) { it.close(); throw IOException("videa: HTTP ${it.code}") } }
    }

    // ---- MEGA ----------------------------------------------------------------

    object Mega {
        const val SCHEME = "mega"

        /** `mega://<id>/<key>/video.mp4`: stable, so offline copies are found again by the same address. */
        fun address(id: String, key: String) = "$SCHEME://$id/$key/video.mp4"

        fun isAddress(url: String) = url.startsWith("$SCHEME://", ignoreCase = true)

        class Link(val url: String, val size: Long, val created: Long = System.currentTimeMillis())
        private val links = ConcurrentHashMap<String, Link>()

        /** The temporary download address and size of a public file (cached 20 minutes). */
        fun link(id: String): Link {
            links[id]?.takeIf { System.currentTimeMillis() - it.created < 20 * 60_000 }?.let { return it }
            val body = JSONArray().put(JSONObject().put("a", "g").put("g", 1).put("ssl", 2).put("p", id)).toString()
            val request = Request.Builder().url("https://g.api.mega.co.nz/cs?id=${System.nanoTime() % 1_000_000}")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val text = client.newCall(request).execute().use { it.body.string() }
            val answer = JSONArray(text).let { if (it.length() > 0) it.get(0) else null }
            if (answer == -9 || answer == -16) throw HostGone("This MEGA file was removed")
            if (answer !is JSONObject) throw IOException(when (answer) {
                -9, -16 -> "This MEGA file was removed"
                -17, -18 -> "MEGA is busy or over its free transfer limit, try later"
                else -> "MEGA refused the file ($answer)"
            })
            return Link(answer.getString("g"), answer.getLong("s")).also { links[id] = it }
        }

        /** The AES key and the nonce half of the counter, from the 43-character link key. */
        fun keys(key: String): Pair<ByteArray, ByteArray> = keys(java.util.Base64.getUrlDecoder().decode(key.trimEnd('=')))

        fun keys(raw: ByteArray): Pair<ByteArray, ByteArray> {
            require(raw.size == 32) { "Bad MEGA key" }
            val words = ByteBuffer.wrap(raw).asIntBuffer().let { b -> IntArray(8) { b.get(it) } }
            val aes = ByteBuffer.allocate(16).apply { for (i in 0 until 4) putInt(words[i] xor words[i + 4]) }.array()
            val nonce = ByteBuffer.allocate(8).putInt(words[4]).putInt(words[5]).array()
            return aes to nonce
        }

        /** A decrypting cipher positioned at [position] in the file. */
        fun cipher(key: String, position: Long): Cipher = cipher(keys(key), position)

        fun cipher(keys: Pair<ByteArray, ByteArray>, position: Long): Cipher {
            val (aes, nonce) = keys
            val iv = ByteBuffer.allocate(16).put(nonce).putLong(position / 16).array()
            return Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), IvParameterSpec(iv))
                val skip = (position % 16).toInt()
                if (skip > 0) update(ByteArray(skip))
            }
        }
    }
}
