package com.animeorbit.desktop.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.animeorbit.app.site.AdBlock
import com.animeorbit.app.site.CapturedStream
import com.animeorbit.app.site.EmbedHosts
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.HostGone
import com.animeorbit.app.site.HostStreams
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.SiteResponse
import com.animeorbit.app.site.SiteSource
import com.animeorbit.app.site.parseSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The desktop twin of the Android app's SessionEngine.
 *
 * WitAnime's JSON endpoints (episode sources, stream tokens) only answer a
 * real browser. The desktop app starts Microsoft Edge (or Chrome/Brave) as a
 * normal browser with its own profile, keeps its window off-screen, and
 * drives one tab through the DevTools protocol: `fetch` runs inside the
 * WitAnime page, and host players load in a hidden iframe exactly as on the
 * site, so the app can see which video they request.
 *
 * Tested 21 Dec 2026: Edge's headless mode is refused by the site (404 on
 * /sources), so the browser runs as itself, unmodified.
 */
class EdgeEngine(private val profileDir: File, private val log: (String) -> Unit = {}) {
    @Volatile var userAgent: String = DEFAULT_UA
        private set
    /** Which browser the engine runs (shown in Settings). */
    var browserName by androidx.compose.runtime.mutableStateOf("")
        private set

    private val startLock = Mutex()
    private val mutex = Mutex()
    @Volatile private var cdp: Cdp? = null
    @Volatile private var process: Process? = null
    @Volatile private var page: String? = null
    @Volatile private var pageTarget: String? = null
    @Volatile private var mainFrame: String? = null
    @Volatile private var currentPage: String? = null

    @Volatile private var requestListener: ((url: String, headers: Map<String, String>, document: Boolean) -> Unit)? = null
    @Volatile private var frameListener: ((String) -> Unit)? = null
    @Volatile private var lastFrameDocument: String? = null
    private val frameSessions = CopyOnWriteArrayList<String>()
    /** HTTP status of the last stream gate page (429 when the site wants players opened more slowly). */
    @Volatile private var gateStatus = 0

    private val gone = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val referrers = ConcurrentHashMap<String, String>()

    fun isGone(token: String) = token in gone
    fun referrerPolicy(token: String) = referrers[token] ?: "no-referrer"

    // ---- browser start -------------------------------------------------------

    /** Starts (or reuses) the browser. Safe to call often; only the first call does work. */
    suspend fun start() = startLock.withLock {
        if (cdp?.isOpen == true && page != null) return@withLock
        withContext(Dispatchers.IO) { launch() }
    }

