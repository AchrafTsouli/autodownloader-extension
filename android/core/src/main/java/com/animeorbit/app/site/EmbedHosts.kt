package com.animeorbit.app.site


import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Player pages read without a browser, for servers whose video is a plain
 * file or playlist behind a host page: Google Drive and Mail.ru through
 * their own JSON, and any other player page by reading its HTML (and its
 * packed scripts) for the video address. Used before the hidden frame has
 * shown anything, and again as a last try when the frame plays nothing.
 */
object EmbedHosts {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val DRIVE = Regex("""^https?://(?:docs|drive)\.google\.com/(?:file/d/|open\?id=|uc\?.*?id=)([A-Za-z0-9_-]{20,})""", RegexOption.IGNORE_CASE)
    private val MAIL = Regex("""^https?://(?:www\.|m\.|videoapi\.)?my\.mail\.ru/+(?:video/embed|\+/video/meta)/(\d+)""", RegexOption.IGNORE_CASE)
    /** Hosts whose player page carries its video address in the HTML. */
    private val PAGE_HOSTS = Regex("""(^|\.)(yourupload\.com|mp4upload\.com|4shared\.com|uqload\.[a-z]+)$""", RegexOption.IGNORE_CASE)

    fun handles(url: String): Boolean = DRIVE.containsMatchIn(url) || MAIL.containsMatchIn(url) || PlayerHubs.handles(url) ||
        (url.startsWith("http", true) && PAGE_HOSTS.containsMatchIn(host(url)))

    fun resolve(frameUrl: String, userAgent: String, maxHeight: Int): CapturedStream? {
        DRIVE.find(frameUrl)?.let { return Drive.resolve(it.groupValues[1], userAgent, maxHeight) }
        MAIL.find(frameUrl)?.let { return MailRu.resolve(it.groupValues[1], frameUrl, userAgent, maxHeight) }
        if (PlayerHubs.handles(frameUrl)) return PlayerHubs.resolve(frameUrl, userAgent, maxHeight)
        return Page.resolve(frameUrl, userAgent)
    }

    private fun get(url: String, userAgent: String, referer: String?): okhttp3.Response =
        client.newCall(Request.Builder().url(url).header("User-Agent", userAgent)
            .apply { referer?.let { header("Referer", it) } }.build()).execute()
            .also { if (!it.isSuccessful) { it.close(); if (it.code == 404 || it.code == 410) throw HostGone("${host(url)}: file removed (HTTP ${it.code})") else throw IOException("${host(url)}: HTTP ${it.code}") } }

    private fun host(url: String) = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
    private fun path(url: String) = runCatching { java.net.URI(url).rawPath }.getOrNull().orEmpty()

