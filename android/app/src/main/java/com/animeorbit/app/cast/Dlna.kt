package com.animeorbit.app.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URI

/**
 * DLNA (UPnP AV) for smart TVs without Google Cast: find TVs with SSDP, read
 * their description, then drive the AVTransport and RenderingControl services
 * with SOAP. The protocol helpers are pure functions, unit-tested on the JVM.
 */
object Dlna {
    private const val TAG = "OrbitDlna"
    const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"
    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900

    data class Renderer(val udn: String, val name: String, val model: String, val avTransportUrl: String, val renderingControlUrl: String?)

    class SoapException(val code: Int?, message: String) : Exception(message)

    fun searchMessage(target: String) =
        "M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_ADDRESS:$SSDP_PORT\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n"

    /** The headers of an SSDP answer (lower-case names), or null when it is not one. */
    fun parseSsdp(text: String): Map<String, String>? {
        val lines = text.replace("\r\n", "\n").split('\n')
        if (!lines.first().startsWith("HTTP/1.1 200") && !lines.first().startsWith("NOTIFY")) return null
        return lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon > 0) line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim() else null
        }.toMap()
    }

    /** Reads a device description; null when the device cannot play video (no AVTransport). */
    fun parseDescription(xml: String, location: String): Renderer? {
        val base = tag(xml, "URLBase")?.takeIf { it.startsWith("http") } ?: location
        var avTransport: String? = null
        var rendering: String? = null
        for (service in Regex("<(?:\\w+:)?service>(.*?)</(?:\\w+:)?service>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            val body = service.groupValues[1]
            val type = tag(body, "serviceType") ?: continue
            val control = tag(body, "controlURL") ?: continue
            when {
                type.startsWith("urn:schemas-upnp-org:service:AVTransport:") && avTransport == null -> avTransport = resolve(base, control)
                type.startsWith("urn:schemas-upnp-org:service:RenderingControl:") && rendering == null -> rendering = resolve(base, control)
            }
        }
        val control = avTransport ?: return null
        val name = tag(xml, "friendlyName") ?: "TV"
        val model = listOfNotNull(tag(xml, "manufacturer"), tag(xml, "modelName")).joinToString(" ")
        return Renderer(tag(xml, "UDN") ?: location, name, model, control, rendering)
    }

    fun soapEnvelope(service: String, action: String, arguments: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
        append("<s:Body><u:$action xmlns:u=\"$service\">")
        arguments.forEach { (name, value) -> append("<$name>${escape(value)}</$name>") }
        append("</u:$action></s:Body></s:Envelope>")
    }

    /** DIDL-Lite metadata: many TVs refuse a video without it. [seekable]: byte ranges work. */
    fun didl(title: String, url: String, mime: String, durationMs: Long, poster: String, seekable: Boolean): String = buildString {
        append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
        append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\">")
        append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
        append("<dc:title>${escape(title)}</dc:title>")
        append("<upnp:class>object.item.videoItem</upnp:class>")
        if (poster.startsWith("http")) append("<upnp:albumArtURI>${escape(poster)}</upnp:albumArtURI>")
        append("<res protocolInfo=\"http-get:*:$mime:${Mime.dlnaFeatures(mime, seekable)}\"")
        if (durationMs > 0) append(" duration=\"${formatTime(durationMs)}.000\"")
        append(">${escape(url)}</res></item></DIDL-Lite>")
    }

    /** The text of the first `<name>` element (any namespace prefix), XML entities decoded. */
    fun tag(xml: String, name: String): String? =
        Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()?.let(::unescape)

    /** UPnP error code of a SOAP fault, e.g. 701 "transition not available". */
    fun faultCode(xml: String): Int? = tag(xml, "errorCode")?.toIntOrNull()

    fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** "1:02:03" */
    fun formatTime(ms: Long): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    /** "1:02:03", "01:02:03.500", "NOT_IMPLEMENTED" → ms or null. */
    fun parseTime(text: String?): Long? {
        val parts = text?.trim()?.split(':') ?: return null
        if (parts.size != 3) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = parts[1].toLongOrNull() ?: return null
        val seconds = parts[2].toDoubleOrNull() ?: return null
        return hours * 3_600_000 + minutes * 60_000 + (seconds * 1000).toLong()
    }

    private fun resolve(base: String, reference: String): String =
        runCatching { URI(base).resolve(reference).toString() }.getOrElse { reference }

    // ---- Network ------------------------------------------------------------

    /** Sends a SOAP action; returns the response body or throws [SoapException]. */
    suspend fun call(controlUrl: String, service: String, action: String, arguments: List<Pair<String, String>>): String = withContext(Dispatchers.IO) {
        val response = LanHttp.request("POST", controlUrl, mapOf(
            "Content-Type" to "text/xml; charset=\"utf-8\"",
            "SOAPACTION" to "\"$service#$action\""
        ), soapEnvelope(service, action, arguments))
        if (response.status != 200) throw SoapException(faultCode(response.body), "$action failed (HTTP ${response.status}${faultCode(response.body)?.let { ", UPnP $it" } ?: ""})")
        response.body
    }

    /**
     * Finds TVs on the Wi-Fi: asks every renderer to answer (SSDP), then reads
     * each one's description. Calls [found] for every TV as it is found.
     */
    suspend fun discover(context: Context, timeoutMs: Long = 5_000, found: (Renderer) -> Unit) = withContext(Dispatchers.IO) {
        val local = Relay.localAddress(context) ?: return@withContext
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("orbit-dlna").apply { setReferenceCounted(false); acquire() }
        val seen = HashSet<String>()
        // Debug builds only: description addresses listed in files/dlna-devices.txt (written with `adb shell run-as`)
        // are added without a search, e.g. a fake TV on the PC reached through `adb reverse` (tools/fake-dlna-tv.cjs).
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            runCatching { java.io.File(context.filesDir, "dlna-devices.txt").readLines() }.getOrDefault(emptyList())
                .map { it.trim() }.filter { it.startsWith("http://") && seen.add(it) }.forEach { location ->
                    runCatching { LanHttp.get(location).takeIf { it.status == 200 }?.let { parseDescription(it.body, location) }?.let(found) }
                }
        }
        try {
            DatagramSocket(InetSocketAddress(local, 0)).use { socket ->
                socket.soTimeout = 500
                val group = InetAddress.getByName(SSDP_ADDRESS)
                val deadline = System.currentTimeMillis() + timeoutMs
                var sent = 0
                val buffer = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    // Ask three times: UDP answers get lost on busy Wi-Fi.
                    if (sent < 3) {
                        for (target in listOf(AV_TRANSPORT, "urn:schemas-upnp-org:device:MediaRenderer:1")) {
                            val bytes = searchMessage(target).toByteArray()
                            socket.send(DatagramPacket(bytes, bytes.size, group, SSDP_PORT))
                        }
                        sent++
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val headers = parseSsdp(String(packet.data, 0, packet.length, Charsets.UTF_8)) ?: continue
                    val location = headers["location"] ?: continue
                    if (!seen.add(location)) continue
                    try {
                        val description = LanHttp.get(location)
                        if (description.status == 200) parseDescription(description.body, location)?.let(found)
                    } catch (error: Exception) {
                        Log.d(TAG, "description failed for $location", error)
                    }
                }
            }
        } finally { lock.release() }
    }
}

