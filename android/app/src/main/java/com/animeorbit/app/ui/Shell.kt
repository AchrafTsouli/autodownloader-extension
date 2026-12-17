package com.animeorbit.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.cast.Casting
import com.animeorbit.app.data.STATUSES
import com.animeorbit.app.update.AppUpdates
import kotlinx.coroutines.launch

/**
 * The app's frame around the main destination: a top bar on every main
 * screen and the sidebar that replaced the bottom tabs. On a phone held
 * upright the sidebar slides over the screen (☰ or a swipe); on a wide
 * window it stays as a rail of icons that expands to the full list, and the
 * choice is remembered. Screens opened on top (anime page, player, search)
 * cover all of it, so [enabled] turns the gestures off while they show.
 */
@Composable
fun MainShell(app: OrbitApp, navigator: Navigator, enabled: Boolean, content: @Composable () -> Unit) {
    val prefs = remember { app.getSharedPreferences("orbit_ui", android.content.Context.MODE_PRIVATE) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var railExpanded by remember { mutableStateOf(prefs.getBoolean("railExpanded", false)) }
    val news = rememberNews(app)

    BackHandler(enabled = enabled && drawer.isOpen) { scope.launch { drawer.close() } }

    val pick: (() -> Unit) -> Unit = { action -> action(); scope.launch { drawer.close() } }
    val body: @Composable (showMenu: Boolean) -> Unit = { showMenu ->
        Column(Modifier.fillMaxSize()) {
            TopBar(app, navigator, news, showMenu) { scope.launch { drawer.open() } }
            Box(Modifier.weight(1f)) { content() }
        }
    }

    if (wide) {
        Row(Modifier.fillMaxSize().navigationBarsPadding()) {
            if (railExpanded) PermanentDrawerSheet(Modifier.width(290.dp)) {
                SidebarContent(app, navigator, news, onCollapse = { railExpanded = false; prefs.edit().putBoolean("railExpanded", false).apply() }) { it() }
            } else Rail(app, navigator, news) { railExpanded = true; prefs.edit().putBoolean("railExpanded", true).apply() }
            Box(Modifier.weight(1f)) { body(false) }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = enabled,
            drawerContent = { ModalDrawerSheet(Modifier.width(300.dp)) { SidebarContent(app, navigator, news, onCollapse = null, pick = pick) } }
        ) { Box(Modifier.fillMaxSize().navigationBarsPadding()) { body(true) } }
    }
}

/** Counts the sidebar and the ☰ dot show. */
private class News(val newEpisodes: Int, val resume: Int, val downloading: Int, val update: Boolean) {
    val any get() = newEpisodes > 0 || downloading > 0 || update
}

@Composable
private fun rememberNews(app: OrbitApp): News {
    val library by rememberLibrary(app) { it }
    val jobs by app.downloads.jobs.collectAsState()
    val update = AppUpdates.state is AppUpdates.State.Available
    return remember(library, jobs, update) { News(newForYou(library).size, resumeList(library, 200).size, jobs.size, update) }
}

@Composable
private fun heading(app: OrbitApp, navigator: Navigator): String = when (navigator.main) {
    Route.Home -> "Anime Orbit"
    Route.NewEpisodes -> uiText("New episodes")
    Route.ContinueWatching -> uiText("Continue watching")
    Route.LatestEpisodes -> uiText("Latest episodes")
    Route.ThisSeason -> uiText("This season")
    Route.MostViewed -> uiText("Most viewed")
    Route.Movies -> uiText("Movies")
    Route.Browse -> uiText("Browse")
    Route.Schedule -> uiText("Schedule")
    Route.Library -> uiText("Library")
    Route.History -> uiText("History")
    Route.Downloads -> uiText("Downloads")
    Route.Settings -> uiText("Settings")
    else -> ""
}

@Composable
private fun TopBar(app: OrbitApp, navigator: Navigator, news: News, showMenu: Boolean, openMenu: () -> Unit) {
    val screenTitle = heading(app, navigator)
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showMenu) IconButton(onClick = openMenu) {
            BadgedBox(badge = { if (news.any) Badge() }) { Icon(Icons.Filled.Menu, uiText("Open menu")) }
        } else Spacer(Modifier.width(12.dp))
        if (navigator.main == Route.Home) AppMark(30.dp, Modifier.padding(start = 4.dp))
        Text(screenTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (navigator.main == Route.Home) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(start = 4.dp))
        // While a video is on the TV, one tap returns to its remote from anywhere.
        val casting = Casting.episode
        if (casting != null && Casting.target != null) IconButton(onClick = { navigator.open(Route.Player(casting.ref, casting.title, casting.poster)) }) {
            Icon(Icons.Filled.Cast, Casting.deviceName, tint = MaterialTheme.colorScheme.primary)
        }
        if (navigator.main == Route.Schedule) IconButton(onClick = { app.ui.scheduleRefresh++ }) { Icon(Icons.Filled.Refresh, uiText("Refresh")) }
        if (navigator.main != Route.Browse) IconButton(onClick = { navigator.open(Route.Search) }) { Icon(Icons.Filled.Search, uiText("Search")) }
    }
}

