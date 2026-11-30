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
    data object Home : Route
    data object Browse : Route
    data object Schedule : Route
    data object Library : Route
    data object Downloads : Route
    data object Settings : Route
    data object Search : Route
    data class Anime(val slug: String, val isMovie: Boolean, val title: String = "", val poster: String = "") : Route
    data class Player(val ref: EpisodeRef, val title: String, val poster: String) : Route
    data class OfflinePlayer(val downloadId: Long, val title: String, val key: String) : Route
}

/** Bottom-bar tabs, in swipe order. */
val TABS = listOf(Route.Home, Route.Browse, Route.Schedule, Route.Library, Route.Downloads)

/**
 * Tabs sit side by side in a pager (swipe between them); every other screen
 * (anime page, player, settings) opens on top of them in a back stack.
 */
class Navigator {
    var tab by mutableIntStateOf(0)
    val stack = mutableStateListOf<Route>()
    val overlay: Route? get() = stack.lastOrNull()

    fun open(route: Route) {
        val index = TABS.indexOf(route)
        if (index >= 0) { stack.clear(); tab = index } else stack.add(route)
    }

    /** Replaces the top screen (e.g. the player moving to the next episode). */
    fun replace(route: Route) { if (stack.isEmpty()) stack.add(route) else stack[stack.lastIndex] = route }

    /** Returns false when there is nothing left to go back to. */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (tab != 0) { tab = 0; return true }
        return false
    }
}

/** Screen state that must survive leaving a tab (search text, filters, loaded results). */
class UiMemory {
    var filters by mutableStateOf(BrowseFilters())
    val results = mutableStateListOf<AnimeCard>()
    var page by mutableIntStateOf(0)
    var endReached by mutableStateOf(false)
    var loadedFor by mutableStateOf<BrowseFilters?>(null)
    var scheduleDay by mutableIntStateOf(-1)
    var libraryFilter by mutableStateOf("Watching")
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<AnimeCard>?>(null)
    var searchedFor by mutableStateOf("")

    /** Resets the Browse tab to [next]; it loads them on its next composition. */
    fun showBrowse(next: BrowseFilters) {
        filters = next
        results.clear(); page = 0; endReached = false; loadedFor = null
    }
}
