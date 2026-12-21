package com.animeorbit.app.site

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One episode (or a movie when [number] is null) and its address on the site. */
data class EpisodeRef(val slug: String, val number: Int?) {
    val isMovie get() = number == null
    val path get() = if (number == null) "/watch/movie/$slug" else "/watch/$slug/$number"
    /** Stable key for progress and downloads; movies use 0. */
    val key get() = "$slug/${number ?: 0}"
}

data class AnimeCard(val slug: String, val title: String, val poster: String, val isMovie: Boolean, val badge: String? = null)

data class EpisodeCard(val slug: String, val number: Int, val title: String, val poster: String) {
    val ref get() = EpisodeRef(slug, number)
}

data class FeaturedAnime(val slug: String, val title: String, val banner: String)

/** A home-page row: either episode cards or anime/movie cards. */
data class HomeRow(val title: String, val episodes: List<EpisodeCard> = emptyList(), val anime: List<AnimeCard> = emptyList())

data class HomeData(val featured: List<FeaturedAnime>, val rows: List<HomeRow>)

data class AnimeDetails(
    val slug: String,
    val isMovie: Boolean,
    val title: String,
    val altTitle: String?,
    val synopsis: String,
    val poster: String,
    val banner: String,
    val genres: List<String>,
    val info: List<Pair<String, String>>,
    val episodes: List<Int>,
    val episodeCount: Int?,
    /** "ذات صلة": the franchise's other seasons, movies and specials. */
    val related: List<AnimeCard> = emptyList(),
    /** "قد يعجبك أيضًا": the site's recommendations. */
    val recommended: List<AnimeCard> = emptyList(),
    /** YouTube id of the trailer, when the page has one. */
    val trailer: String? = null
)

/** An episode from the site's newest-episodes sitemap, with its upload time. */
data class Release(val slug: String, val number: Int, val at: Long)

/** One page of the site's newest episodes, and whether an older page exists. */
data class NewEpisodesPage(val page: Int, val episodes: List<EpisodeCard>, val hasOlder: Boolean)

/** Keeps the site's cookies for this app session (the episode pager needs its session cookie). */
private class SessionCookies : okhttp3.CookieJar {
    private val cookies = java.util.concurrent.ConcurrentHashMap<String, okhttp3.Cookie>()
    override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
        cookies.forEach { this.cookies[it.domain + it.path + it.name] = it }
    }
    override fun loadForRequest(url: okhttp3.HttpUrl): List<okhttp3.Cookie> {
        val now = System.currentTimeMillis()
        cookies.values.removeAll { it.expiresAt < now }
        return cookies.values.filter { it.matches(url) }
    }
}

/** One anime or movie from the site's full catalogue (sitemaps carry the address only). */
data class CatalogueEntry(val slug: String, val isMovie: Boolean) {
    /** "koori-no-jouheki-2nd-season" becomes "Koori No Jouheki 2nd Season". */
    val title get() = slug.split('-').filter { it.isNotBlank() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
}

data class SiteSource(
    val kind: String,      // "players" (streaming) or "downloads"
    val quality: String,   // 4K, FHD, HD, SD
    val label: String,     // hgcloud, videa, mediafire...
    val version: String,   // sub, dub
    val lang: String,      // jp, kr, en, es, cn, ar
    val token: String
)

/** Parses the `/sources` JSON: {players:{FHD:[{token,label,version,lang}]}, downloads:{...}}. */
fun parseSources(json: String): List<SiteSource> {
    val root = JSONObject(json)
    return listOf("players", "downloads").flatMap { kind ->
        val byQuality = root.optJSONObject(kind) ?: return@flatMap emptyList()
        byQuality.keys().asSequence().toList().flatMap { quality ->
            val entries = byQuality.optJSONArray(quality) ?: return@flatMap emptyList()
            (0 until entries.length()).map { index ->
                val entry = entries.getJSONObject(index)
                SiteSource(kind, quality, entry.optString("label"), entry.optString("version", "sub"),
                    entry.optString("lang", "jp"), entry.getString("token"))
            }
        }
    }
}

/** One line of the site compatibility check (Settings > Site). */
data class SiteCheck(val name: String, val ok: Boolean, val detail: String)

/**
 * The open HTML pages, read with OkHttp; [WitAnimeParser] turns them into app
 * data. Tested 23 Nov 2026: home, search, schedule, anime and movie pages all
 * answer plain HTTP.
 */
class WitAnimePages(private val userAgent: String) {
    private val client = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .cookieJar(SessionCookies())
        .build()