    private suspend fun launch() {
        profileDir.mkdirs()
        val portFile = File(profileDir, "DevToolsActivePort")
        // A browser left over from a crash still has our profile: reuse it rather than start a second one.
        val reused = portFile.takeIf { it.exists() }?.let { runCatching { Cdp.connect(endpoint(portFile)) }.getOrNull() }
        val connection = reused ?: run {
            portFile.delete()
            val exe = findBrowser() ?: throw IOException(
                "Microsoft Edge, Google Chrome or Brave is needed to load WitAnime's servers, and none was found.")
            browserName = exe.nameWithoutExtension
            val command = listOf(
                exe.absolutePath,
                "--remote-debugging-port=0",
                "--user-data-dir=${profileDir.absolutePath}",
                "--no-first-run", "--no-default-browser-check", "--disable-sync",
                "--window-position=-32000,-32000", "--window-size=1024,640",
                "--mute-audio", "--autoplay-policy=no-user-gesture-required",
                "--disable-background-timer-throttling", "--disable-renderer-backgrounding",
                "--disable-backgrounding-occluded-windows", "--disable-features=CalculateNativeWinOcclusion",
                "about:blank"
            )
            log("engine: starting ${exe.absolutePath}")
            process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            withTimeout(30_000) { while (!portFile.exists() || portFile.readLines().size < 2) delay(150) }
            Cdp.connect(endpoint(portFile))
        }
        if (browserName.isEmpty()) browserName = "browser"
        cdp = connection
        connection.onEvent(::event)
        userAgent = connection.call("Browser.getVersion").optString("userAgent").ifEmpty { DEFAULT_UA }
        log("engine: connected${if (reused != null) " (reused)" else ""}, $userAgent")
        connection.call("Target.setDiscoverTargets", JSONObject().put("discover", true))
        // The browser's own start tab is the engine's tab: a tab opened by the protocol can be treated
        // as hidden, and hosts like hgcloud never start their player there (tested 21 Dec 2026).
        val targets = connection.call("Target.getTargets").optJSONArray("targetInfos") ?: JSONArray()
        val pages = (0 until targets.length()).map { targets.getJSONObject(it) }.filter { it.optString("type") == "page" }
        val targetId = pages.firstOrNull()?.optString("targetId")
            ?: connection.call("Target.createTarget", JSONObject().put("url", "about:blank")).getString("targetId")
        pageTarget = targetId
        pages.drop(1).forEach { connection.send("Target.closeTarget", JSONObject().put("targetId", it.optString("targetId"))) }
        connection.call("Target.activateTarget", JSONObject().put("targetId", targetId))
        val session = connection.call("Target.attachToTarget", JSONObject().put("targetId", targetId).put("flatten", true)).getString("sessionId")
        page = session
        connection.call("Page.enable", sessionId = session)
        connection.call("Network.enable", sessionId = session)
        connection.call("Network.setBlockedURLs", JSONObject().put("urls", BLOCKED), sessionId = session)
        if (System.getenv("ORBIT_NO_MAIN_PRESS") == null) connection.call("Page.addScriptToEvaluateOnNewDocument", JSONObject().put("source", PRESS_PLAY), sessionId = session)
        // The engine never leaves WitAnime, whatever an ad script tries.
        connection.call("Fetch.enable", JSONObject().put("patterns", interceptPatterns(mainDocuments = true)), sessionId = session)
        connection.call("Target.setAutoAttach", autoAttach(), sessionId = session)
        mainFrame = connection.call("Page.getFrameTree", sessionId = session).getJSONObject("frameTree").getJSONObject("frame").getString("id")
        currentPage = null
        hideFromTaskbar()
    }

    private fun endpoint(portFile: File): String {
        val (port, path) = portFile.readLines()
        return "ws://127.0.0.1:${port.trim()}${path.trim()}"
    }

    /**
     * Requests the engine stops itself: ad hosts in every frame (Network.setBlockedURLs had no
     * effect in Edge 159, tested 21 Dec 2026) and, in the main tab, documents that would leave the site.
     */
    private fun interceptPatterns(mainDocuments: Boolean): JSONArray {
        val patterns = JSONArray()
        AdBlock.HOSTS.forEach { patterns.put(JSONObject().put("urlPattern", "*$it*").put("requestStage", "Request")) }
        if (mainDocuments) patterns.put(JSONObject().put("resourceType", "Document").put("requestStage", "Request"))
        return patterns
    }

    private fun autoAttach() = JSONObject().put("autoAttach", true).put("waitForDebuggerOnStart", true).put("flatten", true)

