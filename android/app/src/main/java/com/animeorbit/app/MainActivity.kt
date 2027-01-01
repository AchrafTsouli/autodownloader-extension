package com.animeorbit.app

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.animeorbit.app.download.DownloadSheet
import kotlinx.coroutines.launch
import com.animeorbit.app.site.SessionEngine
import com.animeorbit.app.ui.AnimeScreen
import com.animeorbit.app.ui.DownloadsScreen
import com.animeorbit.app.ui.HomeScreen
import com.animeorbit.app.ui.LibraryScreen
import com.animeorbit.app.ui.Navigator
import com.animeorbit.app.ui.OfflinePlayerScreen
import com.animeorbit.app.ui.PlayerScreen
import com.animeorbit.app.ui.Route
import com.animeorbit.app.ui.ScheduleScreen
import com.animeorbit.app.ui.BrowseScreen
import com.animeorbit.app.ui.SettingsScreen
import com.animeorbit.app.ui.SearchScreen
import com.animeorbit.app.ui.MainShell
import com.animeorbit.app.ui.NewEpisodesScreen
import com.animeorbit.app.ui.ContinueWatchingScreen
import com.animeorbit.app.ui.SiteRowsScreen
import com.animeorbit.app.ui.SiteLists
import com.animeorbit.app.ui.HistoryScreen

class MainActivity : ComponentActivity() {
    lateinit var engine: SessionEngine
    private val navigator = Navigator()

    /** True while a video plays: leaving the app then switches to picture-in-picture. */
    var pipAllowed by mutableStateOf(false)
    var inPip by mutableStateOf(false)
        private set

    /** Players currently on screen (the next episode replaces one without a gap). */
    var fullScreenCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine = SessionEngine(this)
        com.animeorbit.app.cast.Casting.engine = engine
        handleIntent(intent)
        setContent {
            val themeCfg by com.animeorbit.app.ui.rememberLibrary(application as OrbitApp) {
                Triple(it.settings.themePalette, it.settings.resolvedThemeMode, it.settings.adaptiveAura)
            }
            val (paletteId, mode, adaptiveAura) = themeCfg
            com.animeorbit.app.ui.Celestial.applyTheme(paletteId, mode, adaptiveAura)
            val palette = com.animeorbit.app.ui.OrbitPalette.byId(paletteId)
            val colors = com.animeorbit.app.ui.celestialColorScheme(palette, mode)
            val view = androidx.compose.ui.platform.LocalView.current
            LaunchedEffect(mode) {
                val controller = androidx.core.view.WindowInsetsControllerCompat(window, view)
                controller.isAppearanceLightStatusBars = mode == "light"
                controller.isAppearanceLightNavigationBars = mode == "light"
            }
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) { OrbitRoot(this, navigator) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        // The cast notification opens the TV remote (the player of the episode on the TV).
        if (intent?.getBooleanExtra(com.animeorbit.app.cast.CastService.EXTRA_OPEN_CAST, false) == true) {
            intent.removeExtra(com.animeorbit.app.cast.CastService.EXTRA_OPEN_CAST)
            val episode = com.animeorbit.app.cast.Casting.episode ?: return
            if (navigator.overlay !is Route.Player) navigator.open(Route.Player(episode.ref, episode.title, episode.poster))
            return
        }
        val slug = intent?.getStringExtra(EXTRA_ANIME) ?: return
        navigator.open(Route.Home)
        navigator.open(Route.Anime(slug, isMovie = intent.getBooleanExtra(EXTRA_MOVIE, false)))
        intent.removeExtra(EXTRA_ANIME)
    }

    fun pipParams(): PictureInPictureParams = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(16, 9))
        .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(pipAllowed) }
        .build()

    fun refreshPip() = setPictureInPictureParams(pipParams())

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipAllowed && Build.VERSION.SDK_INT < 31) enterPictureInPictureMode(pipParams())
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    /** Keep the home-screen widget current when leaving the app. */
    override fun onStop() {
        super.onStop()
        kotlinx.coroutines.MainScope().launch { com.animeorbit.app.widget.OrbitWidget.refresh(this@MainActivity) }
    }

    override fun onDestroy() {
        if (com.animeorbit.app.cast.Casting.engine === engine) com.animeorbit.app.cast.Casting.engine = null
        engine.webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ANIME = "anime"
        const val EXTRA_MOVIE = "movie"
    }
}

private val orbitColors = darkColorScheme(
    primary = Color(0xFFB79AFF),
    onPrimary = Color(0xFF1E0B4D),
    secondary = Color(0xFF56DFAA),
    background = Color(0xFF14111F),
    surface = Color(0xFF14111F),
    surfaceContainer = Color(0xFF1D1930),
    surfaceContainerHigh = Color(0xFF26213B),
    surfaceVariant = Color(0xFF2B2640)
)

