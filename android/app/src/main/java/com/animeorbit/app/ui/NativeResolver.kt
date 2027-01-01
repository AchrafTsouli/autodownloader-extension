package com.animeorbit.app.ui

import android.util.Log
import android.webkit.*
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.animeorbit.app.data.Settings
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.site.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class ResolverPhase { LoadingSources, AwaitingTap, Challenge, Connecting, Idle }

private sealed interface AttemptResult {
    data class Success(val stream: CapturedStream) : AttemptResult
    data class Gone(val message: String) : AttemptResult
    data class Rejected(val stale: Boolean) : AttemptResult
    data class Failed(val message: String) : AttemptResult
}

/**
 * Resolves WitAnime streaming servers into direct media streams for ExoPlayer.
 *
 * Stays mounted for the current episode so a single user tap authorizes the
 * episode page, while server fallbacks and manual server switches reuse the
 * active page without reloading or asking for another tap. The host player
 * iframe is torn down immediately once its stream is handed to ExoPlayer.
 */
@Composable
internal fun NativeResolver(
    ref: EpisodeRef,
    settings: Settings,
    active: Boolean,
    target: SiteSource?,
    requestSeq: Int,
    playLabel: String,
    rtl: Boolean,
    onSources: (List<SiteSource>) -> Unit,
    onSelected: (SiteSource) -> Unit,
    onPhase: (ResolverPhase) -> Unit,
    onStream: (CapturedStream, SiteSource) -> Unit,
    onFailure: (reason: String, source: SiteSource?, gone: Boolean, stale: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val url = Site.ORIGIN + ref.path
    val scope = rememberCoroutineScope()
    val maxHeight = PlaybackPolicy.height(settings.quality).takeIf { it in 1..2160 } ?: 1080
    val currentSettings by rememberUpdatedState(settings)
    val currentOnSources by rememberUpdatedState(onSources)
    val currentOnSelected by rememberUpdatedState(onSelected)
    val currentOnPhase by rememberUpdatedState(onPhase)
    val currentOnStream by rememberUpdatedState(onStream)
    val currentOnFailure by rememberUpdatedState(onFailure)

    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf<List<SiteSource>>(emptyList()) }
    var activated by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(ResolverPhase.LoadingSources) }

    fun setPhase(next: ResolverPhase) {
        if (phase != next) {
            phase = next
            currentOnPhase(next)
        }
    }

    val state = remember {
        object {
            val disposed = AtomicBoolean(false)
            val attemptSeq = AtomicInteger(0)
            @Volatile var outcome: CompletableDeferred<AttemptResult>? = null
            @Volatile var tapSignal: CompletableDeferred<Unit>? = null
            @Volatile var gateEntered = AtomicBoolean(false)
            @Volatile var inChallenge = AtomicBoolean(false)
            @Volatile var lastFrameDocument: String? = null
            @Volatile var candidates = CopyOnWriteArrayList<CapturedStream>()
            @Volatile var agent: String = ""
            @Volatile var heightCap: Int = 1080

            fun resolveHostUrl(address: String, myOutcome: CompletableDeferred<AttemptResult>) {
                val cap = heightCap
                val ua = agent
                scope.launch(Dispatchers.IO) {
                    val result = try {
                        HostStreams.resolve(address, ua, cap)?.let { AttemptResult.Success(it) }
                    } catch (e: HostGone) {
                        AttemptResult.Gone(e.message ?: "File removed")
                    } catch (e: Exception) {
                        Log.w(TAG, "host resolve failed ${address.substringBefore('#')}: $e")
                        null
                    }
                    if (result != null && outcome === myOutcome) myOutcome.complete(result)
                }
            }
        }
    }
    state.heightCap = maxHeight

    // Initial page load -> wait for Alpine sources to load.
    LaunchedEffect(webView, pageReady) {
        val view = webView ?: return@LaunchedEffect
        if (pageReady) return@LaunchedEffect
        setPhase(ResolverPhase.LoadingSources)
        val loaded = view.readPlayerSources(state.disposed)
        if (state.disposed.get()) return@LaunchedEffect
        if (loaded.isEmpty()) {
            setPhase(ResolverPhase.Idle)
            currentOnFailure("Could not load servers. Check your connection and retry.", null, false, true)
            return@LaunchedEffect
        }
        sources = loaded
        currentOnSources(loaded)
        pageReady = true
    }

    // Active resolution loop: handles initial tap, server switching, and automatic fallback.
    LaunchedEffect(pageReady, active, target, requestSeq) {
        val view = webView ?: return@LaunchedEffect
        if (!active) {
            state.outcome = null
            setPhase(ResolverPhase.Idle)
            view.clearHostFrame()
            return@LaunchedEffect
        }
        if (!pageReady) return@LaunchedEffect

        val ordered = PlaybackPolicy.ordered(sources, currentSettings)
        val source = target?.let { wanted ->
            sources.firstOrNull { it.token == wanted.token }
                ?: ordered.firstOrNull { it.copy(token = wanted.token) == wanted }
        } ?: ordered.firstOrNull()
        if (source == null) {
            setPhase(ResolverPhase.Idle)
            currentOnFailure("No matching server available", null, false, false)
            return@LaunchedEffect
        }
        currentOnSelected(source)

        // Arm the attempt BEFORE mounting the Play button or calling resolveAndMount
        // so there is zero race window if stream-gate fires immediately after tap.
        val myAttempt = state.attemptSeq.incrementAndGet()
        val myOutcome = CompletableDeferred<AttemptResult>()
        val myGate = AtomicBoolean(false)
        val myCandidates = CopyOnWriteArrayList<CapturedStream>()
        state.gateEntered = myGate
        state.candidates = myCandidates
        state.lastFrameDocument = null
        state.outcome = myOutcome

        try {
            view.clearHostFrame()
            if (!activated) {
                val ok = view.prepareTapButton(source, playLabel, rtl, OrbitPalette.byId(currentSettings.themePalette).hexLabel)
                if (!ok) {
                    currentOnFailure("Server unavailable", source, false, false)
                    return@LaunchedEffect
                }
                setPhase(ResolverPhase.AwaitingTap)
                // Wait for the user's real tap on the Play button (instant via WebMessage, with DOM poll fallback).
                val tapped = CompletableDeferred<Unit>()
                state.tapSignal = tapped
                try {
                    while (isActive && !state.disposed.get() && !tapped.isCompleted && !myGate.get() && !myOutcome.isCompleted) {
                        withTimeoutOrNull(120) { tapped.await() }
                        if (tapped.isCompleted || myGate.get() || myOutcome.isCompleted) break
                        if (view.evaluate("!!document.getElementById('orbit-start')") != "true") break
                    }
                } finally {
                    if (state.tapSignal === tapped) state.tapSignal = null
                }
                if (!isActive || state.disposed.get()) return@LaunchedEffect
                activated = true
            } else {
                val ok = view.selectAndStart(source)
                if (!ok) {
                    currentOnFailure("Server unavailable", source, false, false)
                    return@LaunchedEffect
                }
            }

            setPhase(ResolverPhase.Connecting)

            // Watchdog + Turnstile detection + last-resort HTML page fallback.
            val monitor = launch {
                var elapsedMs = 0L
                var pageFallbackTried = false
                while (isActive && !myOutcome.isCompleted) {
                    delay(250)
                    val gateOpen = myGate.get()
                    if (!gateOpen) {
                        val hasChallenge = view.evaluate(HAS_TURNSTILE) == "true"
                        state.inChallenge.set(hasChallenge)
                        if (hasChallenge) {
                            setPhase(ResolverPhase.Challenge)
                            continue
                        } else if (phase == ResolverPhase.Challenge) {
                            setPhase(ResolverPhase.Connecting)
                        }
                        val errState = view.evaluate(SOURCE_ERROR_STATE)
                        if (errState.contains("\"error\":true")) {
                            val stale = errState.contains("\"stale\":true")
                            myOutcome.complete(AttemptResult.Rejected(stale))
                            return@launch
                        }
                    } else if (phase == ResolverPhase.Challenge) {
                        state.inChallenge.set(false)
                        setPhase(ResolverPhase.Connecting)
                    }

                    elapsedMs += 250
                    if (!pageFallbackTried && elapsedMs >= 12_000) {
                        pageFallbackTried = true
                        val frameDoc = state.lastFrameDocument
                        if (frameDoc != null && !Site.isSite(frameDoc) && !HostStreams.isMegaFrame(frameDoc)) {
                            launch(Dispatchers.IO) {
                                val fallback = try {
                                    EmbedHosts.Page.resolve(frameDoc, state.agent)?.let { AttemptResult.Success(it) }
                                } catch (e: HostGone) {
                                    AttemptResult.Gone(e.message ?: "File removed")
                                } catch (_: Exception) {
                                    null
                                }
                                if (fallback != null && state.outcome === myOutcome) myOutcome.complete(fallback)
                            }
                        }
                    }
                    if (elapsedMs >= 18_000) {
                        myOutcome.complete(AttemptResult.Failed("${source.label} timed out"))
                        return@launch
                    }
                }
            }

            val result = myOutcome.await()
            monitor.cancel()

            when (result) {
                is AttemptResult.Success -> {
                    Log.d(TAG, "native stream [${source.label}]: ${result.stream.url.take(100)}")
                    setPhase(ResolverPhase.Idle)
                    currentOnStream(result.stream, source)
                }
                is AttemptResult.Gone -> {
                    currentOnFailure(result.message, source, true, false)
                }
                is AttemptResult.Rejected -> {
                    currentOnFailure("Provider declined the stream", source, false, result.stale)
                }
                is AttemptResult.Failed -> {
                    currentOnFailure(result.message, source, false, false)
                }
            }
        } finally {
            if (state.attemptSeq.get() == myAttempt) state.outcome = null
            withContext(NonCancellable) {
                runCatching { view.clearHostFrame() }
            }
        }
    }

    val viewModifier = when (phase) {
        ResolverPhase.AwaitingTap -> modifier.size(180.dp, 52.dp).clip(RoundedCornerShape(26.dp))
        ResolverPhase.Challenge -> modifier.size(320.dp, 120.dp).clip(RoundedCornerShape(12.dp))
        ResolverPhase.Connecting -> modifier.size(320.dp, 180.dp).alpha(0f)
        ResolverPhase.LoadingSources -> modifier.size(180.dp, 52.dp).alpha(0f)
        ResolverPhase.Idle -> modifier.size(1.dp).alpha(0f)
    }

    AndroidView(
        factory = { context ->
            WebView(context).apply {
                val fill = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                layoutParams = android.view.ViewGroup.LayoutParams(fill, fill)
                configureWebView(this, autoplay = true)
                this.settings.loadsImagesAutomatically = false
                this.settings.blockNetworkImage = true
                this.settings.setSupportZoom(false)
                this.settings.builtInZoomControls = false
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                setBackgroundColor(android.graphics.Color.BLACK)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                state.agent = this.settings.userAgentString

                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    WebViewCompat.addDocumentStartJavaScript(this, PRESS_PLAY, setOf("*"))
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                        WebViewCompat.addWebMessageListener(this, "orbitFrame", setOf("*")) { _, message, _, top, _ ->
                            val data = message.data ?: return@addWebMessageListener
                            if (top && data == "__orbit_tapped") {
                                state.tapSignal?.complete(Unit)
                                return@addWebMessageListener
                            }
                            val myOutcome = state.outcome ?: return@addWebMessageListener
                            if (!top && state.gateEntered.get() && data.startsWith("http") && HostStreams.handles(data)) {
                                Log.d(TAG, "frame reports: ${data.substringBefore('#').take(120)}")
                                state.resolveHostUrl(data, myOutcome)
                            }
                        }
                        WebViewCompat.addDocumentStartJavaScript(this, REPORT_FRAME, setOf("*"))
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame && request.url.toString().substringBefore('#') != url

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame && !state.disposed.get() && !pageReady) {
                            scope.launch {
                                setPhase(ResolverPhase.Idle)
                                currentOnFailure(error.description.toString(), null, false, true)
                            }
                        }
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val uri = request.url
                        if (AdBlock.isBlocked(uri)) return AdBlock.emptyResponse()
                        val host = uri.host.orEmpty()
                        if (!request.isForMainFrame && !state.inChallenge.get() && !host.endsWith("challenges.cloudflare.com")) {
                            if (isSkippableAsset(uri, host, request.requestHeaders["Accept"].orEmpty())) {
                                return AdBlock.emptyResponse()
                            }
                        }
                        if (state.disposed.get() || request.isForMainFrame || uri.scheme != "https") return null
                        val myOutcome = state.outcome ?: return null
                        val address = uri.toString()

                        if (address.startsWith(Site.ORIGIN + "/watch/stream-gate/")) {
                            state.gateEntered.set(true)
                            state.lastFrameDocument = null
                            return null
                        }
                        if (!state.gateEntered.get()) return null

                        val accept = request.requestHeaders["Accept"].orEmpty()
                        if (accept.contains("text/html")) {
                            state.lastFrameDocument = address
                            Log.d(TAG, "player frame: ${address.substringBefore('#').take(140)}")
                            if (HostStreams.handles(address) && !HostStreams.isMegaFrame(address)) {
                                state.resolveHostUrl(address, myOutcome)
                            }
                        }
                        if (HostStreams.isVideaPlayer(address)) {
                            state.resolveHostUrl(address, myOutcome)
                        }
                        if (MEDIA.containsMatchIn(address)) {
                            val stream = CapturedStream(address, request.requestHeaders.orEmpty(), state.lastFrameDocument)
                            val list = state.candidates
                            list += stream
                            if (!address.contains("/master.txt", ignoreCase = true)) {
                                if (state.outcome === myOutcome) myOutcome.complete(AttemptResult.Success(stream))
                            } else {
                                scope.launch {
                                    delay(2_000)
                                    val chosen = list.firstOrNull { it.url.contains(".m3u8", true) } ?: stream
                                    if (state.outcome === myOutcome) myOutcome.complete(AttemptResult.Success(chosen))
                                }
                            }
                            return AdBlock.emptyResponse()
                        }
                        return null
                    }
                }
                webView = this
                loadUrl(url)
            }
        },
        onRelease = {
            state.disposed.set(true)
            state.outcome = null
            it.stopLoading()
            it.destroy()
            webView = null
        },
        modifier = viewModifier
    )
}