    private fun event(method: String, params: JSONObject, sessionId: String?) {
        val connection = cdp ?: return
        when (method) {
            "Target.attachedToTarget" -> {
                val child = params.getString("sessionId")
                val type = params.getJSONObject("targetInfo").optString("type")
                if (type == "iframe") {
                    frameSessions += child
                    connection.send("Network.enable", sessionId = child)
                    connection.send("Network.setBlockedURLs", JSONObject().put("urls", BLOCKED), sessionId = child)
                    // Page events give each frame's full address (MEGA's key is after '#'). The Runtime
                    // domain stays off in player frames: some players stop when they notice it.
                    connection.send("Page.enable", sessionId = child)
                    connection.send("Fetch.enable", JSONObject().put("patterns", interceptPatterns(mainDocuments = false)), sessionId = child)
                    connection.send("Page.addScriptToEvaluateOnNewDocument", JSONObject().put("source", PRESS_PLAY), sessionId = child)
                    connection.send("Target.setAutoAttach", autoAttach(), sessionId = child)
                } else {
                    connection.send("Network.enable", sessionId = child)
                }
                connection.send("Runtime.runIfWaitingForDebugger", sessionId = child)
            }
            "Target.targetCreated" -> {
                val info = params.getJSONObject("targetInfo")
                // Pop-up windows opened by ads.
                if (info.optString("type") == "page" && info.optString("targetId") != pageTarget && pageTarget != null)
                    connection.send("Target.closeTarget", JSONObject().put("targetId", info.optString("targetId")))
            }
            "Fetch.requestPaused" -> {
                val id = params.getString("requestId")
                val url = params.getJSONObject("request").optString("url")
                val leaving = sessionId == page && params.optString("resourceType") == "Document" &&
                    params.optString("frameId") == mainFrame && !Site.isSite(url) && url != "about:blank"
                if (leaving || AdBlock.isBlockedUrl(url)) connection.send("Fetch.failRequest", JSONObject().put("requestId", id).put("errorReason", "Aborted"), sessionId)
                else connection.send("Fetch.continueRequest", JSONObject().put("requestId", id), sessionId)
            }
            "Page.frameNavigated" -> if (sessionId != page) {
                val frame = params.getJSONObject("frame")
                val url = frame.optString("url") + frame.optString("urlFragment")
                if (url.startsWith("http")) frameListener?.invoke(url)
            }
            "Network.requestWillBeSent" -> {
                val request = params.getJSONObject("request")
                val url = request.optString("url")
                val isDocument = params.optString("type") == "Document"
                val isMain = isDocument && sessionId == page && params.optString("frameId") == mainFrame
                if (isMain) return
                if (isDocument) { lastFrameDocument = url; if (DEBUG) log("engine: frame ${url.take(140)}") }
                else if (DEBUG && sessionId != page) log("engine: req [${params.optString("type")}] ${url.take(120)}")
                val headers = request.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty()
                requestListener?.invoke(url, headers, isDocument)
            }
            "Network.responseReceived" -> {
                val response = params.getJSONObject("response")
                if (params.optString("type") == "Document" && response.optString("url").contains("/watch/stream-gate/")) {
                    gateStatus = response.optInt("status")
                    if (DEBUG) log("engine: gate HTTP $gateStatus")
                }
            }
            "Inspector.detached", "Target.detachedFromTarget" -> if (sessionId == null && params.optString("sessionId") == page) page = null
        }
    }

    // ---- the site's API ------------------------------------------------------

    /** Episode servers (`players`) and download hosts (`downloads`). */
    suspend fun sources(episode: EpisodeRef): List<SiteSource> {
        start()
        return mutex.withLock {
            // Tested: the server answers empty lists unless this episode's page was opened in the same session.
            openPage(Site.ORIGIN + episode.path)
            val response = request("${episode.path}/sources", "POST")
            log("engine: sources ${episode.key} -> HTTP ${response.status}")
            if (response.status != 200) error("Could not load servers (HTTP ${response.status})")
            parseSources(response.body)
        }
    }

    /**
     * Opens the stream gate in a hidden iframe, exactly like the site, and
     * waits for the host player to request its video (.m3u8 or .mp4).
     * Returns null when the host loads nothing within [timeoutMs].
     */
    suspend fun resolveStream(token: String, timeoutMs: Long = 20_000, maxHeight: Int = 1080): CapturedStream? {
        start()
        return mutex.withLock { resolveLocked(token, timeoutMs, maxHeight) }
    }

