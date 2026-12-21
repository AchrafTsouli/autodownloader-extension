package com.animeorbit.app.site

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream

/** Android side of [AdBlock]: WebView requests are checked by their [Uri]. */
fun AdBlock.isBlocked(url: Uri): Boolean = isBlockedHost(url.host)

fun AdBlock.emptyResponse() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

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
