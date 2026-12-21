package com.animeorbit.app.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.download.StreamStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Where the video a TV should play comes from. */
sealed interface RelaySource {
    /** A stream found on a host's player; [headers] are the ones the host checks (Referer, Origin). */
    data class Network(val url: String, val headers: Map<String, String>, val isHls: Boolean) : RelaySource
    /** An HLS episode saved inside the app (StreamStore). */
    data class Saved(val record: DownloadRecord) : RelaySource
    /** A file saved by the download manager (content:// address). */
    data class File(val uri: Uri, val mime: String) : RelaySource
}

/**
 * One video published on the relay. A TV is given one of these addresses:
 * [hlsUrl] (Google Cast, and DLNA TVs when nothing else works), [streamUrl]
 * (one continuous MPEG-TS made of the HLS segments, which DLNA TVs play best)
 * or [fileUrl] (a plain file with byte ranges).
 */
data class RelayMedia(
    val id: String,
    val hlsUrl: String?,
    val fileUrl: String?,
    val fileMime: String?,
    /** Base of the continuous stream; append `?t=<seconds>` to start later. Null when segments cannot be joined. */
    val streamUrl: String?,
    val durationMs: Long,
    val fmp4: Boolean,
    /** Where each joined segment starts (ms), so a stream started later knows its true position. */
    val segmentStartsMs: List<Long> = emptyList()
) {
    fun streamAt(seconds: Long) = streamUrl?.let { if (seconds > 0) "$it?t=$seconds" else it }

    /** The time the joined stream really starts at when asked to start at [ms] (the start of that segment). */
    fun joinedStartMs(ms: Long): Long = segmentStartsMs.lastOrNull { it <= ms } ?: 0
}

/**
 * The phone as a small web server on the home network. TVs fetch the episode
 * from here; the phone fetches it from the host with the headers the host
 * wants (TVs cannot send them), or reads it from the phone's storage.
 *
 * Addresses carry a random secret, so other devices on the network cannot
 * guess them, and only published videos are served.
 */
@OptIn(UnstableApi::class)
object Relay {
    private const val TAG = "OrbitRelay"
    private const val MAX_PLAYLIST = 4 * 1024 * 1024
    /** Enough of a segment to find its disguise ([TsAlign]) and its codecs ([TsCodecs]). */
    private const val PROBE_BYTES = 512 * 1024

    private class Resource(val url: String, val kind: HlsRewrite.Kind)
    private class Segment(val url: String, val startUs: Long, val offset: Long, val length: Long, val keyUrl: String?, val iv: ByteArray?)
    private class Entry(
        val source: RelaySource,
        val factory: DataSource.Factory,
        val playlistUrl: String?,
        val keep: HlsRewrite.Keep?,
        val segments: List<Segment>
    ) {
        val resources = ArrayList<Resource>()
        val index = HashMap<String, Int>()
        val keys = ConcurrentHashMap<String, ByteArray>()
        /** How many times the TV asked for this video: 0 means it never reached the phone. */
        val requests = AtomicInteger()
        @Synchronized fun register(url: String, kind: HlsRewrite.Kind): Int =
            index.getOrPut(url) { resources.add(Resource(url, kind)); resources.size - 1 }
        @Synchronized fun resource(n: Int) = resources.getOrNull(n)
        /** A playlist naming the codecs, served in place of the site's (see [TsCodecs]). */
        @Volatile var master: String? = null
    }