private const val TAG = "AnimeOrbit"

/** Playlists, MP4 files, and Google's progressive `videoplayback` addresses (Drive). */
private val MEDIA = Regex("""\.(m3u8|mp4)(\?|$)|/master\.txt(\?|$)|/videoplayback\?""", RegexOption.IGNORE_CASE)

private val SKIP_HOSTS = listOf(
    "images.witanime.site", "fonts.googleapis.com", "fonts.gstatic.com",
    "cloudflareinsights.com", "amrox.org"
)
private val SKIP_EXT = Regex("""\.(jpe?g|png|webp|gif|svg|ico|woff2?|ttf|otf)(\?|$)""", RegexOption.IGNORE_CASE)

/** Drops heavy non-functional assets (posters, fonts, icons, site CSS) so episode pages load in ~1 s. */
private fun isSkippableAsset(uri: android.net.Uri, host: String, accept: String): Boolean {
    if (SKIP_HOSTS.any { host == it || host.endsWith(".$it") }) return true
    val path = uri.encodedPath.orEmpty()
    if (SKIP_EXT.containsMatchIn(path)) return true
    if (path.endsWith(".css", ignoreCase = true) && (Site.isSite(uri.toString()) || host.endsWith("yonaplay.net"))) return true
    if (accept.startsWith("image/", ignoreCase = true)) return true
    return false
}

