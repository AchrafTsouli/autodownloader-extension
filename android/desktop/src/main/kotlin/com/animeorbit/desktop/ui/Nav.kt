package com.animeorbit.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.animeorbit.app.site.AnimeCard
import com.animeorbit.app.site.EpisodeRef

sealed interface Route {
    // Main destinations, picked in the sidebar.
    data object Home : Route
    data object Latest : Route
    data object Search : Route
    data object Movies : Route
    data object Schedule : Route
    data object Library : Route
    data object History : Route
    data object Settings : Route

    // Opened on top of the main destination (Back or Esc closes them).
    data class Anime(val slug: String, val isMovie: Boolean, val title: String = "", val poster: String = "") : Route
    data class Player(val ref: EpisodeRef, val title: String, val poster: String) : Route
}

val MAIN_ROUTES: List<Route> = listOf(Route.Home, Route.Latest, Route.Search, Route.Movies, Route.Schedule, Route.Library, Route.History, Route.Settings)

class Navigator {
    var main by mutableStateOf<Route>(Route.Home)
    val stack = mutableStateListOf<Route>()
    val top: Route get() = stack.lastOrNull() ?: main

    fun open(route: Route) {
        if (route in MAIN_ROUTES) { stack.clear(); main = route } else stack.add(route)
    }

    fun replace(route: Route) { if (stack.isEmpty()) stack.add(route) else stack[stack.lastIndex] = route }

    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (main != Route.Home) { main = Route.Home; return true }
        return false
    }
}

/** Screen state that survives switching destinations. */
class UiMemory {
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<AnimeCard>?>(null)
    var libraryFilter by mutableStateOf("Watching")
    var scheduleDay by mutableStateOf(-1)
}