/**
 * Drives one DLNA TV. Episodes go out as the relay's joined MPEG-TS stream
 * when possible (every DLNA TV plays it); seeking that stream restarts it at
 * the new time, because it has no byte offsets. Files and HLS seek on the TV.
 */
class DlnaTarget(private val renderer: Dlna.Renderer) : CastTarget {
    override val name = renderer.name
    override val kind = CastKind.DLNA

    private var item: CastItem? = null
    /** For the joined stream: where it starts in the episode (the TV counts from 0). */
    private var offsetMs = 0L
    private var lastPositionMs = 0L
    private var sawPlaying = false
    /** After a load, "stopped" and "no media" are normal until the TV starts. */
    private var loadingUntil = 0L

    private suspend fun av(action: String, vararg arguments: Pair<String, String>) =
        Dlna.call(renderer.avTransportUrl, Dlna.AV_TRANSPORT, action, listOf("InstanceID" to "0") + arguments)

    override suspend fun load(item: CastItem, startMs: Long) {
        this.item = item
        lastPositionMs = startMs
        val media = item.media
        val (url, mime, seekable) = when {
            media.streamUrl != null -> {
                val seconds = startMs / 1000
                offsetMs = media.joinedStartMs(seconds * 1000)
                Triple(media.streamAt(seconds)!!, Mime.TS, false)
            }
            media.fileUrl != null -> { offsetMs = 0; Triple(media.fileUrl, media.fileMime ?: "video/mp4", true) }
            else -> { offsetMs = 0; Triple(media.hlsUrl!!, Mime.HLS, false) }
        }
        setUri(url, Dlna.didl("${item.title} · ${item.subtitle}", url, mime, media.durationMs, item.poster, seekable))
        av("Play", "Speed" to "1")
        // Files and HLS start at 0; move to the resume point once the TV plays.
        if (media.streamUrl == null && startMs > 5_000) {
            repeat(30) {
                delay(500)
                if (runCatching { Dlna.tag(av("GetTransportInfo"), "CurrentTransportState") }.getOrNull() == "PLAYING") {
                    runCatching { av("Seek", "Unit" to "REL_TIME", "Target" to Dlna.formatTime(startMs)) }
                    return
                }
            }
        }
    }