/** Reads the episode's server list from WitAnime's Alpine player component once loaded. */
private suspend fun WebView.readPlayerSources(disposed: AtomicBoolean): List<SiteSource> {
    var retried = false
    repeat(300) {
        if (disposed.get()) return emptyList()
        val raw = evaluate("""
            (function(){
                const frame=document.querySelector('[data-player-frame]');
                const p=frame&&window.Alpine?.${'$'}data(frame);
                if(!p||!p.sourcesLoaded)return null;
                if(p.sourcesError)return {error:true};
                const players={};
                for(const [q,list] of Object.entries(p.players||{}))
                    players[q]=(list||[]).map(({label,version,lang},i)=>({label,version,lang,token:q+'-'+i}));
                return {players};
            })()
        """)
        if (raw != "null") {
            if (raw.contains("\"error\":true")) {
                if (!retried) {
                    retried = true
                    evaluate("(function(){const f=document.querySelector('[data-player-frame]');window.Alpine?.${'$'}data(f)?.retrySources?.();return 1;})()")
                    delay(300)
                    return@repeat
                }
                return emptyList()
            }
            return runCatching { parseSources(raw) }.getOrDefault(emptyList())
        }
        delay(50)
    }
    return emptyList()
}

private const val HAS_TURNSTILE = """(function(){
    const slot=document.querySelector('[data-turnstile-slot]');
    if(!slot||slot.childElementCount===0)return false;
    Object.assign(slot.style,{position:'fixed',inset:'0',display:'flex',alignItems:'center',justifyContent:'center',background:'#000',zIndex:'2147483647',margin:'0'});
    return true;
})()"""