    suspend fun home(): HomeData = withContext(Dispatchers.IO) { WitAnimeParser.home(load("/")) }

    /** /seasonal: this season's anime, then last season's most viewed. */
    suspend fun seasonal(): List<HomeRow> = withContext(Dispatchers.IO) { WitAnimeParser.seasonal(load("/seasonal")) }

    /**
     * One page (12 episodes) of the home page's "أحدث الحلقات" pager:
     * /new-episodes?page=N answers JSON {page, html, hasOlder}. Tested
     * 17 Dec 2026: four pages (48 episodes); it needs the site's session
     * cookie, so a first refusal loads the home page and tries again.
     */
    suspend fun newEpisodes(page: Int): NewEpisodesPage = withContext(Dispatchers.IO) {
        val url = "${Site.ORIGIN}/new-episodes?page=$page"
        val text = runCatching { get(url, json = true) }.getOrElse { get(Site.ORIGIN + "/"); get(url, json = true) }
        WitAnimeParser.newEpisodes(text)
    }

    /**
     * The newest episodes with their upload time, from the last episode
     * sitemap (tested 24 Nov 2026: ~100 entries, about three days, 15 KB).
     * One request covers every followed anime.
     */
    suspend fun latestReleases(): List<Release> = withContext(Dispatchers.IO) {
        val last = WitAnimeParser.latestEpisodeSitemap(get("${Site.ORIGIN}/sitemap.xml")) ?: return@withContext emptyList()
        WitAnimeParser.releases(get(last))
    }

    /** Every anime and movie address on the site (2 062 anime on 24 Nov 2026), for instant search. */
    suspend fun catalogue(): List<CatalogueEntry> = withContext(Dispatchers.IO) {
        (WitAnimeParser.catalogue(get("${Site.ORIGIN}/sitemap-anime.xml"), movies = false) +
            WitAnimeParser.catalogue(get("${Site.ORIGIN}/sitemap-movies.xml"), movies = true)).distinctBy { it.slug + it.isMovie }
    }

    suspend fun search(query: String): List<AnimeCard> = withContext(Dispatchers.IO) {
        val url = "${Site.ORIGIN}/search".toHttpUrl().newBuilder().addQueryParameter("q", query).build().toString()
        WitAnimeParser.search(parse(get(url), url))
    }

    /**
     * The site's own suggestions while typing: /search/suggest?q= answers
     * JSON {results: [{title, alternative_title, poster, url, type}]}.
     * Tested 17 Dec 2026; it also matches English titles.
     */
    suspend fun suggest(query: String): List<AnimeCard> = withContext(Dispatchers.IO) {
        val url = "${Site.ORIGIN}/search/suggest".toHttpUrl().newBuilder().addQueryParameter("q", query).build().toString()
        WitAnimeParser.suggestions(get(url, json = true))
    }

    /**
     * One page (18 titles) of the site's anime list (/browse) or movie list
     * (/movies) with its filters. Tested 24 Nov 2026: the Livewire filters
     * also read these URL parameters, and pages live at /browse/page/N.
     * Returns an empty list past the last page.
     */
    suspend fun browse(filters: BrowseFilters, page: Int): List<AnimeCard> = withContext(Dispatchers.IO) {
        val base = if (filters.movies) "${Site.ORIGIN}/movies" else "${Site.ORIGIN}/browse"
        val url = (if (page > 1) "$base/page/$page" else base).toHttpUrl().newBuilder().apply {
            if (filters.search.isNotBlank()) addQueryParameter("search", filters.search.trim())
            filters.genres.forEach { addQueryParameter("genres[]", it) }
            if (!filters.movies) {
                filters.type?.let { addQueryParameter("type", it) }
                filters.status?.let { addQueryParameter("status", it) }
                filters.season?.let { addQueryParameter("season", it) }
                filters.source?.let { addQueryParameter("source", it) }
            }
            filters.year?.let { addQueryParameter("year", it) }
            filters.country?.let { addQueryParameter("country", it) }
            filters.version?.let { addQueryParameter("version", it) }
            if (filters.sort != "A-Z") addQueryParameter("sort", filters.sort)
        }.build().toString()
        WitAnimeParser.browse(parse(get(url), url))
    }

