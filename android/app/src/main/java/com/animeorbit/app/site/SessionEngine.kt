package com.animeorbit.app.site

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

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

/**
 * WitAnime's JSON endpoints (episode sources, search suggestions, new
 * episodes, stream and download tokens) only answer a real browser: tested,
 * the same request from OkHttp returns 404 even with copied cookies. This
 * class keeps one hidden WebView on witanime.site and runs `fetch` inside it.
 * Calls run one at a time.
 */
class SessionEngine(context: Context) {
    val webView: WebView = WebView(context)
    val userAgent: String
    private val mutex = Mutex()
    private var pageReady = CompletableDeferred<Unit>()
    @Volatile private var currentPage: String? = null
    private val slot = newSlot()

    @Volatile private var requestListener: ((WebResourceRequest) -> Unit)? = null
    @Volatile private var lastFrameDocument: String? = null
    /** Receives the full address (with `#key`) of host frames that report it, see [REPORT_FRAME]. */
    @Volatile private var frameListener: ((String) -> Unit)? = null
    /** Stream tokens whose host says the file was removed: not worth opening in the web player either. */
    private val gone = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    fun isGone(token: String) = token in gone
    private val referrers = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The referrer policy the site gave this stream token (no-referrer unless it said otherwise). */
    fun referrerPolicy(token: String) = referrers[token] ?: "no-referrer"