private const val SOURCE_ERROR_STATE = """(function(){
    const f=document.querySelector('[data-player-frame]');
    const p=f&&window.Alpine?.${'$'}data(f);
    return {error:!!p?.sourceError,stale:!!p?.sourceStale};
})()"""

private suspend fun WebView.clearHostFrame() {
    evaluate("""
        (function(){
            const f=document.querySelector('[data-player-frame]');
            if(f) f.querySelectorAll('iframe').forEach(el=>{try{el.src='about:blank';}catch(e){} el.remove();});
            return 1;
        })()
    """)
}

private fun serverSelectionJs(source: SiteSource): String {
    val rawIndex = source.token.substringAfterLast('-').toIntOrNull() ?: -1
    return """
        p.selectedVersion=${JSONObject.quote(source.version)};
        p.selectedLang=${JSONObject.quote(source.lang)};
        p.selectedQuality=${JSONObject.quote(source.quality)};
        const list=p.players[${JSONObject.quote(source.quality)}]||[];
        const exact=${rawIndex}>=0?list[${rawIndex}]:null;
        let idx=exact?p.currentServers.indexOf(exact):-1;
        if(idx<0) idx=p.currentServers.findIndex(s=>s.label===${JSONObject.quote(source.label)});
        if(idx<0) return false;
        p.selectedServer=idx;
    """.trimIndent()
}

