package com.animeorbit.app.site

/** A JSON endpoint's answer, as read inside the site's page by a browser engine. */
data class SiteResponse(val status: Int, val body: String)

/** A video stream found in a host player, with the headers it was requested with. */
data class CapturedStream(val url: String, val headers: Map<String, String>, val frameUrl: String?, val progressive: Boolean? = null) {
    /** Tested: hosts disguise HLS playlists (e.g. `master.txt`), so anything but .mp4 is HLS. */
    val isHls get() = progressive?.not() ?: !Regex("""\.mp4(\?|$)|/videoplayback\?""", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /** Headers ExoPlayer must send so the host accepts the request. */
    fun playbackHeaders(): Map<String, String> {
        val keep = headers.filterKeys { it.equals("Referer", true) || it.equals("Origin", true) || it.equals("Cookie", true) }.toMutableMap()
        if (keep.keys.none { it.equals("Referer", true) } && frameUrl != null) keep["Referer"] = frameUrl
        return keep
    }
}