/** One sidebar entry; the library's statuses and settings sections reuse it with a filter or section. */
private class Entry(val label: String, val icon: ImageVector, val route: Route, val count: String? = null, val alert: String? = null,
                    val selected: (Navigator, OrbitApp) -> Boolean = { n, _ -> n.main == route }, val before: (OrbitApp) -> Unit = {})

private fun watchEntries(news: News) = listOf(
    Entry("Home", Icons.Filled.Home, Route.Home),
    Entry("New episodes", Icons.Filled.NewReleases, Route.NewEpisodes, alert = news.newEpisodes.takeIf { it > 0 }?.toString()),
    Entry("Continue watching", Icons.Filled.PlayCircle, Route.ContinueWatching, count = news.resume.takeIf { it > 0 }?.toString()),
    Entry("History", Icons.Filled.History, Route.History)
)

private val discoverEntries = listOf(
    Entry("Latest episodes", Icons.Filled.Schedule, Route.LatestEpisodes),
    Entry("This season", Icons.Filled.LocalFireDepartment, Route.ThisSeason),
    Entry("Most viewed", Icons.Filled.TrendingUp, Route.MostViewed),
    Entry("Movies", Icons.Filled.Movie, Route.Movies),
    Entry("Browse & filters", Icons.Filled.Tune, Route.Browse),
    Entry("Schedule", Icons.Filled.CalendarMonth, Route.Schedule)
)

@Composable
private fun SidebarContent(app: OrbitApp, navigator: Navigator, news: News, onCollapse: (() -> Unit)?, pick: (() -> Unit) -> Unit) {
    val library by rememberLibrary(app) { it }
    val language by rememberLibrary(app) { it.settings.language }

    Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 12.dp)) {
        // Header: the app, and what is going on right now.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
            AppMark(32.dp)
            Text("Anime Orbit", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp).weight(1f))
            if (onCollapse != null) IconButton(onClick = onCollapse) { Icon(Icons.AutoMirrored.Filled.MenuOpen, uiText("Collapse")) }
        }
        val casting = Casting.episode
        if ((casting != null && Casting.target != null) || news.downloading > 0) Row(Modifier.padding(top = 4.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (casting != null && Casting.target != null) StatusChip(tr(app, "Casting · ${Casting.deviceName}", "بث · ${Casting.deviceName}"), Color(0xFF16352B), Color(0xFF9FF0CF)) {
                pick { navigator.open(Route.Player(casting.ref, casting.title, casting.poster)) }
            }
            if (news.downloading > 0) StatusChip(tr(app, "${news.downloading} downloading", "${news.downloading} قيد التحميل"), Color(0xFF382037), Color(0xFFFFB3C6)) {
                pick { navigator.open(Route.Downloads) }
            }
        }

        Group(uiText("Watch"))
        watchEntries(news).forEach { DrawerEntry(app, navigator, it, pick) }
        Group(uiText("Discover"))
        discoverEntries.forEach { DrawerEntry(app, navigator, it, pick) }

        // The library page has the status, favorites and sort chips itself.
        Group(uiText("Saved"))
        DrawerEntry(app, navigator, Entry("Library", Icons.Filled.Bookmarks, Route.Library, count = library.follows.size.toString()), pick)
        DrawerEntry(app, navigator, Entry("Downloads", Icons.Filled.Download, Route.Downloads,
            count = news.downloading.takeIf { it > 0 }?.let { tr(app, "$it running", "$it جارٍ") }), pick)

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        DrawerEntry(app, navigator, Entry("Settings", Icons.Filled.Settings, Route.Settings, alert = if (news.update) uiText("update") else null,
            before = { it.ui.settingsSection = if (news.update) "Updates" else null }), pick)
        // Language in one tap (it is also in Settings › Appearance).
        NavigationDrawerItem(icon = { Icon(Icons.Filled.Translate, null) },
            label = { Text(if (language == "ar") "English" else "العربية") }, selected = false,
            onClick = { app.library.settings { it.copy(language = if (language == "ar") "en" else "ar") } })
        Text("Anime Orbit " + AppUpdates.installedVersion(app), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
    }
}

