package com.animeorbit.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.animeorbit.app.site.AnimeCard
import com.animeorbit.app.site.BrowseFilters
import com.animeorbit.app.site.EpisodeRef

sealed interface Route {
    // Main destinations: picked in the sidebar, one at a time.
    data object Home : Route
    data object NewEpisodes : Route
    data object ContinueWatching : Route
    data object LatestEpisodes : Route
    data object ThisSeason : Route
    data object MostViewed : Route
    data object Movies : Route
    data object Browse : Route
    data object Schedule : Route
    /** The library list; its status filter is [UiMemory.libraryFilter] ("All", a status, or [FAVORITES]). */
    data object Library : Route
    data object History : Route
    data object Downloads : Route
    /** Settings; the sidebar can open it at a section ([UiMemory.settingsSection]). */
    data object Settings : Route

    // Screens opened on top of the main destination (← goes back).
    data object Search : Route
    data class Anime(val slug: String, val isMovie: Boolean, val title: String = "", val poster: String = "") : Route
    data class Player(val ref: EpisodeRef, val title: String, val poster: String) : Route
    data class OfflinePlayer(val downloadId: Long, val title: String, val key: String) : Route
}

/** Library filter value for "favorites only". */
const val FAVORITES = "Favorites"

/** Destinations the sidebar swaps in place; every other route opens on top of them. */
val MAIN_ROUTES: Set<Route> = setOf(
    Route.Home, Route.NewEpisodes, Route.ContinueWatching, Route.LatestEpisodes, Route.ThisSeason, Route.MostViewed,
    Route.Movies, Route.Browse, Route.Schedule, Route.Library, Route.History, Route.Downloads, Route.Settings
)

/**
 * One main destination at a time (chosen in the sidebar); every other screen
 * (anime page, player, search) opens on top of it in a back stack.
 */
class Navigator {
    var main by mutableStateOf<Route>(Route.Home)
    val stack = mutableStateListOf<Route>()
    val overlay: Route? get() = stack.lastOrNull()

    fun open(route: Route) {
        if (route in MAIN_ROUTES) { stack.clear(); main = route } else stack.add(route)
    }

    /** Replaces the top screen (e.g. the player moving to the next episode). */
    fun replace(route: Route) { if (stack.isEmpty()) stack.add(route) else stack[stack.lastIndex] = route }

    /** Screen on top first, then back to Home; false when there is nothing left to go back to. */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (main != Route.Home) { main = Route.Home; return true }
        return false
    }
}

/** Screen state that must survive leaving a destination (search text, filters, loaded results). */
class UiMemory {
    var filters by mutableStateOf(BrowseFilters())
    val results = mutableStateListOf<AnimeCard>()
    var page by mutableIntStateOf(0)
    var endReached by mutableStateOf(false)
    var loadedFor by mutableStateOf<BrowseFilters?>(null)
    var scheduleDay by mutableIntStateOf(-1)
    var scheduleRefresh by mutableIntStateOf(0)
    var libraryFilter by mutableStateOf("Watching")
    var settingsSection by mutableStateOf<String?>(null)
    var mostViewedMovies by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<AnimeCard>?>(null)
    var searchedFor by mutableStateOf("")

    /** Resets Browse to [next]; it loads them on its next composition. */
    fun showBrowse(next: BrowseFilters) {
        filters = next
        results.clear(); page = 0; endReached = false; loadedFor = null
    }
}