    private suspend fun setUri(url: String, metadata: String) {
        sawPlaying = false
        loadingUntil = System.currentTimeMillis() + 25_000
        try {
            av("SetAVTransportURI", "CurrentURI" to url, "CurrentURIMetaData" to metadata)
        } catch (error: Dlna.SoapException) {
            // Some TVs refuse a new address while playing (UPnP 701/705): stop first.
            runCatching { av("Stop") }
            av("SetAVTransportURI", "CurrentURI" to url, "CurrentURIMetaData" to metadata)
        }
    }

    override suspend fun play() { av("Play", "Speed" to "1") }
    override suspend fun pause() { av("Pause") }

    override suspend fun seek(positionMs: Long) {
        val current = item ?: return
        if (current.media.streamUrl != null) load(current, positionMs)
        else av("Seek", "Unit" to "REL_TIME", "Target" to Dlna.formatTime(positionMs))
    }

    override suspend fun stop() { runCatching { av("Stop") } }

    override suspend fun status(): RemoteStatus {
        val duration = item?.media?.durationMs ?: 0
        val transport = Dlna.tag(av("GetTransportInfo"), "CurrentTransportState").orEmpty()
        val position = av("GetPositionInfo")
        val relative = Dlna.parseTime(Dlna.tag(position, "RelTime")) ?: 0
        val trackDuration = Dlna.parseTime(Dlna.tag(position, "TrackDuration"))?.takeIf { it > 0 }
        val now = offsetMs + relative
        if (transport == "PLAYING" || transport == "PAUSED_PLAYBACK") { sawPlaying = true; loadingUntil = 0; if (relative > 0) lastPositionMs = now }
        // Some TVs still report where they stopped; the last poll may be up to a second older than that.
        else if (sawPlaying && relative > 0) lastPositionMs = maxOf(lastPositionMs, now)
        val total = if (duration > 0) duration else trackDuration?.plus(offsetMs) ?: 0
        val loading = System.currentTimeMillis() < loadingUntil
        val state = when (transport) {
            "PLAYING" -> RemoteState.PLAYING
            "PAUSED_PLAYBACK", "PAUSED_RECORDING" -> RemoteState.PAUSED
            "TRANSITIONING" -> RemoteState.BUFFERING
            else -> when {
                !sawPlaying && loading -> RemoteState.LOADING
                // Within the last 30 s, or past it: the episode finished (the joined stream ends early by a segment).
                sawPlaying && total > 0 && lastPositionMs >= total - 30_000 -> RemoteState.ENDED
                sawPlaying -> RemoteState.STOPPED
                else -> RemoteState.ERROR
            }
        }
        return RemoteStatus(state, if (state == RemoteState.ENDED) total else if (relative > 0) now else lastPositionMs, total,
            if (state == RemoteState.ERROR) "The TV did not start the video" else null)
    }

    override suspend fun volume(): Int? = renderer.renderingControlUrl?.let { url ->
        runCatching {
            Dlna.tag(Dlna.call(url, Dlna.RENDERING_CONTROL, "GetVolume", listOf("InstanceID" to "0", "Channel" to "Master")), "CurrentVolume")?.toIntOrNull()
        }.getOrNull()
    }

    override suspend fun setVolume(percent: Int) {
        val url = renderer.renderingControlUrl ?: return
        Dlna.call(url, Dlna.RENDERING_CONTROL, "SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to percent.coerceIn(0, 100).toString()))
    }

    override suspend fun disconnect() { stop() }
}
