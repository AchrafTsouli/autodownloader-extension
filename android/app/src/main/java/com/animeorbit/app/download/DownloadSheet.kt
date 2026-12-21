package com.animeorbit.app.download

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.animeorbit.app.data.Library
import com.animeorbit.app.site.AdBlock
import com.animeorbit.app.site.SessionEngine
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.SiteSource
import com.animeorbit.app.site.configureWebView
import com.animeorbit.app.site.emptyResponse
import com.animeorbit.app.site.isBlocked
import com.animeorbit.app.site.evaluate
import com.animeorbit.app.site.newSlot
import com.animeorbit.app.site.parseSources
import com.animeorbit.app.site.siteFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AnimeOrbit"

/** Hosts a download page may move through. Anything else (ads) is not allowed to take over the page. */
private val FILE_HOSTS = listOf(
    "mediafire.com", "workupload.com", "gofile.io", "send.now", "mp4upload.com", "hexload.com",
    "wtsrv.xyz", "rf.gd", "mega4upload.net", "drive.google.com", "googleusercontent.com", "usercontent.google.com"
)

/** The file hosts plus WitAnime at its current address (Settings > Site). */
private val ALLOWED_HOSTS get() = FILE_HOSTS + Site.ORIGIN.removePrefix("https://").substringBefore(':')

/** Clicks the host's own download button, like the extension's host scripts did. */
private fun autoClickScript(host: String): String = """
    (function(){if(window.__aoClick)return 1;window.__aoClick=1;var start=Date.now();
    var timer=setInterval(function(){
      var el=document.getElementById('downloadButton')||document.getElementById('downloadbtn')||document.getElementById('uc-download-link');
      if(!el){var c=[].slice.call(document.querySelectorAll('a[download],a,button,input[type=submit]'));
        el=c.find(function(e){return e.offsetParent!==null&&!e.disabled&&/download|تحميل/i.test(e.textContent||e.value||e.getAttribute('aria-label')||'');});}
      if(el&&(!el.classList||!el.classList.contains('disabled'))){clearInterval(timer);el.click();}
      if(Date.now()-start>60000)clearInterval(timer);
    },700);return 1;})()
""".trimIndent().takeIf { host != "send" } ?: "1"

/**
 * Resolves queued episodes into files, one at a time, in a WebView that does
 * exactly what the site does: open the episode page, read its download hosts,
 * prepare a token, open the download gate from that page, then let the file
 * host's page start the download. The page stays small unless a host needs
 * the user (Send, or a captcha); "Show page" expands it.
 */
@Composable
fun DownloadSheet(queue: DownloadQueue, library: Library, userAgent: String, engine: SessionEngine) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val jobs by queue.jobs.collectAsState()
    val job = jobs.firstOrNull { it.error.isEmpty() } ?: return
    var status by remember { mutableStateOf("Preparing…") }
    var expanded by remember { mutableStateOf(false) }
    val controller = remember { DownloadPageController() }

    LaunchedEffect(job.id) {
        expanded = false
        if (job.automatic && !library.value.settings.autoDownload) return@LaunchedEffect
        while (job.automatic && !AutoDownloads.networkAllows(context, library.value.settings.autoDownloadWifiOnly)) {
            status = "Waiting for an unmetered network…"; kotlinx.coroutines.delay(5_000)
        }
        val result = runCatching { controller.resolve(job, queue, library, userAgent, engine) { status = it; if (it.contains("needs you")) expanded = true } }
        result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        status = result.exceptionOrNull()?.let { "Failed: ${it.message}" } ?: "Started"
        Log.d(TAG, "download ${job.ref.key}: $status")
        if (result.isSuccess) queue.finish(job) else queue.fail(job, result.exceptionOrNull()?.message ?: "Could not resolve this download")
    }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Column(Modifier.weight(1f)) {
                    Text("${job.title}${job.ref.number?.let { " · $it" } ?: ""}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text(status + if (jobs.size > 1) " · ${jobs.size - 1} waiting" else "", maxLines = 2,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide" else "Show page") }
                TextButton(onClick = { queue.clear() }) { Text("Cancel") }
            }
            AndroidView(
                factory = { context -> controller.create(context) },
                onRelease = { controller.release() },
                modifier = Modifier.fillMaxWidth().height(if (expanded) 420.dp else 1.dp).clip(RoundedCornerShape(8.dp))
            )
        }
    }
}

private class DownloadPageController {
    lateinit var webView: WebView
    private var pageFinished = CompletableDeferred<String>()
    private var fileStarted = CompletableDeferred<FileStart>()
    private var currentHost = ""
    private val slot = newSlot()
    private val children = mutableSetOf<WebView>()
    fun release() {
        children.forEach { it.stopLoading(); it.destroy() }; children.clear()
        if (::webView.isInitialized) { webView.stopLoading(); webView.destroy() }
    }

    data class FileStart(val url: String, val userAgent: String, val contentDisposition: String?, val mimeType: String?, val referer: String?)

    fun create(context: android.content.Context): WebView {
        webView = WebView(context)
        configureWebView(webView)
        // The auto-click is not a user gesture; new windows are filtered in onCreateWindow below.
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (AdBlock.isBlocked(request.url)) AdBlock.emptyResponse() else null

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val host = request.url.host.orEmpty()
                return ALLOWED_HOSTS.none { host == it || host.endsWith(".$it") }
            }

