package com.animeorbit.app.cast

import java.net.URI

/**
 * Rewrites an HLS playlist so that every address in it points at the phone's
 * relay instead of the host. The TV then asks the phone for each playlist,
 * key and segment, and the phone fetches it with the headers the host wants.
 *
 * Pure text work, no Android types, so it is unit-tested on the JVM.
 */
object HlsRewrite {
    /** What an address in a playlist is, so the relay serves it with the right type. */
    enum class Kind(val extension: String) { PLAYLIST("m3u8"), SUBTITLE_PLAYLIST("m3u8"), SEGMENT("ts"), FMP4_SEGMENT("m4s"), INIT("mp4"), KEY("key"), SUBTITLE("vtt") }

    /**
     * Saved (offline) episodes keep only the variant and renditions that were
     * downloaded; the TV must not pick one that is not on the phone.
     * Indices count variants, audio and subtitle renditions in playlist order,
     * as Media3's HlsMultivariantPlaylist does.
     */
    data class Keep(val variant: Int, val audio: List<Int>, val subtitles: List<Int>)

    private val uriAttribute = Regex("""URI="([^"]*)"""")

    /**
     * [base] is the address the playlist was loaded from (after redirects).
     * [subtitlePlaylist] marks a subtitle media playlist, whose segments are WebVTT.
     * [register] turns an absolute host address into a relay address.
     */
    fun rewrite(text: String, base: String, keep: Keep? = null, subtitlePlaylist: Boolean = false,
                register: (url: String, kind: Kind) -> String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val fmp4 = lines.any { it.startsWith("#EXT-X-MAP") }
        val out = StringBuilder()
        var variantIndex = -1
        var audioIndex = -1
        var subtitleIndex = -1
        var nextIsVariant = false
        var skipNextUri = false
        for (raw in lines) {
            val line = raw.trim()
            when {
                line.isEmpty() -> continue
                line.startsWith("#EXT-X-STREAM-INF") -> {
                    variantIndex++
                    if (keep != null && keep.variant >= 0 && variantIndex != keep.variant) { skipNextUri = true; continue }
                    nextIsVariant = true
                    out.append(line).append('\n')
                }
                line.startsWith("#EXT-X-I-FRAME-STREAM-INF") -> {
                    // Trick-play playlists are never downloaded, and TVs do not need them.
                    if (keep != null) continue
                    out.append(replaceUri(line, base, Kind.PLAYLIST, register)).append('\n')
                }
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val type = attribute(line, "TYPE")
                    val index = when (type) { "AUDIO" -> ++audioIndex; "SUBTITLES" -> ++subtitleIndex; else -> -1 }
                    if (keep != null && type == "AUDIO" && keep.audio.isNotEmpty() && index !in keep.audio) continue
                    if (keep != null && type == "SUBTITLES" && index !in keep.subtitles) continue
                    out.append(replaceUri(line, base, if (type == "SUBTITLES") Kind.SUBTITLE_PLAYLIST else Kind.PLAYLIST, register)).append('\n')
                }
                line.startsWith("#EXT-X-KEY") || line.startsWith("#EXT-X-SESSION-KEY") ->
                    out.append(if (attribute(line, "METHOD") == "NONE") line else replaceUri(line, base, Kind.KEY, register)).append('\n')
                line.startsWith("#EXT-X-MAP") -> out.append(replaceUri(line, base, Kind.INIT, register)).append('\n')
                line.startsWith("#") -> out.append(line).append('\n')
                else -> {
                    if (skipNextUri) { skipNextUri = false; continue }
                    val kind = when {
                        nextIsVariant -> Kind.PLAYLIST
                        subtitlePlaylist -> Kind.SUBTITLE
                        fmp4 -> Kind.FMP4_SEGMENT
                        else -> Kind.SEGMENT
                    }
                    nextIsVariant = false
                    out.append(register(resolve(base, line), kind)).append('\n')
                }
            }
        }
        return out.toString()
    }

    /** True when [text] is a multivariant (master) playlist. */
    fun isMultivariant(text: String) = text.contains("#EXT-X-STREAM-INF")

    fun looksLikePlaylist(start: ByteArray): Boolean =
        String(start, Charsets.UTF_8).trimStart('﻿', ' ', '\n', '\r', '\t').startsWith("#EXTM3U")

    fun attribute(line: String, name: String): String? =
        Regex("""(?:^|[:,])$name=("([^"]*)"|[^,]*)""").find(line)?.let { it.groupValues[2].ifEmpty { it.groupValues[1] } }

    private fun replaceUri(line: String, base: String, kind: Kind, register: (String, Kind) -> String): String =
        uriAttribute.replace(line) { match -> "URI=\"${register(resolve(base, match.groupValues[1]), kind)}\"" }

    fun resolve(base: String, reference: String): String = try {
        URI(base).resolve(URI(reference.replace(" ", "%20"))).toString()
    } catch (_: Exception) {
        if (reference.contains("://")) reference else base.substringBeforeLast('/') + "/" + reference
    }
}