    private suspend fun resolveLocked(token: String, timeoutMs: Long, maxHeight: Int): CapturedStream? {
        val sandbox = prepareStream(token)
        val found = CompletableDeferred<CapturedStream>()
        val embed = CompletableDeferred<String>()
        val candidates = CopyOnWriteArrayList<CapturedStream>()
        lastFrameDocument = null
        // videa and MEGA players never request a plain video: their own address is enough (see HostStreams).
        frameListener = { href -> log("engine: frame reports ${href.substringBefore('#').take(120)}"); if (HostStreams.handles(href) && !embed.isCompleted) embed.complete(href) }
        requestListener = { url, headers, document ->
            if (document && HostStreams.handles(url) && !HostStreams.isMegaFrame(url) && !embed.isCompleted) embed.complete(url)
            if (!document && HostStreams.isVideaPlayer(url) && !embed.isCompleted) embed.complete(url)
            if (STREAM.containsMatchIn(url) && !AdBlock.isBlockedUrl(url)) {
                if (DEBUG) log("engine: stream ${url.take(140)}")
                candidates += CapturedStream(url, headers, lastFrameDocument)
                if (!found.isCompleted) found.complete(candidates.first())
            }
        }
        val frameId = "__orbit_gate"
        suspend fun openGate() {
            gateStatus = 0
            evaluate(
                """
                (function(){var old=document.getElementById('$frameId');if(old)old.remove();
                var f=document.createElement('iframe');f.id='$frameId';f.src='/watch/stream-gate/$token';
                ${sandboxJs(sandbox)}
                f.setAttribute('referrerpolicy','${referrerPolicy(token)}');f.setAttribute('allow','autoplay; fullscreen');
                f.style.cssText='position:fixed;left:0;top:0;width:640px;height:360px;opacity:0;pointer-events:none;z-index:2147483647';
                document.body.appendChild(f);return 1;})()
                """.trimIndent()
            )
        }
        openGate()
        try {
            // Tested 21 Dec 2026: a gate opened within seconds of the last one answers 429. Wait and reopen it.
            for (wait in listOf(4_000L, 7_000L, 10_000L)) {
                val status = withTimeoutOrNull(5_000) { while (gateStatus == 0) delay(50); gateStatus } ?: break
                if (status != 429) break
                log("engine: gate busy (429), retrying in ${wait / 1000} s")
                delay(wait)
                openGate()
            }
            val started = System.currentTimeMillis()
            val race = withTimeoutOrNull(timeoutMs) {
                select<Any> {
                    found.onAwait { it }
                    embed.onAwait { it }
                }
            }
            if (race is String) {
                val read = withContext(Dispatchers.IO) {
                    runCatching { HostStreams.resolve(race, userAgent, maxHeight) }.onFailure { if (it is HostGone) gone += token }.getOrNull()
                }
                log("engine: host player ${race.substringBefore('#').take(100)} -> ${read?.url?.take(100)}")
                if (read != null) return read
                if (token in gone) return null
            }
            if (DEBUG && race == null) for (child in frameSessions) runCatching {
                val state = cdp!!.call("Runtime.evaluate", JSONObject().put("returnByValue", true).put("expression",
                    "JSON.stringify({u:location.href.slice(0,60),vis:document.visibilityState,focus:document.hasFocus(),jw:(window.jwplayer&&jwplayer().getState)?jwplayer().getState():null,txt:(document.body?document.body.innerText:'').slice(0,200),html:(document.body?document.body.innerHTML:'').slice(0,300),w:innerWidth,h:innerHeight,video:(function(){var v=document.querySelector('video');return v?{p:v.paused,s:(v.currentSrc||'').slice(0,60),r:v.readyState,m:v.muted}:null})()})"), child, 3_000)
                log("engine: frame state ${state.optJSONObject("result")?.opt("value")}")
            }
            val first = (race as? CapturedStream)
                ?: withTimeoutOrNull((timeoutMs - (System.currentTimeMillis() - started)).coerceAtLeast(1)) { found.await() }
            // A disguised playlist (master.txt) is often followed by the real .m3u8: give it 2 s.
            if (first != null && !first.url.contains(".m3u8", true)) {
                withTimeoutOrNull(2_000) { while (candidates.none { it.url.contains(".m3u8", true) }) delay(100) }
            }
            val chosen = candidates.firstOrNull { it.url.contains(".m3u8", true) } ?: first
            // Nothing played in the frame: read the last player page's HTML for its video, as a last try.
            return chosen ?: lastFrameDocument?.takeIf { !Site.isSite(it) && !HostStreams.isMegaFrame(it) }?.let { page ->
                withContext(Dispatchers.IO) {
                    runCatching { EmbedHosts.Page.resolve(page, userAgent) }.onFailure { if (it is HostGone) gone += token }.getOrNull()
                }
            }
        } finally {
            requestListener = null
            frameListener = null
            withContext(NonCancellable) {
                runCatching { evaluate("(function(){var f=document.getElementById('$frameId');if(f)f.remove();return 1;})()") }
            }
        }
    }

