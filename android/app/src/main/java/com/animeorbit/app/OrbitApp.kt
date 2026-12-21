package com.animeorbit.app

import android.app.Application
import kotlinx.coroutines.launch
import android.webkit.WebSettings
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import com.animeorbit.app.data.Library
import com.animeorbit.app.download.DownloadQueue
import com.animeorbit.app.download.StreamStore
import com.animeorbit.app.site.WitAnimePages
import com.animeorbit.app.ui.UiMemory
import com.animeorbit.app.work.ReleaseCheckWorker

class OrbitApp : Application(), SingletonImageLoader.Factory {
    val library by lazy { Library(filesDir) }
    val userAgent: String by lazy { WebSettings.getDefaultUserAgent(this) }
    val pages by lazy { WitAnimePages(userAgent) }
    val downloads by lazy { DownloadQueue(this, library) }
    val ui = UiMemory()

    override fun onCreate() {
        super.onCreate()
        // Before anything talks to the site: the saved address (Settings > Site).
        com.animeorbit.app.site.Site.use(library.value.settings.siteOrigin)
        com.animeorbit.app.site.CoreLog.sink = { android.util.Log.d("AnimeOrbit", it) }
        // Debug builds only: lets the PC inspect the app's WebViews (chrome://inspect).
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        }
        ReleaseCheckWorker.createChannel(this)
        StreamStore.createChannel(this)
        ReleaseCheckWorker.schedule(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch { downloads.reconcile() }
    }

    /** Posters fade in instead of popping. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).crossfade(true).build()
}