    private fun height(text: String) = Regex("""(\d{3,4})""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    // ---- Google Drive ------------------------------------------------------------

    /** Drive's own player API (as yt-dlp reads it): MP4 transcodes with sound, by height. */
    object Drive {
        private const val KEY = "AIzaSyDVQw45DwoYh632gvsP5vPDqEKvb-Ywnb8"

        fun resolve(id: String, userAgent: String, maxHeight: Int): CapturedStream? {
            val json = get("https://content-workspacevideo-pa.googleapis.com/v1/drive/media/$id/playback?key=$KEY",
                userAgent, "https://drive.google.com/").use { JSONObject(it.body.string()) }
            val url = pick(json, maxHeight) ?: return null
            return CapturedStream(url, mapOf("Referer" to "https://drive.google.com/"), "https://drive.google.com/file/d/$id/preview", progressive = true)
        }

        /** The tallest progressive (sound and picture) transcode no taller than [maxHeight], else the smallest. */
        fun pick(json: JSONObject, maxHeight: Int): String? {
            val list = json.optJSONObject("mediaStreamingData")?.optJSONObject("formatStreamingData")
                ?.optJSONArray("progressiveTranscodes") ?: return null
            val options = (0 until list.length()).mapNotNull { index ->
                val item = list.optJSONObject(index) ?: return@mapNotNull null
                val url = item.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                url to (item.optJSONObject("transcodeMetadata")?.optInt("height") ?: 0)
            }
            return (options.filter { it.second in 1..maxHeight }.maxByOrNull { it.second } ?: options.minByOrNull { it.second })?.first
        }
    }

    // ---- Mail.ru -----------------------------------------------------------------

    /** my.mail.ru: the meta JSON lists MP4 files by height; they need the `video_key` cookie it sets. */
    object MailRu {
        fun resolve(id: String, frameUrl: String, userAgent: String, maxHeight: Int): CapturedStream? {
            val (json, cookie) = get("https://my.mail.ru/+/video/meta/$id", userAgent, frameUrl).use { response ->
                val key = response.headers("Set-Cookie").firstNotNullOfOrNull { Regex("""(?:^|;\s*)video_key=([^;]+)""").find(it)?.groupValues?.get(1) }
                JSONObject(response.body.string()) to key
            }
            val url = pick(json, maxHeight) ?: return null
            val headers = buildMap {
                put("Referer", "https://my.mail.ru/")
                cookie?.let { put("Cookie", "video_key=$it") }
            }
            return CapturedStream(url, headers, frameUrl, progressive = !url.contains(".m3u8", true))
        }

        fun pick(json: JSONObject, maxHeight: Int): String? {
            val videos = json.optJSONArray("videos") ?: return null
            val options = (0 until videos.length()).mapNotNull { index ->
                val item = videos.optJSONObject(index) ?: return@mapNotNull null
                var url = item.optString("url").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (url.startsWith("//")) url = "https:$url"
                url to height(item.optString("key"))
            }
            return (options.filter { it.second in 1..maxHeight }.maxByOrNull { it.second } ?: options.minByOrNull { it.second })?.first
        }
    }

    // ---- Any player page ---------------------------------------------------------

    /** Reads a player page's HTML, unpacking `eval(function(p,a,c,k,e,d)…)` scripts, for its video address. */
    object Page {
        private val ADDRESS = Regex("""https?:\\?/\\?/[^"'\s<>()\\]+?\.(?:m3u8|mp4)(?:\?[^"'\s<>()]*)?(?=["'\s<>)\\]|$)""", RegexOption.IGNORE_CASE)
        private val OG_VIDEO = Regex("""<meta[^>]+property=["']og:video(?::url|:secure_url)?["'][^>]+content=["']([^"']+)""", RegexOption.IGNORE_CASE)
        private val NOT_VIDEO = Regex("""(^|[/._-])(ads?|vast|preroll|thumb|sprite|poster|blank|intro-ad)([/._-]|$)""", RegexOption.IGNORE_CASE)

        fun resolve(frameUrl: String, userAgent: String): CapturedStream? {
            val html = get(frameUrl, userAgent, Site.ORIGIN + "/").use { it.body.string() }
            val url = find(html) ?: return null
            val origin = runCatching { java.net.URI(frameUrl).let { "${it.scheme}://${it.host}/" } }.getOrDefault(frameUrl)
            // mp4upload's CDN checks the site root referer rather than the full embed path.
            val referer = if (host(frameUrl).contains("mp4upload", true)) origin else frameUrl
            return CapturedStream(url, mapOf("Referer" to referer, "Origin" to origin.trimEnd('/')), frameUrl, progressive = !url.contains(".m3u8", true))
        }

        /** The video address in a page: og:video first, then playlists, then MP4 files. */
        fun find(html: String): String? {
            OG_VIDEO.find(html)?.groupValues?.get(1)?.let { candidate ->
                if (Regex("""\.(mp4|m3u8)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(candidate)) return candidate.replace("&amp;", "&")
            }
            val text = (html + "\n" + Packer.unpackAll(html)).replace("\\/", "/")
            val found = ADDRESS.findAll(text).map { it.value.replace("&amp;", "&") }
                .filterNot { NOT_VIDEO.containsMatchIn(path(it)) }.distinct().toList()
            return found.firstOrNull { it.contains(".m3u8", true) } ?: found.firstOrNull()
        }
    }

    /** Dean Edwards' packer, used by many player pages to hide their video address. */
    object Packer {
        private val PACKED = Regex("""\}\s*\(\s*'((?:[^'\\]|\\.)*)'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*'((?:[^'\\]|\\.)*)'\.split\('\|'\)""")
        private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

        fun unpackAll(html: String): String = PACKED.findAll(html).mapNotNull { match ->
            runCatching {
                unpack(match.groupValues[1], match.groupValues[2].toInt(), match.groupValues[3].toInt(), match.groupValues[4].split('|'))
            }.getOrNull()
        }.joinToString("\n")

        fun unpack(payload: String, radix: Int, count: Int, words: List<String>): String {
            val source = payload.replace("\\'", "'").replace("\\\\", "\\")
            return Regex("""\b\w+\b""").replace(source) { token ->
                val index = decode(token.value, radix)
                if (index in 0 until minOf(count, words.size) && words[index].isNotEmpty()) words[index] else token.value
            }
        }

        private fun decode(token: String, radix: Int): Int {
            if (radix > DIGITS.length) return -1
            var value = 0
            for (c in token) {
                val digit = DIGITS.indexOf(c)
                if (digit !in 0 until radix) return -1
                value = value * radix + digit
                if (value < 0) return -1
            }
            return value
        }
    }
}

/** The host says the file no longer exists (deleted, DMCA): no player, native or web, can show it. */
class HostGone(message: String) : IOException(message)