    /** Prepares a stream token as the site's player does; returns the iframe sandbox value. */
    private suspend fun prepareStream(token: String): Any? {
        require(TOKEN.matches(token)) { "Invalid token" }
        val response = request("/watch/stream-source/$token", "POST")
        if (response.status != 200) error("Could not open this server (HTTP ${response.status})")
        val json = JSONObject(response.body)
        json.optString("referrerPolicy").takeIf { it == "origin" || it == "no-referrer" }?.let { referrers[token] = it }
        return json.opt("sandbox")
    }

    /** Loads [url] in the engine's tab unless it is already there. */
    private suspend fun openPage(url: String) {
        if (currentPage == url) return
        currentPage = null
        val session = page ?: throw IOException("Browser tab closed")
        cdp!!.call("Page.navigate", JSONObject().put("url", url), session)
        withTimeout(45_000) {
            while (true) {
                delay(250)
                val state = runCatching { evaluate("document.readyState+'|'+location.href") }.getOrNull() ?: continue
                val (ready, href) = state.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                if (ready != "loading" && Site.isSite(href) && document()) break
            }
        }
        currentPage = url
    }

    private suspend fun document(): Boolean = evaluate("!!document.querySelector('meta[name=csrf-token]')") == "true"

    /**
     * 404 or 419 means the page's session expired; 0 means the request never
     * got through. Either way: reload the page once and retry, like the site's player.
     */
    private suspend fun request(path: String, method: String): SiteResponse {
        if (currentPage?.let(Site::isSite) != true) openPage("${Site.ORIGIN}/")
        var response = siteFetch(path, method)
        if (response.status == 0 || response.status == 404 || response.status == 419) {
            val again = currentPage?.takeIf(Site::isSite) ?: "${Site.ORIGIN}/"
            currentPage = null
            openPage(again)
            response = siteFetch(path, method)
        }
        if (response.status == 429) {
            delay(4_000)
            response = siteFetch(path, method)
        }
        return response
    }

    private suspend fun siteFetch(path: String, method: String): SiteResponse {
        val raw = evaluate(
            """
            (async function(){var m=document.querySelector('meta[name=csrf-token]');
            try{var r=await fetch(${JSONObject.quote(path)},{method:${JSONObject.quote(method)},credentials:'same-origin',
              headers:{'Accept':'application/json','X-CSRF-TOKEN':m?m.content:''}});
              return JSON.stringify({s:r.status,b:await r.text()});}catch(e){return JSON.stringify({s:0,b:String(e)});}})()
            """.trimIndent(), timeoutMs = 30_000
        )
        val result = JSONObject(raw)
        return SiteResponse(result.getInt("s"), result.getString("b"))
    }

    /** Runs [js] in the WitAnime page and returns its value as text. */
    private suspend fun evaluate(js: String, timeoutMs: Long = 15_000): String {
        val session = page ?: throw IOException("Browser tab closed")
        val result = cdp!!.call("Runtime.evaluate", JSONObject().put("expression", js).put("awaitPromise", true).put("returnByValue", true), session, timeoutMs)
        result.optJSONObject("exceptionDetails")?.let { throw IOException(it.optJSONObject("exception")?.optString("description") ?: it.optString("text")) }
        return result.optJSONObject("result")?.opt("value")?.toString() ?: "null"
    }

