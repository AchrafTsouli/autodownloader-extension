package com.animeorbit.desktop.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import com.animeorbit.desktop.OrbitDesktop

/** Key handling for the screen on top (the player sets it while it is shown). */
object Keys {
    @Volatile var handler: ((KeyEvent) -> Boolean)? = null
}

private data class SidebarItem(val route: Route, val label: String, val icon: ImageVector)

private val SIDEBAR = listOf(
    SidebarItem(Route.Home, "Home", Icons.Filled.Home),
    SidebarItem(Route.Latest, "Latest episodes", Icons.Filled.NewReleases),
    SidebarItem(Route.Search, "Search", Icons.Filled.Search),
    SidebarItem(Route.Movies, "Movies", Icons.Filled.Movie),
    SidebarItem(Route.Schedule, "Schedule", Icons.Filled.CalendarMonth),
    SidebarItem(Route.Library, "My library", Icons.Filled.Collections),
    SidebarItem(Route.History, "History", Icons.Filled.History),
    SidebarItem(Route.Settings, "Settings", Icons.Filled.Settings)
)

@Composable
fun Shell(app: OrbitDesktop, navigator: Navigator, memory: UiMemory, window: WindowState) {
    // A themed surface under everything gives every screen the dark background and light text.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        ShellContent(app, navigator, memory, window)
    }
}

@Composable
private fun ShellContent(app: OrbitDesktop, navigator: Navigator, memory: UiMemory, window: WindowState) {
    val top = navigator.top
    if (top is Route.Player) {
        // The player takes the whole window.
        PlayerScreen(app, navigator, top, window)
        return
    }
    Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Sidebar(navigator)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (top) {
                Route.Home -> HomeScreen(app, navigator)
                Route.Latest -> LatestScreen(app, navigator)
                Route.Search -> SearchScreen(app, navigator, memory)
                Route.Movies -> MoviesScreen(app, navigator)
                Route.Schedule -> ScheduleScreen(app, navigator, memory)
                Route.Library -> LibraryScreen(app, navigator, memory)
                Route.History -> HistoryScreen(app, navigator)
                Route.Settings -> SettingsScreen(app)
                is Route.Anime -> AnimeScreen(app, navigator, top)
                is Route.Player -> Unit
            }
            if (navigator.stack.isNotEmpty()) {
                IconButton(onClick = { navigator.back() }, modifier = Modifier.padding(12.dp).clip(RoundedCornerShape(50)).background(Color(0x99000000))) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun Sidebar(navigator: Navigator) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.width(232.dp).fillMaxHeight()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.padding(start = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(painterResource("icon.png"), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                Text("Anime Orbit", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp))
            }
            for (item in SIDEBAR) {
                val selected = navigator.main == item.route
                Row(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable { navigator.open(item.route) }.pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(item.icon, null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(14.dp))
                    Text(item.label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}
