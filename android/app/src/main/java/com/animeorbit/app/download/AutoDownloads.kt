package com.animeorbit.app.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.data.PendingDownload
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.app.site.SessionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Automatic downloads of new episodes (Settings → Downloads). New episodes
 * of anime you are Watching are queued in the library; they are resolved by
 * a hidden WebView right away when the network allows, otherwise the next
 * time the app opens.
 */
object AutoDownloads {
    fun queue(app: OrbitApp, items: List<PendingDownload>) = app.library.update { data ->
        val taken = data.downloads.map { it.key }.toSet() + data.pendingAuto.map { "${it.slug}/${it.number}" }
        data.copy(pendingAuto = data.pendingAuto + items.filter { "${it.slug}/${it.number}" !in taken })
    }

    fun networkAllows(context: Context, wifiOnly: Boolean): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return !wifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** From the background: resolves streams with a WebView of its own, then hands them to the stream downloader. */
    suspend fun runHeadless(app: OrbitApp) {
        val settings = app.library.value.settings
        if (!settings.autoDownload || settings.downloadMethod != "stream" || app.library.value.pendingAuto.isEmpty() || !networkAllows(app, settings.autoDownloadWifiOnly)) return
        val engine = withContext(Dispatchers.Main) { SessionEngine(app) }
        try {
            for (item in app.library.value.pendingAuto) {
                val ok = runCatching { resolve(app, engine, item) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; Log.d("AnimeOrbit", "auto ${item.slug}/${item.number}: ${it.message}"); false }
                if (ok) app.library.update { data -> data.copy(pendingAuto = data.pendingAuto - item) }
            }
        } finally {
            withContext(Dispatchers.Main) { engine.webView.destroy() }
        }
    }

    /** With the app open: pending episodes go through the normal download queue. */
    fun handToQueue(app: OrbitApp) {
        val settings = app.library.value.settings
        val pending = app.library.value.pendingAuto
        if (!settings.autoDownload || pending.isEmpty() || !networkAllows(app, settings.autoDownloadWifiOnly)) return
        app.downloads.add(pending.map { DownloadJob(EpisodeRef(it.slug, it.number), it.title, it.poster, automatic = true) })
        app.library.update { it.copy(pendingAuto = emptyList()) }
    }

    private suspend fun resolve(app: OrbitApp, engine: SessionEngine, item: PendingDownload): Boolean {
        val settings = app.library.value.settings
        val ref = EpisodeRef(item.slug, item.number)
        if (!settings.autoDownload || !networkAllows(app, settings.autoDownloadWifiOnly)) return false
        val servers = com.animeorbit.app.player.PlaybackPolicy.ordered(engine.sources(ref).filter { it.kind == "players" && com.animeorbit.app.player.NativeServers.confirmed(it.label, settings) }, settings)
        for (server in servers) {
            val stream = engine.resolveStream(server.token, 25_000) ?: continue
            app.downloads.enqueueStream(DownloadJob(ref, item.title, item.poster, automatic = true), stream, server.quality, server.label)
            return true
        }
        return false
    }
}
