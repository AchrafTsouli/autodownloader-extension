package com.animeorbit.desktop

import com.animeorbit.app.data.Library
import com.animeorbit.app.site.CoreLog
import com.animeorbit.app.site.Site
import com.animeorbit.app.site.WitAnimePages
import com.animeorbit.desktop.engine.EdgeEngine
import com.animeorbit.desktop.player.StreamProxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Properties
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Everything the desktop app keeps for its lifetime: the library file (same
 * format as the phone's, so a phone backup imports as is), the WitAnime pages
 * reader, the browser engine and the local stream proxy VLC plays from.
 */
class OrbitDesktop {
    /** %APPDATA%\AnimeOrbit (ORBIT_DATA_DIR overrides it, for tests). */
    val dataDir: File = (System.getenv("ORBIT_DATA_DIR")?.let(::File)
        ?: File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "AnimeOrbit")).apply { mkdirs() }
    private val logFile = File(dataDir, "log.txt").apply { if (exists() && length() > 2_000_000) delete() }
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")
    val library = Library(dataDir)
    val engine = EdgeEngine(File(dataDir, "engine")) { log(it) }
    /** Page requests use the browser's own user agent once it is known. */
    val pages get() = pagesFor(engine.userAgent)
    val proxy = StreamProxy { engine.userAgent }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var engineError by mutableStateOf<String?>(null)
        private set

    /** This PC's own settings (not part of the library or backups). */
    private val prefsFile = File(dataDir, "desktop.properties")
    private val prefs = Properties().apply { runCatching { prefsFile.reader().use(::load) } }

    /**
     * Whether the app may run Microsoft Edge (or Chrome/Brave) hidden in the
     * background to load WitAnime's servers. Off until the user turns it on:
     * browsing works without it, playing episodes does not.
     */
    var edgeEnabled by mutableStateOf(prefs.getProperty("useEdge") == "true")
        private set

    fun setEdge(enabled: Boolean) {
        edgeEnabled = enabled
        prefs.setProperty("useEdge", enabled.toString())
        runCatching { prefsFile.writer().use { prefs.store(it, "Anime Orbit desktop settings") } }
        log("engine: ${if (enabled) "turned on" else "turned off"} by the user")
        if (enabled) startEngine() else scope.launch { runCatching { engine.stop() }; engineError = null }
    }

    private fun startEngine() {
        engineError = null
        scope.launch {
            runCatching { engine.start() }.onFailure { engineError = it.message; log("engine: $it") }
        }
    }

    private var pagesAgent = ""
    private var pagesCache: WitAnimePages? = null

    @Synchronized
    private fun pagesFor(agent: String): WitAnimePages {
        pagesCache?.takeIf { pagesAgent == agent }?.let { return it }
        return WitAnimePages(agent).also { pagesCache = it; pagesAgent = agent }
    }

    init {
        Site.use(library.value.settings.siteOrigin)
        CoreLog.sink = { log(it) }
        // The browser takes a few seconds to start: begin now (only if allowed), so the first episode opens faster.
        if (edgeEnabled) startEngine()
    }

    fun close() {
        runCatching { engine.stop() }
        runCatching { proxy.stop() }
    }

    fun log(message: String) {
        val line = "${LocalTime.now().format(time)} $message"
        println(line)
        runCatching { synchronized(logFile) { logFile.appendText(line + "\n") } }
    }
}