    /** Seven days, Sunday = 0, each with the anime WitAnime lists on it. */
    suspend fun schedule(): List<List<AnimeCard>> = withContext(Dispatchers.IO) { WitAnimeParser.schedule(load("/schedule")) }

    suspend fun anime(slug: String, isMovie: Boolean): AnimeDetails = withContext(Dispatchers.IO) {
        WitAnimeParser.anime(load(if (isMovie) "/movie/$slug" else "/anime/$slug"), slug, isMovie)
    }

    /** Episode numbers listed on an anime page (used by the new-episode check). */
    suspend fun episodeList(slug: String): List<Int> = withContext(Dispatchers.IO) {
        WitAnimeParser.episodeNumbers(load("/anime/$slug"), slug)
    }

    /**
     * Reads each page family the app depends on and says whether its parser
     * still finds what it needs. Run it from Settings after the site moves or
     * when screens come up empty. [origin] defaults to the current address.
     */
    suspend fun selfCheck(origin: String = Site.ORIGIN): List<SiteCheck> = withContext(Dispatchers.IO) {
        suspend fun check(name: String, block: suspend () -> String): SiteCheck =
            runCatching { block() }.fold({ SiteCheck(name, true, it) }, { SiteCheck(name, false, it.message ?: it.javaClass.simpleName) })
        fun page(path: String) = (origin + path).let { parse(get(it), it) }
        var sample: AnimeCard? = null
        listOf(
            check("Home") {
                val home = WitAnimeParser.home(page("/"))
                require(home.rows.isNotEmpty()) { "no rows found" }
                sample = home.rows.flatMap { it.anime }.firstOrNull { !it.isMovie }
                "${home.rows.size} rows, ${home.featured.size} featured"
            },
            check("Schedule") {
                val week = WitAnimeParser.schedule(page("/schedule"))
                require(week.any { it.isNotEmpty() }) { "no days found" }
                if (sample == null) sample = week.flatten().firstOrNull()
                "${week.sumOf { it.size }} anime on ${week.count { it.isNotEmpty() }} days"
            },
            check("Anime page") {
                val card = sample ?: error("no anime to open (home and schedule failed)")
                val details = WitAnimeParser.anime(page("/anime/${card.slug}"), card.slug, false)
                require(details.title.isNotBlank()) { "no title on /anime/${card.slug}" }
                require(details.episodes.isNotEmpty()) { "no episodes on /anime/${card.slug}" }
                "${details.title}: ${details.episodes.size} episodes"
            },
            check("Browse") {
                val cards = WitAnimeParser.browse(page("/browse"))
                require(cards.isNotEmpty()) { "no results" }
                "${cards.size} titles on page 1"
            },
            check("New episodes") {
                // What new-episode alerts read (the episode sitemap until the site blocked it in Dec 2026).
                val url = "$origin/new-episodes?page=1"
                val text = runCatching { get(url, json = true) }.getOrElse { get("$origin/"); get(url, json = true) }
                val list = WitAnimeParser.newEpisodes(text)
                require(list.episodes.isNotEmpty()) { "the newest-episodes list is empty" }
                "${list.episodes.size} newest episodes on page 1"
            },
            check("Search") {
                val url = "$origin/search/suggest".toHttpUrl().newBuilder().addQueryParameter("q", "one piece").build().toString()
                val cards = WitAnimeParser.suggestions(get(url, json = true))
                require(cards.isNotEmpty()) { "no suggestions for \"one piece\"" }
                "${cards.size} suggestions for \"one piece\""
            }
        )
    }

    private fun load(path: String): Document {
        val url = Site.ORIGIN + path
        return parse(get(url), url)
    }

    private fun parse(html: String, url: String): Document = Jsoup.parse(html, url)

    private fun get(url: String, json: Boolean = false): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", userAgent)
            .header("Accept", if (json) "application/json" else "text/html,application/xhtml+xml")
            .header("Referer", Site.ORIGIN + "/")
            .header("Accept-Language", "ar,en;q=0.8")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body.string()
        }
    }
}