            override fun onPageFinished(view: WebView, url: String) {
                Log.d(TAG, "download page: $url")
                if (!pageFinished.isCompleted) pageFinished.complete(url)
                if (!Site.isSite(url)) view.evaluateJavascript(autoClickScript(currentHost), null)
            }
        }
        val listener = android.webkit.DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!fileStarted.isCompleted) fileStarted.complete(FileStart(url, userAgent, contentDisposition, mimeType, webView.url))
        }
        webView.setDownloadListener(listener)
        // MediaFire (and others) open the real file in a new window. Accept the
        // window only to read where it goes: allowed hosts load in this page,
        // anything else (ad pop-ups) is dropped.
        webView.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                val child = WebView(view.context)
                children += child
                child.setDownloadListener { url, ua, disposition, mime, length ->
                    listener.onDownloadStart(url, ua, disposition, mime, length)
                    child.post { if (children.remove(child)) child.destroy() }
                }
                child.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(childView: WebView, request: WebResourceRequest): Boolean {
                        val host = request.url.host.orEmpty()
                        if (ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }) webView.loadUrl(request.url.toString())
                        childView.post { if (children.remove(childView)) childView.destroy() }
                        return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = child
                resultMsg.sendToTarget()
                return true
            }
        }
        return webView
    }

    suspend fun resolve(job: DownloadJob, queue: DownloadQueue, library: Library, userAgent: String,
                        engine: SessionEngine, report: (String) -> Unit) {
        while (!::webView.isInitialized) kotlinx.coroutines.delay(50)
        val settings = library.value.settings
        // Preferred: save the stream the player uses (no host pages, captchas or zips).
        if (settings.downloadMethod == "stream") {
            report("Finding the video stream…")
            val players = runCatching { engine.sources(job.ref) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyList())
                .filter { it.kind == "players" && com.animeorbit.app.player.NativeServers.confirmed(it.label, settings) }
            for (server in com.animeorbit.app.player.PlaybackPolicy.ordered(players, settings)) {
                val stream = runCatching { engine.resolveStream(server.token, 20_000) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() ?: continue
                queue.enqueueStream(job, stream, server.quality, server.label)
                return
            }
            report("No stream server for this episode, trying file hosts…")
        }
        val tried = mutableSetOf<String>()
        var lastError = "No download host worked"
        repeat(4) {
            if (job.automatic) require(library.value.settings.autoDownload) { "Automatic downloads disabled" }
            report("Opening the episode page…")
            load(Site.ORIGIN + job.ref.path)
            val response = webView.siteFetch(slot, "${job.ref.path}/sources", "POST")
            if (response.status != 200) error("Could not read the download hosts (HTTP ${response.status})")
            val choice = choose(parseSources(response.body).filter { it.kind == "downloads" }, settings.quality, settings.downloadHosts, tried)
                ?: error(lastError)
            tried += choice.token
            currentHost = choice.label
            report(if (choice.label == "send") "Send needs you: solve the check and press its download button" else "Opening ${choice.label} ${choice.quality}…")
            val prepared = webView.siteFetch(slot, "/watch/download-source/${choice.token}", "POST")
            if (prepared.status != 200) { lastError = "${choice.label}: HTTP ${prepared.status}"; return@repeat }
            fileStarted = CompletableDeferred()
            // Navigate from the WitAnime page that prepared the token, as the site does.
            webView.evaluate("(function(){location.assign('/watch/download-gate/${choice.token}');return 1;})()")
            val timeout = if (choice.label == "send") 300_000L else 90_000L
            val start = withTimeoutOrNull(timeout) { fileStarted.await() }
            if (start == null) { lastError = "${choice.label} did not start a download"; return@repeat }
            queue.enqueueFile(job, start.url, start.userAgent.ifEmpty { userAgent }, start.contentDisposition, start.mimeType,
                start.referer, choice.quality, choice.label)
            withContext(Dispatchers.Main) { webView.loadUrl("about:blank") }
            return
        }
        error(lastError)
    }

    private suspend fun load(url: String) {
        pageFinished = CompletableDeferred()
        withContext(Dispatchers.Main) { webView.loadUrl(url) }
        withTimeout(45_000) { pageFinished.await() }
    }

    /** Preferred quality first, then lower ones; hosts in the user's order; Send (manual) last. */
    private fun choose(sources: List<SiteSource>, quality: String, hostOrder: List<String>, tried: Set<String>): SiteSource? {
        val qualities = listOf(quality) + listOf("FHD", "HD", "SD", "4K").filter { it != quality }
        val candidates = sources.filter { it.token !in tried && it.label in setOf("mediafire", "workupload", "gofile", "send", "mp4upload", "hexload", "wtsrv", "kuhaku", "mega4upload", "drive") }
        for (q in qualities) {
            val atQuality = candidates.filter { it.quality == q }
            val pick = atQuality.sortedBy { source -> hostOrder.indexOf(source.label).let { if (it < 0) 50 else it } + if (source.label == "send") 100 else 0 }
                .firstOrNull()
            if (pick != null) return pick
        }
        return null
    }
}
