package com.animeorbit.app.site

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream

/** WitAnime's address. It has moved before (witanime.you -> witanime.site). */
object Site {
    const val ORIGIN = "https://witanime.site"
    fun isSite(url: String): Boolean = url == ORIGIN || url.startsWith("$ORIGIN/")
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
