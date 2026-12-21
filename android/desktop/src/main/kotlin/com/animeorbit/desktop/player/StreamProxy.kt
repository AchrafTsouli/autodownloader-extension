package com.animeorbit.desktop.player

import com.animeorbit.app.cast.HlsRewrite
import com.animeorbit.app.cast.TsAlign
import com.animeorbit.app.site.CapturedStream
import com.animeorbit.app.site.HostStreams
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * A small HTTP server on 127.0.0.1 that VLC plays from.
 *
 * Hosts want headers VLC cannot send (Origin, Cookie, a Referer per
 * request), disguise segments as pictures, and MEGA files are encrypted. The
 * proxy fetches every playlist, segment and file with the stream's headers,
 * rewrites playlists so each address points back here, cuts the disguise off
 * segments (TsAlign) and decrypts MEGA on the fly (HostStreams.Mega).
 */
class StreamProxy(private val userAgent: () -> String) {
    private class Entry(val url: String, val headers: Map<String, String>, val kind: HlsRewrite.Kind?)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val entries = ConcurrentHashMap<Long, Entry>()
    private val ids = AtomicLong(0)
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool { r -> Thread(r, "stream-proxy").apply { isDaemon = true } }
        createContext("/") { exchange -> runCatching { handle(exchange) }.onFailure { runCatching { exchange.sendResponseHeaders(502, -1) }; exchange.close() } }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    /** The local address VLC should open for [stream]. */
    fun address(stream: CapturedStream): String {
        if (stream.url.startsWith("${HostStreams.Mega.SCHEME}://")) {
            val (id, key) = stream.url.removePrefix("${HostStreams.Mega.SCHEME}://").split('/')
            return "$base/mega/$id/$key/video.mp4"
        }
        // Newest stream only: earlier episodes' entries are dropped so the map stays small.
        if (entries.size > 20_000) entries.clear()
        return register(stream.url, stream.playbackHeaders(), if (stream.isHls) HlsRewrite.Kind.PLAYLIST else null)
    }

    private fun register(url: String, headers: Map<String, String>, kind: HlsRewrite.Kind?): String {
        val id = ids.incrementAndGet()
        entries[id] = Entry(url, headers, kind)
        return "$base/s/$id.${kind?.extension ?: "mp4"}"
    }

    fun stop() = server.stop(0)

    private fun handle(exchange: HttpExchange) {
        try {
            val path = exchange.requestURI.path
            when {
                path.startsWith("/mega/") -> mega(exchange, path.removePrefix("/mega/").split('/'))
                path.startsWith("/s/") -> {
                    val id = path.removePrefix("/s/").substringBefore('.').toLongOrNull()
                    val entry = id?.let(entries::get) ?: return exchange.sendResponseHeaders(404, -1)
                    relay(exchange, entry)
                }
                else -> exchange.sendResponseHeaders(404, -1)
            }
        } finally {
            exchange.close()
        }
    }

    private fun relay(exchange: HttpExchange, entry: Entry) {
        val range = exchange.requestHeaders.getFirst("Range")
        val request = Request.Builder().url(entry.url).header("User-Agent", userAgent()).apply {
            entry.headers.forEach { (k, v) -> header(k, v) }
            if (range != null && entry.kind != HlsRewrite.Kind.PLAYLIST && entry.kind != HlsRewrite.Kind.SUBTITLE_PLAYLIST) header("Range", range)
        }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return exchange.sendResponseHeaders(response.code, -1)
            val body = response.body
            val playlistKind = entry.kind == HlsRewrite.Kind.PLAYLIST || entry.kind == HlsRewrite.Kind.SUBTITLE_PLAYLIST
            if (playlistKind) {
                val finalUrl = response.request.url.toString()
                val text = HlsRewrite.rewrite(body.string(), finalUrl, subtitlePlaylist = entry.kind == HlsRewrite.Kind.SUBTITLE_PLAYLIST) { url, kind ->
                    register(url, entry.headers, kind)
                }
                send(exchange, 200, "application/vnd.apple.mpegurl", text.toByteArray())
                return
            }
            if (entry.kind == HlsRewrite.Kind.SEGMENT) {
                val bytes = body.bytes()
                val offset = TsAlign.syncOffset(bytes)
                response.header("Content-Range")?.let { exchange.responseHeaders.add("Content-Range", it) }
                send(exchange, response.code, "video/mp2t", if (offset > 0) bytes.copyOfRange(offset, bytes.size) else bytes)
                return
            }
            // Files and fMP4 parts: streamed through, ranges kept.
            val type = when (entry.kind) {
                null -> "video/mp4"
                HlsRewrite.Kind.FMP4_SEGMENT, HlsRewrite.Kind.INIT -> "video/mp4"
                HlsRewrite.Kind.SUBTITLE -> "text/vtt"
                else -> response.header("Content-Type") ?: "application/octet-stream"
            }
            exchange.responseHeaders.add("Content-Type", type)
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            response.header("Content-Range")?.let { exchange.responseHeaders.add("Content-Range", it) }
            val length = body.contentLength()
            exchange.sendResponseHeaders(response.code, if (length >= 0) length else 0)
            body.byteStream().use { input -> exchange.responseBody.use { output -> input.copyTo(output, 64 * 1024) } }
        }
    }

    /** `/mega/<id>/<key>/video.mp4` with ranges: fetches the encrypted bytes and decrypts them. */
    private fun mega(exchange: HttpExchange, parts: List<String>) {
        if (parts.size < 2) return exchange.sendResponseHeaders(404, -1)
        val (id, key) = parts
        val link = HostStreams.Mega.link(id)
        val (start, end) = parseRange(exchange.requestHeaders.getFirst("Range"), link.size)
            ?: return exchange.sendResponseHeaders(416, -1)
        val partial = exchange.requestHeaders.getFirst("Range") != null
        val response = client.newCall(Request.Builder().url("${link.url}/$start-$end").build()).execute()
        response.use {
            if (!it.isSuccessful) throw IOException("MEGA: HTTP ${it.code}")
            val cipher = HostStreams.Mega.cipher(key, start)
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            if (partial) exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${link.size}")
            exchange.sendResponseHeaders(if (partial) 206 else 200, end - start + 1)
            val buffer = ByteArray(64 * 1024)
            it.body.byteStream().use { input ->
                exchange.responseBody.use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(cipher.update(buffer, 0, read))
                    }
                }
            }
        }
    }

    private fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
        if (header == null) return 0L to size - 1
        val match = Regex("""bytes=(\d*)-(\d*)""").find(header) ?: return 0L to size - 1
        val (a, b) = match.destructured
        val start = if (a.isEmpty()) size - (b.toLongOrNull() ?: return null) else a.toLong()
        val end = if (a.isEmpty() || b.isEmpty()) size - 1 else minOf(b.toLong(), size - 1)
        return if (start in 0..end) start to end else null
    }

    private fun send(exchange: HttpExchange, code: Int, type: String, bytes: ByteArray) {
        exchange.responseHeaders.add("Content-Type", type)
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