    /**
     * A one-variant playlist that states the codecs of the first segment, so the
     * TV sets up the right decoder. Null when they cannot be read (the site's
     * playlist is then served as it is).
     */
    private fun masterWithCodecs(entry: Entry, playlist: HlsMediaPlaylist, variantUrl: String, format: androidx.media3.common.Format?): String? {
        val segment = playlist.segments.firstOrNull() ?: return null
        if (segment.fullSegmentEncryptionKeyUri != null || segment.drmInitData != null) return null
        val url = UriUtil.resolve(playlist.baseUri, segment.url)
        val length = segment.byteRangeLength.takeIf { it != C.LENGTH_UNSET.toLong() }?.coerceAtMost(PROBE_BYTES.toLong()) ?: PROBE_BYTES.toLong()
        val bytes = readAll(entry.factory, url, segment.byteRangeOffset, length).first
        val codecs = TsCodecs.probe(bytes) ?: return null
        // Only the start of the segment was read, so its size says nothing about the bitrate.
        val bandwidth = format?.bitrate?.takeIf { it > 0 } ?: 5_000_000
        val resolution = format?.takeIf { it.width > 0 && it.height > 0 }?.let { ",RESOLUTION=${it.width}x${it.height}" } ?: ""
        val name = "r${entry.register(variantUrl, HlsRewrite.Kind.PLAYLIST)}.m3u8"
        Log.i(TAG, "playlist codecs $codecs$resolution")
        return "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=$bandwidth,CODECS=\"$codecs\"$resolution\n$name\n"
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()
    private val secret = token(12)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var host: String? = null
    private val workers = Executors.newCachedThreadPool { runnable -> Thread(runnable, "orbit-relay").apply { isDaemon = true } }

    private fun token(bytes: Int) = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private fun base(id: String): String {
        val socket = server ?: throw IOException("Relay is not running")
        return "http://$host:${socket.localPort}/$secret/$id/"
    }

    /** Starts the server (once) on the phone's Wi-Fi address. */
    @Synchronized fun start(context: Context) {
        val address = localAddress(context) ?: throw IOException("Connect the phone to the same Wi-Fi as the TV")
        host = address.hostAddress
        if (server?.isClosed == false) return
        val socket = ServerSocket(0, 50)
        server = socket
        Thread({ acceptLoop(socket) }, "orbit-relay-accept").apply { isDaemon = true }.start()
        Log.d(TAG, "relay on ${host}:${socket.localPort}")
    }

    @Synchronized fun stop() {
        entries.clear()
        runCatching { server?.close() }
        server = null
    }

    fun release(id: String) { entries.remove(id) }

    /** Requests the TV made for [id] so far. */
    fun requests(id: String): Int = entries[id]?.requests?.get() ?: 0

    /**
     * Publishes [source]. For HLS it reads the playlists now: the TV needs the
     * length, and the continuous stream needs the segment list.
     * [maxHeight] picks the variant joined into the continuous stream.
     */
    suspend fun publish(context: Context, source: RelaySource, userAgent: String, maxHeight: Int): RelayMedia = withContext(Dispatchers.IO) {
        start(context)
        val factory: DataSource.Factory = when (source) {
            is RelaySource.Network -> com.animeorbit.app.site.HostDataSourceFactory(OkHttpDataSource.Factory(StreamStore.httpClient).setUserAgent(userAgent).setDefaultRequestProperties(source.headers))
            is RelaySource.Saved -> StreamStore.dataSource(context, source.record, userAgent, offline = true)
            is RelaySource.File -> DefaultDataSource.Factory(context)
        }
        val id = token(8)
        val hlsUrl = when (source) {
            is RelaySource.Network -> source.url.takeIf { source.isHls }
            is RelaySource.Saved -> source.record.streamUrl.takeIf { !source.record.isProgressiveStream }
            is RelaySource.File -> null
        }
        if (hlsUrl == null) {
            val (url, mime) = when (source) {
                is RelaySource.Network -> source.url to "video/mp4"
                is RelaySource.Saved -> source.record.streamUrl to "video/mp4"
                is RelaySource.File -> source.uri.toString() to source.mime
            }
            val entry = Entry(source, factory, null, null, emptyList())
            entry.register(url, HlsRewrite.Kind.INIT)
            entries[id] = entry
            val extension = Mime.extension(mime)
            return@withContext RelayMedia(id, null, base(id) + "video.$extension", mime, null, 0, false)
        }
        val keep = (source as? RelaySource.Saved)?.record?.takeIf { it.variant >= 0 }?.let { HlsRewrite.Keep(it.variant, it.audioTracks, it.subtitleTracks) }
        val (bytes, finalUrl) = readAll(factory, hlsUrl)
        val parser = HlsPlaylistParser()
        val first = parser.parse(Uri.parse(finalUrl), ByteArrayInputStream(bytes))
        var media: HlsMediaPlaylist? = first as? HlsMediaPlaylist
        var separateAudio = false
        var variantUrl = finalUrl
        var variantFormat: androidx.media3.common.Format? = null
        if (first is HlsMultivariantPlaylist) {
            val variants = first.variants
            val chosen = keep?.variant?.let { variants.getOrNull(it) }
                ?: variants.filter { it.format.height in 1..maxHeight }.maxByOrNull { it.format.bitrate }
                ?: variants.maxByOrNull { it.format.bitrate }
                ?: throw IOException("Empty playlist")
            separateAudio = chosen.audioGroupId != null && first.audios.any { it.groupId == chosen.audioGroupId && it.url != null }
            variantUrl = chosen.url.toString()
            variantFormat = chosen.format
            val (mediaBytes, mediaUrl) = readAll(factory, chosen.url.toString())
            media = parser.parse(Uri.parse(mediaUrl), ByteArrayInputStream(mediaBytes)) as? HlsMediaPlaylist
        }
        val playlist = media ?: throw IOException("No media playlist")
        val fmp4 = playlist.segments.any { it.initializationSegment != null }
        val joinable = !separateAudio && !fmp4 && playlist.segments.isNotEmpty() && playlist.segments.none { it.drmInitData != null }
        val segments = if (!joinable) emptyList() else playlist.segments.mapIndexed { index, segment ->
            val iv = segment.encryptionIV?.let(::parseIv) ?: if (segment.fullSegmentEncryptionKeyUri != null) sequenceIv(playlist.mediaSequence + index) else null
            Segment(UriUtil.resolve(playlist.baseUri, segment.url), segment.relativeStartTimeUs, segment.byteRangeOffset, segment.byteRangeLength,
                segment.fullSegmentEncryptionKeyUri?.let { UriUtil.resolve(playlist.baseUri, it) }, iv)
        }
        val entry = Entry(source, factory, hlsUrl, keep, segments)
        if (!separateAudio && !fmp4) entry.master = runCatching { masterWithCodecs(entry, playlist, variantUrl, variantFormat) }
            .onFailure { Log.w(TAG, "could not probe the codecs", it) }.getOrNull()
        entries[id] = entry
        RelayMedia(id, base(id) + "index.m3u8", null, null, if (joinable) base(id) + "video.ts" else null,
            playlist.durationUs / 1000, fmp4, segments.map { it.startUs / 1000 })
    }

    // ---- Server -------------------------------------------------------------

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try { socket.accept() } catch (_: IOException) { break }
            workers.execute { handle(client) }
        }
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 30_000
                val input = socket.getInputStream()
                val output = socket.getOutputStream().buffered(64 * 1024)
                val requestLine = LanHttp.readLine(input) ?: return
                val headers = LanHttp.readHeaders(input)
                val request = RelayRequest.parse(requestLine, headers) ?: return respond(output, 400, "Bad Request")
                if (request.method == "OPTIONS") return respond(output, 204, "No Content", head = true)
                if (request.method != "GET" && request.method != "HEAD") return respond(output, 405, "Method Not Allowed")
                if (request.secret != secret) return respond(output, 404, "Not Found")
                val entry = entries[request.id] ?: return respond(output, 404, "Not Found")
                entry.requests.incrementAndGet()
                Log.i(TAG, "${request.method} ${request.name} from ${socket.inetAddress.hostAddress} (${headers["user-agent"] ?: "?"})")
                val head = request.method == "HEAD"
                val master = entry.master
                when {
                    request.name == "index.m3u8" && master != null -> {
                        val bytes = master.toByteArray(Charsets.UTF_8)
                        writeHead(output, 200, "OK", mapOf("Content-Type" to Mime.HLS, "Content-Length" to bytes.size.toString(), "Cache-Control" to "no-cache"))
                        if (!head) output.write(bytes)
                        output.flush()
                    }
                    request.name == "index.m3u8" && entry.playlistUrl != null ->
                        servePlaylist(output, entry, entry.playlistUrl, HlsRewrite.Kind.PLAYLIST, head)
                    request.name == "video.ts" && entry.segments.isNotEmpty() ->
                        serveJoined(output, entry, request.query["t"]?.toLongOrNull() ?: 0, request.range, head)
                    request.name.startsWith("video.") && entry.playlistUrl == null ->
                        serveBytes(output, entry, entry.resource(0)!!.url, Mime.forExtension(request.name.substringAfter('.')), request.range, head)
                    request.name.startsWith("r") -> {
                        val resource = request.name.drop(1).substringBefore('.').toIntOrNull()?.let(entry::resource)
                            ?: return respond(output, 404, "Not Found")
                        when (resource.kind) {
                            HlsRewrite.Kind.PLAYLIST, HlsRewrite.Kind.SUBTITLE_PLAYLIST -> servePlaylist(output, entry, resource.url, resource.kind, head)
                            HlsRewrite.Kind.SEGMENT -> serveSegment(output, entry, resource.url, head)
                            else -> serveBytes(output, entry, resource.url, Mime.forKind(resource.kind), request.range, head)
                        }
                    }
                    else -> respond(output, 404, "Not Found")
                }
            } catch (_: IOException) {
                // The TV closed the connection (seeking, stopping): normal.
            } catch (error: Exception) {
                Log.w(TAG, "relay request failed", error)
            }
        }
    }

    private fun servePlaylist(output: OutputStream, entry: Entry, url: String, kind: HlsRewrite.Kind, head: Boolean) {
        val (bytes, finalUrl) = try { readAll(entry.factory, url) } catch (error: IOException) { return respond(output, 502, "Bad Gateway") }
        val text = String(bytes, Charsets.UTF_8)
        val keep = if (url == entry.playlistUrl) entry.keep else null
        val rewritten = HlsRewrite.rewrite(text, finalUrl, keep, subtitlePlaylist = kind == HlsRewrite.Kind.SUBTITLE_PLAYLIST) { target, targetKind ->
            "r${entry.register(target, targetKind)}.${targetKind.extension}"
        }.toByteArray(Charsets.UTF_8)
        writeHead(output, 200, "OK", mapOf("Content-Type" to Mime.HLS, "Content-Length" to rewritten.size.toString(), "Cache-Control" to "no-cache"))
        if (!head) output.write(rewritten)
        output.flush()
    }

    /** A file or segment, with byte ranges (TVs seek files by asking for ranges). */
    private fun serveBytes(output: OutputStream, entry: Entry, url: String, mime: String, range: LongRange?, head: Boolean) {
        val source = entry.factory.createDataSource()
        try {
            val start = range?.first ?: 0L
            val wanted = range?.let { if (it.last == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else it.last - it.first + 1 } ?: C.LENGTH_UNSET.toLong()
            val remaining = try { source.open(DataSpec.Builder().setUri(url).setPosition(start).setLength(wanted).build()) }
                catch (error: IOException) { return respond(output, if (start > 0) 416 else 502, if (start > 0) "Range Not Satisfiable" else "Bad Gateway") }
            val length = if (remaining == C.LENGTH_UNSET.toLong()) null else remaining
            val headers = linkedMapOf("Content-Type" to mime, "Accept-Ranges" to "bytes")
            headers += Mime.dlnaHeaders(mime, seekable = true)
            length?.let { headers["Content-Length"] = it.toString() }
            if (range != null && length != null) {
                val total = if (wanted == C.LENGTH_UNSET.toLong()) start + length else "*"
                headers["Content-Range"] = "bytes $start-${start + length - 1}/$total"
                writeHead(output, 206, "Partial Content", headers)
            } else writeHead(output, 200, "OK", headers)
            if (!head) copy(source, output)
            output.flush()
        } finally { runCatching { source.close() } }
    }

    /**
     * One MPEG-TS segment, without the picture some hosts put in front of it
     * (see [TsAlign]); range requests get the whole segment. Only its start is
     * buffered (to find the disguise), the rest is passed on as it arrives: the
     * TV starts on the first bytes instead of waiting for the whole few MB.
     */
    private fun serveSegment(output: OutputStream, entry: Entry, url: String, head: Boolean) {
        val source = entry.factory.createDataSource()
        try {
            val total = try { source.open(DataSpec.Builder().setUri(url).build()) } catch (error: IOException) { return respond(output, 502, "Bad Gateway") }
            val first = ByteArray(80 * 1024) // TsAlign looks at most 64 KB in
            var filled = 0
            while (filled < first.size) {
                val read = source.read(first, filled, first.size - filled)
                if (read == C.RESULT_END_OF_INPUT) break
                filled += read
            }
            val start = TsAlign.syncOffset(first, filled)
            val headers = linkedMapOf("Content-Type" to Mime.TS)
            if (total != C.LENGTH_UNSET.toLong()) headers["Content-Length"] = (total - start).toString()
            writeHead(output, 200, "OK", headers)
            if (!head) {
                output.write(first, start, filled - start)
                if (filled == first.size) copy(source, output)
            }
            output.flush()
        } finally { runCatching { source.close() } }
    }

    /** The HLS segments one after another: one MPEG-TS stream, starting at [startSeconds]. */
    private fun serveJoined(output: OutputStream, entry: Entry, startSeconds: Long, range: LongRange?, head: Boolean) {
        // The joined stream has no byte offsets; TVs seek it by reloading with ?t=.
        if (range != null && range.first > 0) return respond(output, 416, "Range Not Satisfiable")
        val headers = linkedMapOf("Content-Type" to Mime.TS) + Mime.dlnaHeaders(Mime.TS, seekable = false)
        writeHead(output, 200, "OK", headers)
        if (head) { output.flush(); return }
        val startUs = startSeconds * 1_000_000
        val first = entry.segments.indexOfLast { it.startUs <= startUs }.coerceAtLeast(0)
        for (segment in entry.segments.drop(first)) {
            var bytes = readAll(entry.factory, segment.url, segment.offset, segment.length).first
            if (segment.keyUrl != null) {
                val key = entry.keys.getOrPut(segment.keyUrl) { readAll(entry.factory, segment.keyUrl).first }
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(segment.iv ?: ByteArray(16)))
                bytes = cipher.doFinal(bytes)
            }
            // Without the disguise, segments join into one continuous transport stream.
            val start = TsAlign.syncOffset(bytes)
            output.write(bytes, start, bytes.size - start)
        }
        output.flush()
    }

    private fun copy(source: DataSource, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            output.write(buffer, 0, read)
        }
    }

    private fun readAll(factory: DataSource.Factory, url: String, offset: Long = 0, length: Long = C.LENGTH_UNSET.toLong()): Pair<ByteArray, String> {
        val source = factory.createDataSource()
        try {
            source.open(DataSpec.Builder().setUri(url).setPosition(offset).setLength(length).build())
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = source.read(buffer, 0, buffer.size)
                if (read == C.RESULT_END_OF_INPUT) break
                bytes.write(buffer, 0, read)
                if (bytes.size() > MAX_PLAYLIST * 4) throw IOException("Resource too large")
            }
            return bytes.toByteArray() to (source.uri?.toString() ?: url)
        } finally { runCatching { source.close() } }
    }

    private fun writeHead(output: OutputStream, status: Int, reason: String, headers: Map<String, String>) {
        val text = StringBuilder("HTTP/1.1 $status $reason\r\n")
        // Google Cast receivers load HLS with XHR from another origin.
        text.append("Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\n")
        text.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        // The receiver page is public (https) and the phone a private address:
        // newer Cast firmware asks first (Private Network Access) and needs this yes.
        text.append("Access-Control-Allow-Private-Network: true\r\n")
        text.append("Access-Control-Expose-Headers: Content-Length, Content-Range\r\n")
        text.append("Connection: close\r\nServer: AnimeOrbit/1.0 UPnP/1.0 DLNADOC/1.50\r\n")
        headers.forEach { (name, value) -> text.append("$name: $value\r\n") }
        text.append("\r\n")
        output.write(text.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun respond(output: OutputStream, status: Int, reason: String, head: Boolean = false) {
        writeHead(output, status, reason, mapOf("Content-Length" to "0"))
        output.flush()
    }

    private fun parseIv(text: String): ByteArray? {
        val hex = text.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        if (hex.length != 32) return null
        return ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun sequenceIv(sequence: Long) = ByteArray(16).also { iv -> for (i in 0 until 8) iv[15 - i] = (sequence ushr (8 * i)).toByte() }

    /** The phone's address on the Wi-Fi network (or its own hotspot). */
    fun localAddress(context: Context): InetAddress? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val networks = listOfNotNull(connectivity.activeNetwork) + connectivity.allNetworks
        for (network in networks.distinct()) {
            val capabilities = connectivity.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            connectivity.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.let { return it }
        }
        // The phone's own hotspot is not a "network" the phone is connected to.
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && Regex("^(wlan|swlan|ap|eth)").containsMatchIn(it.name) }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }.getOrNull()
    }
}