    // ---- lifetime ------------------------------------------------------------

    /** Closes the browser this engine started. */
    fun stop() {
        runCatching { cdp?.send("Browser.close") }
        runCatching { cdp?.close() }
        process?.let { p ->
            Thread.sleep(300)
            p.descendants().forEach { runCatching { it.destroy() } }
            p.destroy()
        }
        cdp = null; page = null; process = null; browserName = ""
    }

    /** The off-screen window would still show in the taskbar; make it a tool window. */
    private fun hideFromTaskbar() {
        if (System.getenv("ORBIT_SHOW_ENGINE") != null) return
        val pid = process?.pid() ?: return
        runCatching { WindowHider.hideFromTaskbar(pid) }
    }

    companion object {
        const val DEFAULT_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.0.0"
        val TOKEN = Regex("^[a-f0-9]{64}$")
        private val DEBUG = System.getenv("ORBIT_DEBUG") != null
        private val STREAM = Regex("""\.(m3u8|mp4)(\?|$)|/master\.txt(\?|$)|/videoplayback\?""", RegexOption.IGNORE_CASE)
        // Plain wildcards: the "*://*.host/*" form matched nothing in Edge 159, so ads (and the
        // video ad hgcloud's player waits for) loaded. Tested 21 Dec 2026.
        private val BLOCKED = JSONArray(AdBlock.HOSTS.map { "*$it*" })

        /** Edge first (always on Windows 11), then Chrome, then Brave. */
        fun findBrowser(): File? {
            val programFiles = listOfNotNull(System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA"))
            val fixed = programFiles.flatMap { base ->
                listOf("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe",
                    "BraveSoftware/Brave-Browser/Application/brave.exe").map { File(base, it) }
            }
            // Some Windows installs keep Edge only as "EdgeCore/<version>/msedge.exe".
            val core = programFiles.mapNotNull { File(it, "Microsoft/EdgeCore").listFiles() }.flatMap { it.toList() }
                .sortedByDescending { it.name }.map { File(it, "msedge.exe") }
            return (fixed.take(1) + core + fixed.drop(1)).firstOrNull { it.isFile }
        }

        /** Presses play, muted, in host player frames (never the WitAnime page), as the Android engine does. */
        private const val PRESS_PLAY = """
            (function(){if(window.top===window)return;var n=0;var t=setInterval(function(){n++;
            try{if(window.jwplayer){var p=window.jwplayer();if(p&&p.getState&&p.getState()!=='playing'){p.setMute(true);p.play();}}
            var v=document.querySelector('video');if(v&&v.paused){v.muted=true;var r=v.play();if(r&&r.catch)r.catch(function(){});}
            if(!(v&&!v.paused)&&(n===3||n===8||n===16)){var b=[].slice.call(document.querySelectorAll('button,[role=button],div,span,a')).filter(function(e){
              var s=((e.getAttribute('aria-label')||'')+' '+(e.title||'')+' '+(typeof e.className==='string'?e.className:'')).toLowerCase();
              return e.offsetParent!==null&&/(^|[\s_-])(play|big-play|play-button|playbutton)([\s_-]|$)|تشغيل/.test(s);});if(b[0])b[0].click();}}catch(e){}
            if(n>40)clearInterval(t);},500);})();
        """
        private const val DEFAULT_SANDBOX = "allow-scripts allow-same-origin allow-presentation allow-forms allow-orientation-lock"
        private val SANDBOX_VALUE = Regex("^[a-z][a-z -]*$", RegexOption.IGNORE_CASE)

        /** The site's rule: `false` = no sandbox, a string = that sandbox, anything else = its default. */
        fun sandboxJs(sandbox: Any?): String = when (sandbox) {
            false -> null
            is String -> if (SANDBOX_VALUE.matches(sandbox)) sandbox else DEFAULT_SANDBOX
            else -> DEFAULT_SANDBOX
        }?.let { "f.setAttribute('sandbox','$it');" }.orEmpty()
    }
}