@Composable
private fun Group(text: String, open: Boolean? = null, toggle: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).then(if (toggle != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = toggle) else Modifier)
        .padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (open != null) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, uiText(if (open) "Collapse" else "Expand"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun DrawerEntry(app: OrbitApp, navigator: Navigator, entry: Entry, pick: (() -> Unit) -> Unit, indent: Boolean = false) {
    NavigationDrawerItem(
        label = { Text(uiText(entry.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = { Icon(entry.icon, null, modifier = Modifier.size(22.dp)) },
        selected = entry.selected(navigator, app),
        onClick = { pick { entry.before(app); navigator.open(entry.route) } },
        badge = {
            when {
                entry.alert != null -> Badge(containerColor = MaterialTheme.colorScheme.error) { Text(entry.alert) }
                entry.count != null -> Text(entry.count, style = MaterialTheme.typography.labelMedium)
            }
        },
        colors = NavigationDrawerItemDefaults.colors(),
        modifier = Modifier.height(if (indent) 44.dp else 50.dp).then(if (indent) Modifier.padding(start = 12.dp) else Modifier)
    )
}

@Composable
private fun StatusChip(text: String, background: Color, ink: Color, onClick: () -> Unit) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp))
}

/** The collapsed sidebar on a wide window: icons only, the menu button expands it. */
@Composable
private fun Rail(app: OrbitApp, navigator: Navigator, news: News, expand: () -> Unit) {
    val items = watchEntries(news) + discoverEntries + listOf(
        Entry("Library", Icons.Filled.Bookmarks, Route.Library),
        Entry("Downloads", Icons.Filled.Download, Route.Downloads, alert = news.downloading.takeIf { it > 0 }?.toString()),
        Entry("Settings", Icons.Filled.Settings, Route.Settings, alert = if (news.update) "!" else null)
    )
    Column(Modifier.fillMaxHeight().width(72.dp).background(MaterialTheme.colorScheme.surfaceContainer).statusBarsPadding()
        .verticalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = expand) { Icon(Icons.Filled.Menu, uiText("Expand")) }
        items.forEach { entry ->
            val selected = navigator.main == entry.route
            IconButton(onClick = { entry.before(app); navigator.open(entry.route) },
                modifier = Modifier.padding(vertical = 2.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)) {
                BadgedBox(badge = { entry.alert?.let { Badge { Text(it) } } }) {
                    Icon(entry.icon, uiText(entry.label), tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The launcher icon (the Orbit mark on its dark tile), drawn at [size]. */
@Composable
fun AppMark(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(Color(0xFF14111F)), contentAlignment = Alignment.Center) {
        // The foreground is 108 units with the mark inside the 72-unit safe zone: scale it up to fill the tile.
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.animeorbit.app.R.drawable.ic_launcher_foreground), null,
            modifier = Modifier.size(size * 1.5f))
    }
}