/** Selects [source] in Alpine and mounts the centered Play button that captures a genuine user tap. */
private suspend fun WebView.prepareTapButton(source: SiteSource, label: String, rtl: Boolean, accentHex: String): Boolean =
    evaluate("""
        (function(){
            const frame=document.querySelector('[data-player-frame]');
            const p=frame&&window.Alpine?.${'$'}data(frame);
            if(!p)return false;
            ${serverSelectionJs(source)}
            let button=document.getElementById('orbit-start');
            if(!button){
                button=document.createElement('button');
                button.id='orbit-start';
                button.type='button';
                document.body.append(button);
            }
            button.dir=${JSONObject.quote(if (rtl) "rtl" else "ltr")};
            button.textContent=${JSONObject.quote(label)};
            Object.assign(button.style,{
                position:'fixed',inset:'0',width:'100vw',height:'100vh',margin:'0',padding:'0',
                display:'flex',alignItems:'center',justifyContent:'center',
                font:'700 17px system-ui,-apple-system,sans-serif',letterSpacing:'0.3px',
                border:'0',background:'linear-gradient(135deg,'+${JSONObject.quote(accentHex)}+',#f5f2ff)',color:'#120b1f',zIndex:'2147483647'
            });
            document.documentElement.style.overflow='hidden';
            document.body.style.overflow='hidden';
            button.onclick=()=>{
                button.remove();
                try{window.orbitFrame?.postMessage('__orbit_tapped');}catch(e){}
                Object.assign(frame.style,{position:'fixed',inset:'0',width:'100vw',height:'100vh',minHeight:'180px',zIndex:'2147483646'});
                p.playerStart();
            };
            return true;
        })()
    """) == "true"

/** Switches to [source] on an already user-activated page without reloading or asking for another tap. */
private suspend fun WebView.selectAndStart(source: SiteSource): Boolean =
    evaluate("""
        (function(){
            const frame=document.querySelector('[data-player-frame]');
            const p=frame&&window.Alpine?.${'$'}data(frame);
            if(!p)return false;
            ${serverSelectionJs(source)}
            Object.assign(frame.style,{position:'fixed',inset:'0',width:'100vw',height:'100vh',minHeight:'180px',zIndex:'2147483646'});
            if(p.isPlayerLoaded) p.resolveAndMount(); else p.playerStart();
            return true;
        })()
    """) == "true"

/**
 * Runs at document start in every host player frame (never on the WitAnime page itself).
 * Presses play muted so players that delay requesting their HLS/MP4 until playback begins
 * (such as hgcloud's JWPlayer or Google Drive) hand over their stream promptly.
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

/** Reports each host iframe's full address (including MEGA's `#key` and redirects) back to the resolver. */
private const val REPORT_FRAME = """
    (function(){try{if(window.top!==window&&/^https?:$/.test(location.protocol)&&window.orbitFrame)
    orbitFrame.postMessage(location.href);}catch(e){}})();
"""
