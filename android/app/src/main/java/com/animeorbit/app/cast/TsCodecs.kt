package com.animeorbit.app.cast

import java.io.ByteArrayOutputStream

/**
 * The codecs of an MPEG-TS segment, as an HLS CODECS attribute.
 *
 * Tested 8 Dec 2026: the site's playlists name no codecs, so the Cast
 * receiver guessed baseline H.264 and an Android TV played the sound of a
 * 1080p High-profile stream over a black screen. The relay probes the first
 * segment and states the real codecs in the playlist it gives the TV.
 */
object TsCodecs {
    private const val PACKET = 188
    private const val H264 = 0x1b
    private const val AAC = 0x0f
    private val profiles = setOf(66, 77, 88, 100, 110, 122, 144, 244)

    /** For example `avc1.640028,mp4a.40.2`; null when the segment is not H.264 with AAC audio. */
    fun probe(data: ByteArray, start: Int = TsAlign.syncOffset(data)): String? {
        val payloads = HashMap<Int, ByteArrayOutputStream>()
        var pmtPid = -1
        val types = HashMap<Int, Int>()
        var offset = start
        while (offset + PACKET <= data.size) {
            if (data[offset].toInt() != 0x47) break
            val pid = ((data[offset + 1].toInt() and 0x1f) shl 8) or (data[offset + 2].toInt() and 0xff)
            val unitStart = data[offset + 1].toInt() and 0x40 != 0
            val adaptation = (data[offset + 3].toInt() shr 4) and 0x03
            var payload = offset + 4
            if (adaptation == 2 || adaptation == 0) { offset += PACKET; continue }
            if (adaptation == 3) payload += 1 + (data[offset + 4].toInt() and 0xff)
            val end = offset + PACKET
            if (payload < end) {
                when {
                    pid == 0 && unitStart && pmtPid < 0 -> pmtPid = pat(data, payload, end)
                    pid == pmtPid && unitStart && types.isEmpty() -> pmt(data, payload, end, types)
                    types[pid] == H264 || types[pid] == AAC -> payloads.getOrPut(pid) { ByteArrayOutputStream() }.write(data, payload, end - payload)
                }
            }
            offset += PACKET
        }
        val videoPid = types.entries.firstOrNull { it.value == H264 }?.key ?: return null
        val audioPid = types.entries.firstOrNull { it.value == AAC }?.key ?: return null
        val video = payloads[videoPid]?.toByteArray()?.let(::avc) ?: return null
        val audio = payloads[audioPid]?.toByteArray()?.let(::aac) ?: return null
        return "$video,$audio"
    }

    private fun pat(data: ByteArray, from: Int, end: Int): Int {
        val table = from + 1 + (data[from].toInt() and 0xff)
        val sectionEnd = minOf(end, table + 3 + (((data[table + 1].toInt() and 0x0f) shl 8) or (data[table + 2].toInt() and 0xff)) - 4)
        var entry = table + 8
        while (entry + 4 <= sectionEnd) {
            val program = ((data[entry].toInt() and 0xff) shl 8) or (data[entry + 1].toInt() and 0xff)
            val pid = ((data[entry + 2].toInt() and 0x1f) shl 8) or (data[entry + 3].toInt() and 0xff)
            if (program != 0) return pid
            entry += 4
        }
        return -1
    }

    private fun pmt(data: ByteArray, from: Int, end: Int, types: MutableMap<Int, Int>) {
        val table = from + 1 + (data[from].toInt() and 0xff)
        val sectionEnd = minOf(end, table + 3 + (((data[table + 1].toInt() and 0x0f) shl 8) or (data[table + 2].toInt() and 0xff)) - 4)
        val infoLength = ((data[table + 10].toInt() and 0x0f) shl 8) or (data[table + 11].toInt() and 0xff)
        var entry = table + 12 + infoLength
        while (entry + 5 <= sectionEnd) {
            val type = data[entry].toInt() and 0xff
            val pid = ((data[entry + 1].toInt() and 0x1f) shl 8) or (data[entry + 2].toInt() and 0xff)
            types[pid] = type
            entry += 5 + (((data[entry + 3].toInt() and 0x0f) shl 8) or (data[entry + 4].toInt() and 0xff))
        }
    }

    /** The H.264 profile, constraints and level from the first sequence parameter set. */
    fun avc(stream: ByteArray): String? {
        for (i in 0 until stream.size - 7) {
            if (stream[i].toInt() != 0 || stream[i + 1].toInt() != 0 || stream[i + 2].toInt() != 1) continue
            if (stream[i + 3].toInt() and 0x1f != 7) continue
            val profile = stream[i + 4].toInt() and 0xff
            val level = stream[i + 6].toInt() and 0xff
            if (profile in profiles && level in 9..62) return "avc1.%02x%02x%02x".format(profile, stream[i + 5].toInt() and 0xff, level)
        }
        return null
    }

    /** The AAC object type from the first ADTS header followed by another one. */
    fun aac(stream: ByteArray): String? {
        for (i in 0 until stream.size - 7) {
            if (!adts(stream, i)) continue
            val frame = ((stream[i + 3].toInt() and 0x03) shl 11) or ((stream[i + 4].toInt() and 0xff) shl 3) or ((stream[i + 5].toInt() and 0xff) shr 5)
            if (frame < 7 || (i + frame + 1 < stream.size && !adts(stream, i + frame))) continue
            return "mp4a.40.${((stream[i + 2].toInt() and 0xff) shr 6) + 1}"
        }
        return null
    }

    private fun adts(stream: ByteArray, i: Int) =
        stream[i].toInt() and 0xff == 0xff && stream[i + 1].toInt() and 0xf6 == 0xf0 && ((stream[i + 2].toInt() shr 2) and 0x0f) <= 11
}