/** Pure black for AMOLED screens: black pixels are switched off. */
private val amoledColors = orbitColors.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainer = Color(0xFF0C0A14),
    surfaceContainerHigh = Color(0xFF15121F),
    surfaceVariant = Color(0xFF1C1828)
)

@Composable
private fun OrbitRoot(activity: MainActivity, navigator: Navigator) {
    val app = activity.application as OrbitApp
    val library = app.library
    val language by com.animeorbit.app.ui.rememberLibrary(app) { it.settings.language }
    val overlay = navigator.overlay
    BackHandler(enabled = overlay != null || navigator.main != Route.Home) { navigator.back() }

    // Ask once for notification permission (new-episode alerts).
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // Episodes the background check queued for auto-download continue now that the app is open.
    LaunchedEffect(Unit) { com.animeorbit.app.download.AutoDownloads.handToQueue(app) }
    LaunchedEffect(Unit) {
        if (!library.value.settings.askedNotifications) {
            library.settings { it.copy(askedNotifications = true) }
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Each main destination keeps its scroll position while another one is showing.
    val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    val fullScreen = overlay is Route.Player || overlay is Route.OfflinePlayer
    androidx.compose.runtime.CompositionLocalProvider(com.animeorbit.app.ui.LocalOrbitLanguage provides language,
        androidx.compose.ui.platform.LocalLayoutDirection provides
        // Arabic changes the words only: the layout stays left to right, as in English.
        androidx.compose.ui.unit.LayoutDirection.Ltr) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // The session engine must stay attached to the window so the site's
        // scripts keep running; it is 1 dp and invisible.
        AndroidView(factory = { activity.engine.webView }, modifier = Modifier.size(1.dp).alpha(0f))
        com.animeorbit.app.update.UpdatePrompt(app)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                // The main destination under an open screen stops redrawing until it is visible again.
                val covered = remember { androidx.compose.runtime.derivedStateOf { navigator.overlay != null } }
                androidx.compose.runtime.CompositionLocalProvider(com.animeorbit.app.ui.LocalCovered provides covered) {
                MainShell(app, navigator, enabled = overlay == null) {
                    val main = navigator.main
                    saved.SaveableStateProvider(main.toString()) {
                        when (main) {
                            Route.Home -> HomeScreen(app, navigator)
                            Route.NewEpisodes -> NewEpisodesScreen(app, navigator)
                            Route.ContinueWatching -> ContinueWatchingScreen(app, navigator)
                            Route.LatestEpisodes -> com.animeorbit.app.ui.LatestEpisodesScreen(app, navigator)
                            Route.ThisSeason -> SiteRowsScreen(app, navigator, SiteLists.Kind.SEASON)
                            Route.MostViewed -> SiteRowsScreen(app, navigator, SiteLists.Kind.MOST_VIEWED)
                            Route.Movies -> SiteRowsScreen(app, navigator, SiteLists.Kind.MOVIES)
                            Route.Browse -> BrowseScreen(app, navigator)
                            Route.Schedule -> ScheduleScreen(app, navigator)
                            Route.Library -> LibraryScreen(app, navigator)
                            Route.History -> HistoryScreen(app, navigator)
                            Route.Settings -> SettingsScreen(app, navigator)
                            else -> DownloadsScreen(app, navigator)
                        }
                    }
                }
                }
                // Screens opened on top slide in from the side.
                AnimatedContent(
                    targetState = overlay,
                    transitionSpec = {
                        val forward = targetState != null && (initialState == null || navigator.stack.size > 1)
                        if (forward) (slideInHorizontally { it / 3 } + fadeIn()) togetherWith fadeOut()
                        else fadeIn() togetherWith (slideOutHorizontally { it / 3 } + fadeOut())
                    },
                    // Every episode shares the player's slot: "next episode" swaps the video in place
                    // (tested: a new slot left the old player's exit forcing portrait over the new one).
                    contentKey = { it?.let { r -> r::class.simpleName + (r as? Route.Anime)?.slug } },
                    label = "overlay"
                ) { route ->
                    if (route != null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                        .then(if (route is Route.Player || route is Route.OfflinePlayer) Modifier else Modifier.navigationBarsPadding())) {
                        when (route) {
                            is Route.Anime -> AnimeScreen(app, navigator, route)
                            is Route.Player -> PlayerScreen(app, activity, navigator, route)
                            is Route.OfflinePlayer -> OfflinePlayerScreen(app, activity, navigator, route)
                            Route.Search -> SearchScreen(app, navigator)
                            else -> {}
                        }
                    }
                }
            }
            if (!fullScreen) DownloadSheet(app.downloads, library, app.userAgent, activity.engine)
        }
    }
    }
}
