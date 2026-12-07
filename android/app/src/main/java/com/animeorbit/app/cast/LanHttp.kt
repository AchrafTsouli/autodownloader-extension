package com.animeorbit.app.cast

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * A minimal HTTP/1.1 client for TVs on the home network (UPnP descriptions
 * and SOAP control). TVs only speak plain HTTP, which the app's network
 * security policy refuses for everything else; this client is limited to
 * private (LAN) addresses so that exception stays narrow.
 */
object LanHttp {
    data class Response(val status: Int, val headers: Map<String, String>, val body: String) {
        fun header(name: String) = headers[name.lowercase()]
    }

    private const val MAX_BODY = 2 * 1024 * 1024

    fun isLanAddress(address: InetAddress): Boolean =
        address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress ||
            // IPv6 unique local addresses (fc00::/7).
            (address.address.size == 16 && (address.address[0].toInt() and 0xFE) == 0xFC)

    fun get(url: String, timeoutMs: Int = 4_000): Response = request("GET", url, emptyMap(), null, timeoutMs)

    fun request(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int = 6_000): Response {
        val uri = URI(url)
        require(uri.scheme == "http") { "TVs are reached over http" }
        val host = uri.host ?: throw IOException("No host in $url")
        val address = InetAddress.getByName(host)
        if (!isLanAddress(address)) throw IOException("$host is not on the home network")
        val port = if (uri.port > 0) uri.port else 80
        val path = (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
        val payload = body?.toByteArray(Charsets.UTF_8)
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val head = StringBuilder()
                .append("$method $path HTTP/1.1\r\n")
                .append("Host: ${if (uri.port > 0) "$host:$port" else host}\r\n")
                .append("Connection: close\r\n")
                .append("User-Agent: AnimeOrbit/1.0 UPnP/1.0 DLNADOC/1.50\r\n")
            headers.forEach { (name, value) -> head.append("$name: $value\r\n") }
            if (payload != null) head.append("Content-Length: ${payload.size}\r\n")
            head.append("\r\n")
            val output = socket.getOutputStream()
            output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (payload != null) output.write(payload)
            output.flush()
            return readResponse(socket.getInputStream())
        }
    }

    /** Parses a whole response: status line, headers, then a sized, chunked or close-delimited body. */
    fun readResponse(input: InputStream): Response {
        val statusLine = readLine(input) ?: throw IOException("Empty response")
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Bad status line: $statusLine")
        val headers = readHeaders(input)
        val bytes = ByteArrayOutputStream()
        val length = headers["content-length"]?.trim()?.toLongOrNull()
        when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> {
                while (true) {
                    val size = readLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: break
                    if (size == 0) break
                    copy(input, bytes, size.toLong())
                    readLine(input)
                }
            }
            length != null -> copy(input, bytes, length)
            else -> copy(input, bytes, Long.MAX_VALUE)
        }
        val charset = Regex("charset=\"?([\\w-]+)", RegexOption.IGNORE_CASE).find(headers["content-type"].orEmpty())?.groupValues?.get(1)
        val text = runCatching { bytes.toString(charset ?: "UTF-8") }.getOrElse { bytes.toString("UTF-8") }
        return Response(status, headers, text)
    }

    fun readHeaders(input: InputStream): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return headers
    }

    /** One CRLF (or LF) terminated ASCII line, without the terminator; null at end of stream. */
    fun readLine(input: InputStream, limit: Int = 16 * 1024): String? {
        val line = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte < 0) return if (line.isEmpty()) null else line.toString()
            if (byte == '\n'.code) return line.toString().removeSuffix("\r")
            line.append(byte.toChar())
            if (line.length > limit) throw IOException("Header line too long")
        }
    }

    private fun copy(input: InputStream, output: ByteArrayOutputStream, count: Long) {
        val buffer = ByteArray(8192)
        var left = count
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            left -= read
            if (output.size() > MAX_BODY) throw IOException("Response too large")
        }
    }
}