    init {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        configureWebView(webView)
        // Host players run muted inside the hidden frame; some only load their stream once playing.
        webView.settings.mediaPlaybackRequiresUserGesture = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, PRESS_PLAY, setOf("*"))
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                // A MEGA player's key is after '#', which never appears in requests: the frame reports its address.
                WebViewCompat.addWebMessageListener(webView, "orbitFrame", setOf("*")) { _, message, _, _, _ ->
                    message.data?.let { href -> frameListener?.invoke(href) }
                }
                WebViewCompat.addDocumentStartJavaScript(webView, REPORT_FRAME, setOf("*"))
            }
        }
        userAgent = webView.settings.userAgentString
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (AdBlock.isBlocked(request.url)) return AdBlock.emptyResponse()
                val accept = request.requestHeaders["Accept"].orEmpty()
                if (!request.isForMainFrame && accept.contains("text/html")) lastFrameDocument = request.url.toString()
                requestListener?.invoke(request)
                return null
            }

            // The engine never leaves WitAnime, whatever an ad script tries.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !Site.isSite(request.url.toString())

            override fun onPageFinished(view: WebView, url: String) {
                Log.d(TAG, "engine page: $url")
                if (Site.isSite(url)) pageReady.complete(Unit)
            }
        }
    }

    /** Episode servers (`players`) and download hosts (`downloads`). */
    suspend fun sources(episode: EpisodeRef): List<SiteSource> = mutex.withLock {
        // Tested: the server returns empty lists unless this episode's page
        // was opened in the same session, so the engine visits it first.
        openPage(Site.ORIGIN + episode.path)
        val response = request("${episode.path}/sources", "POST")
        if (response.status != 200) error("Could not load servers (HTTP ${response.status})")
        parseSources(response.body)
    }

    /** Prepares a stream token, as the site's player does before mounting its iframe. Returns the iframe sandbox value. */
    suspend fun prepareStream(token: String): Any? = mutex.withLock { prepareStreamUnlocked(token) }

    /**
     * Opens the stream gate in a hidden iframe, exactly like the site, and
     * waits for the host player to request its video (.m3u8 or .mp4).
     * Returns null when the host loads nothing within [timeoutMs].
     */
    suspend fun resolveStream(token: String, timeoutMs: Long = 20_000, maxHeight: Int = 1080): CapturedStream? = mutex.withLock {
        val sandbox = prepareStreamUnlocked(token)
        val found = CompletableDeferred<CapturedStream>()
        val embed = CompletableDeferred<String>()
        val candidates = java.util.concurrent.CopyOnWriteArrayList<CapturedStream>()
        lastFrameDocument = null
        // videa and MEGA players never request a plain video: their own address is enough (see HostStreams).
        frameListener = { href ->
            Log.d(TAG, "frame reports: ${href.substringBefore('#').take(160)}")
            if (HostStreams.handles(href) && !embed.isCompleted) embed.complete(href)
        }
        requestListener = { request ->
            val url = request.url.toString()
            if (!request.isForMainFrame && request.requestHeaders["Accept"].orEmpty().contains("text/html")) {
                Log.d(TAG, "player frame: ${url.substringBefore('#').take(160)}")
                // MEGA needs its #key, which only the frame itself reports (frameListener).
                if (HostStreams.handles(url) && !HostStreams.isMegaFrame(url) && !embed.isCompleted) embed.complete(url)
            }
            if (!request.isForMainFrame && HostStreams.isVideaPlayer(url) && !embed.isCompleted) embed.complete(url)
            if (STREAM.containsMatchIn(url) && !AdBlock.isBlocked(request.url)) {
                candidates += CapturedStream(url, request.requestHeaders.orEmpty(), lastFrameDocument)
                if (!found.isCompleted) found.complete(candidates.first())
            }
        }
        val frameId = "${slot}_f"
        webView.evaluate(
            """
            (function(){var old=document.getElementById('$frameId');if(old)old.remove();
            var f=document.createElement('iframe');f.id='$frameId';f.src='/watch/stream-gate/$token';
            ${sandboxJs(sandbox)}
            f.setAttribute('referrerpolicy','${referrerPolicy(token)}');f.setAttribute('allow','autoplay; fullscreen');
            f.style.cssText='position:fixed;left:0;top:0;width:320px;height:180px;opacity:0;pointer-events:none';
            document.body.appendChild(f);return 1;})()
            """.trimIndent()
        )
        try {
            val started = System.currentTimeMillis()
            val race = withTimeoutOrNull(timeoutMs) {
                kotlinx.coroutines.selects.select<Any> {
                    found.onAwait { it }
                    embed.onAwait { it }
                }
            }
            if (race is String) {
                val read = withContext(Dispatchers.IO) {
                    runCatching { HostStreams.resolve(race, userAgent, maxHeight) }.onFailure {
                        Log.w(TAG, "could not read ${race.substringBefore('#')}: $it")
                        if (it is HostGone) gone += token
                    }.getOrNull()
                }
                Log.d(TAG, "host player ${race.substringBefore('#')} -> ${read?.url?.take(80)}")
                if (read != null) return@withLock read
                if (token in gone) return@withLock null
            }
            val first = (race as? CapturedStream)
                ?: withTimeoutOrNull((timeoutMs - (System.currentTimeMillis() - started)).coerceAtLeast(1)) { found.await() }
            // A disguised playlist (master.txt) is often followed by the real .m3u8: give it 2 s.
            if (first != null && !first.url.contains(".m3u8", true)) {
                withTimeoutOrNull(2_000) { while (candidates.none { it.url.contains(".m3u8", true) }) kotlinx.coroutines.delay(100) }
            }
            val chosen = candidates.firstOrNull { it.url.contains(".m3u8", true) } ?: first
            // Nothing played in the frame: read the last player page's HTML for its video, as a last try.
            (chosen ?: lastFrameDocument?.takeIf { !Site.isSite(it) && !HostStreams.isMegaFrame(it) }?.let { page ->
                withContext(Dispatchers.IO) {
                    runCatching { EmbedHosts.Page.resolve(page, userAgent) }.onFailure {
                        Log.w(TAG, "could not read $page: $it")
                        if (it is HostGone) gone += token
                    }.getOrNull()
                }.also { Log.d(TAG, "player page ${page.take(120)} -> ${it?.url?.take(80)}") }
            }).also { Log.d(TAG, "stream: ${it?.url}") }
        } finally {
            requestListener = null
            frameListener = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                webView.evaluate("(function(){var f=document.getElementById('$frameId');if(f)f.remove();return 1;})()")
            }
        }
    }

    private suspend fun prepareStreamUnlocked(token: String): Any? {
        require(TOKEN.matches(token)) { "Invalid token" }
        val response = request("/watch/stream-source/$token", "POST")
        if (response.status != 200) error("Could not open this server (HTTP ${response.status})")
        val json = JSONObject(response.body)
        // The site names the frame's referrer policy per server (its own rule: no-referrer or origin).
        json.optString("referrerPolicy").takeIf { it == "origin" || it == "no-referrer" }?.let { referrers[token] = it }
        return json.opt("sandbox")
    }

    /** Loads [url] in the engine unless it is already there. */
    private suspend fun openPage(url: String) {
        if (currentPage == url && pageReady.isCompleted) return
        currentPage = url
        pageReady = CompletableDeferred()
        withContext(Dispatchers.Main) { webView.loadUrl(url) }
        withTimeout(45_000) { pageReady.await() }
    }

    /**
     * 404 or 419 means the page's session expired; 0 means the request never
     * got through, typically because the page was loaded while offline and is
     * now an error page. Either way: reload the page once and retry, like the
     * site's player does.
     */
    private suspend fun request(path: String, method: String): SiteResponse {
        // Also covers a changed site address: a page on the old address is reopened on the new one.
        if (currentPage?.let(Site::isSite) != true) openPage("${Site.ORIGIN}/")
        withTimeout(45_000) { pageReady.await() }
        var response = webView.siteFetch(slot, path, method)
        if (response.status == 0 || response.status == 404 || response.status == 419) {
            Log.d(TAG, "$method $path -> ${response.status}, reloading the session page")
            val page = currentPage?.takeIf(Site::isSite) ?: "${Site.ORIGIN}/"
            currentPage = null
            openPage(page)
            response = webView.siteFetch(slot, path, method)
        }
        if (response.status == 429) {
            // The site limits how fast players are opened: wait a little and try once more.
            Log.d(TAG, "$method $path -> 429, waiting")
            delay(4_000)
            response = webView.siteFetch(slot, path, method)
        }
        Log.d(TAG, "$method $path -> ${response.status}")
        return response
    }

    companion object {
        private const val TAG = "AnimeOrbit"
        val TOKEN = Regex("^[a-f0-9]{64}$")

        /** Playlists, MP4 files, and Google's progressive `videoplayback` addresses (Drive). */
        private val STREAM = Regex("""\.(m3u8|mp4)(\?|$)|/master\.txt(\?|$)|/videoplayback\?""", RegexOption.IGNORE_CASE)

        /**
         * Runs at document start in every frame of the engine. In a host
         * player's frame (never the WitAnime page itself) it presses play,
         * muted, for up to 20 s, because some players (hgcloud on movies,
         * tested) request their playlist only once playing. Players that only
         * build their video after a click (Google Drive) get their visible
         * play button clicked a few times.
         */
        private const val PRESS_PLAY = """
            (function(){if(window.top===window)return;var n=0;var t=setInterval(function(){n++;
            try{if(window.jwplayer){var p=window.jwplayer();if(p&&p.getState&&p.getState()!=='playing'){p.setMute(true);p.play();}}
            var v=document.querySelector('video');if(v&&v.paused){v.muted=true;var r=v.play();if(r&&r.catch)r.catch(function(){});}
            if(!(v&&!v.paused)&&(n===3||n===8||n===16)){var b=[].slice.call(document.querySelectorAll('button,[role=button],div,span,a')).filter(function(e){
              var s=((e.getAttribute('aria-label')||'')+' '+(e.title||'')+' '+(typeof e.className==='string'?e.className:'')).toLowerCase();
              return e.offsetParent!==null&&/(^|[\s_-])(play|big-play|play-button|playbutton)([\s_-]|$)|تشغيل/.test(s);});if(b[0])b[0].click();}}catch(e){}
            if(n>40)clearInterval(t);},500);})();
        """
        /** In every player frame: tells the engine the frame's full address (redirects and MEGA's #key included). */
        private const val REPORT_FRAME = """
            (function(){try{if(window.top!==window&&/^https?:$/.test(location.protocol)&&window.orbitFrame)
            orbitFrame.postMessage(location.href);}catch(e){}})();
        """
        private const val DEFAULT_SANDBOX = "allow-scripts allow-same-origin allow-presentation allow-forms allow-orientation-lock"
        private val SANDBOX_VALUE = Regex("^[a-z][a-z -]*$", RegexOption.IGNORE_CASE)

        private fun sandboxValue(sandbox: Any?): String? = when (sandbox) {
            false -> null
            is String -> if (SANDBOX_VALUE.matches(sandbox)) sandbox else DEFAULT_SANDBOX
            else -> DEFAULT_SANDBOX
        }

        /** The site's rule: `false` = no sandbox, a string = that sandbox, anything else = its default. */
        fun sandboxJs(sandbox: Any?): String = sandboxValue(sandbox)?.let { "f.setAttribute('sandbox','$it');" }.orEmpty()

        fun sandboxAttr(sandbox: Any?): String = sandboxValue(sandbox)?.let { "sandbox=\"$it\"" }.orEmpty()
    }
}