/** One request to the relay: `/<secret>/<id>/<name>?query`. */
data class RelayRequest(val method: String, val secret: String, val id: String, val name: String,
                        val query: Map<String, String>, val range: LongRange?) {
    companion object {
        fun parse(requestLine: String, headers: Map<String, String>): RelayRequest? {
            val parts = requestLine.split(' ')
            if (parts.size < 2) return null
            val target = parts[1]
            val path = target.substringBefore('?').trim('/').split('/')
            if (path.size != 3) return null
            val query = target.substringAfter('?', "").split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
            return RelayRequest(parts[0].uppercase(), path[0], path[1], path[2], query, parseRange(headers["range"]))
        }

        /** "bytes=100-" or "bytes=100-199"; suffix ranges ("bytes=-500") are answered in full. */
        fun parseRange(value: String?): LongRange? {
            val match = Regex("""bytes=(\d+)-(\d*)""").find(value ?: return null) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE
            return if (end < start) null else start..end
        }
    }
}

/** Content types the relay serves, and the DLNA headers TVs look for. */
object Mime {
    const val HLS = "application/vnd.apple.mpegurl"
    const val TS = "video/mp2t"

    fun forKind(kind: HlsRewrite.Kind) = when (kind) {
        HlsRewrite.Kind.PLAYLIST, HlsRewrite.Kind.SUBTITLE_PLAYLIST -> HLS
        HlsRewrite.Kind.SEGMENT -> TS
        HlsRewrite.Kind.FMP4_SEGMENT, HlsRewrite.Kind.INIT -> "video/mp4"
        HlsRewrite.Kind.KEY -> "application/octet-stream"
        HlsRewrite.Kind.SUBTITLE -> "text/vtt"
    }

    fun forFileName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts" -> TS
        else -> null
    }

    fun extension(mime: String) = when (mime) {
        "video/x-matroska" -> "mkv"; "video/webm" -> "webm"; "video/x-msvideo" -> "avi"; "video/quicktime" -> "mov"; TS -> "ts"; else -> "mp4"
    }

    fun forExtension(extension: String) = forFileName("x.$extension") ?: "video/mp4"

    /**
     * DLNA.ORG_OP=01: byte seeking works; 00: it does not (the joined stream).
     * The flags say "streaming, DLNA 1.5", which Samsung and LG expect.
     */
    fun dlnaFeatures(mime: String, seekable: Boolean) =
        "DLNA.ORG_OP=${if (seekable) "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    fun dlnaHeaders(mime: String, seekable: Boolean) = mapOf(
        "transferMode.dlna.org" to "Streaming",
        "contentFeatures.dlna.org" to dlnaFeatures(mime, seekable)
    )
}
