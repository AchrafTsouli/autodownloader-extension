package com.animeorbit.app.site

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebView
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream

/**
 * WitAnime's address. It has moved before (witanime.you -> witanime.site), so
 * it is a setting (Settings > Site) rather than a constant. OrbitApp applies the
 * saved value at startup; everything reads [ORIGIN] at call time.
 */
object Site {
    const val DEFAULT_ORIGIN = "https://witanime.site"

    @Volatile
    private var origin: String = DEFAULT_ORIGIN

    val ORIGIN: String get() = origin

    /** Switches every request, WebView and link to [value] (already normalized). */
    fun use(value: String) { origin = normalizeOrigin(value) ?: DEFAULT_ORIGIN }

    fun isSite(url: String): Boolean { val o = origin; return url == o || url.startsWith("$o/") }

    /**
     * "witanime.example", "https://witanime.example/anime/x" -> "https://witanime.example".
     * Only https addresses with a host name are accepted; null otherwise.
     */
    fun normalizeOrigin(input: String): String? {
        val text = input.trim().let { if ("://" in it) it else "https://$it" }
        val url = text.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || '.' !in url.host || url.host.length > 253) return null
        return "https://${url.host}" + if (url.port != 443) ":${url.port}" else ""
    }

    /** Rewrites a stored address (poster, page) from the [old] site address to the current one. */
    fun migrate(url: String, old: String): String =
        if (old != origin && (url == old || url.startsWith("$old/"))) origin + url.removePrefix(old) else url
}

/** Ad and tracker hosts seen on WitAnime pages and host players (23 Nov 2026). */
object AdBlock {
    private val hosts = listOf(
        "wingsmob.com", "sleeklyyallaer.com", "a-ads.com", "googletagmanager.com",
        "google-analytics.com", "doubleclick.net", "googlesyndication.com", "gemius.pl"
    )

    fun isBlocked(url: Uri): Boolean {
        val host = url.host ?: return false
        return hosts.any { host == it || host.endsWith(".$it") }
    }

    fun emptyResponse() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
}

/**
 * Settings shared by every WebView in the app. No JavaScript interface is
 * added: the site looks for app bridges (React Native, Flutter, Cordova...).
 * Pop-ups and new windows are refused, so ad overlays cannot open anything.
 */
@SuppressLint("SetJavaScriptEnabled")
fun configureWebView(webView: WebView, autoplay: Boolean = false) {
    with(webView.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = !autoplay
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(true)
    }
    webView.webChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean = false
    }
}
