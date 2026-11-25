package com.animeorbit.app.site

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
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

/**
 * The open HTML pages, read with OkHttp + Jsoup. Tested 23 Nov 2026: home,
 * search, schedule, anime and movie pages all answer plain HTTP.
 */
class WitAnimePages(private val userAgent: String) {
    private val client = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun home(): HomeData = withContext(Dispatchers.IO) {
        val document = load("/")
        val featured = document.select("h2[title] > a[href*=/anime/]").mapNotNull { link ->
            val slug = slugOf(link.absUrl("href"), "anime") ?: return@mapNotNull null
            val banner = link.parents().firstOrNull { it.select("img[src*=/banners/]").isNotEmpty() }
                ?.selectFirst("img[src*=/banners/]")?.absUrl("src").orEmpty()
            FeaturedAnime(slug, link.text(), banner)
        }.distinctBy { it.slug }

        val rows = rows(document)
        HomeData(featured, rows)
    }

    /**
     * Rows of a page: each <h2> starts a row and the cards after it (links
     * holding an image) belong to it. Used by the home, seasonal and anime pages.
     */
    private fun rows(document: Document): List<HomeRow> {
        val rows = mutableListOf<HomeRow>()
        var title: String? = null
        val episodes = mutableListOf<EpisodeCard>()
        val anime = mutableListOf<AnimeCard>()
        fun flush() {
            val t = title
            if (t != null && (episodes.isNotEmpty() || anime.isNotEmpty())) {
                rows += HomeRow(t, episodes.distinctBy { it.ref.key }, anime.distinctBy { it.slug + it.isMovie })
            }
            episodes.clear(); anime.clear()
        }
        for (element in document.select("h2, a[href]")) {
            if (element.tagName() == "h2") {
                if (element.hasAttr("title")) continue // hero slide titles
                flush(); title = element.text(); continue
            }
            if (element.selectFirst("img") == null) continue
            episodeCard(element)?.let { episodes += it } ?: animeCard(element)?.let { anime += it }
        }
        flush()
        return rows
    }

    /** /seasonal: this season's anime, then last season's most viewed. */
    suspend fun seasonal(): List<HomeRow> = withContext(Dispatchers.IO) { rows(load("/seasonal")).filter { it.anime.isNotEmpty() } }

    /**
     * The newest episodes with their upload time, from the last episode
     * sitemap (tested 24 Nov 2026: ~100 entries, about three days, 15 KB).
     * One request covers every followed anime.
     */
    suspend fun latestReleases(): List<Release> = withContext(Dispatchers.IO) {
        val index = get("${Site.ORIGIN}/sitemap.xml")
        val last = Regex("<loc>([^<]*sitemap-episodes-(\\d+)\\.xml)</loc>").findAll(index)
            .maxByOrNull { it.groupValues[2].toInt() }?.groupValues?.get(1) ?: return@withContext emptyList()
        val xml = get(last)
        Regex("<loc>([^<]+)</loc>\\s*<lastmod>([^<]+)</lastmod>").findAll(xml).mapNotNull { match ->
            val route = Regex("/watch/([^/]+)/(\\d+)/?$").find(Uri.parse(match.groupValues[1]).path.orEmpty()) ?: return@mapNotNull null
            val at = runCatching { java.time.OffsetDateTime.parse(match.groupValues[2]).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
            Release(route.groupValues[1], route.groupValues[2].toInt(), at)
        }.toList()
    }

    /** Every anime and movie address on the site (2 062 anime on 24 Nov 2026), for instant search. */
    suspend fun catalogue(): List<CatalogueEntry> = withContext(Dispatchers.IO) {
        listOf("sitemap-anime.xml" to false, "sitemap-movies.xml" to true).flatMap { (file, movie) ->
            val kind = if (movie) "movie" else "anime"
            Regex("<loc>[^<]*/$kind/([^<]+?)/?</loc>").findAll(get("${Site.ORIGIN}/$file"))
                .map { CatalogueEntry(it.groupValues[1], movie) }.toList()
        }.distinctBy { it.slug + it.isMovie }
    }

    suspend fun search(query: String): List<AnimeCard> = withContext(Dispatchers.IO) {
        val url = "${Site.ORIGIN}/search".toHttpUrl().newBuilder().addQueryParameter("q", query).build().toString()
        val document = parse(get(url), url)
        document.select("a[href]").mapNotNull { link ->
            animeCard(link)?.takeIf { it.title.isNotBlank() }
        }.distinctBy { it.slug + it.isMovie }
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
        val document = parse(get(url), url)
        // Result cards carry an <h3> title; the sidebar's "most viewed" cards do not.
        document.select("a[href]").filter { it.selectFirst("h3") != null }
            .mapNotNull { animeCard(it) }.distinctBy { it.slug }
    }

    /** Seven days, Sunday = 0, each with the anime WitAnime lists on it. */
    suspend fun schedule(): List<List<AnimeCard>> = withContext(Dispatchers.IO) {
        val document = load("/schedule")
        val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        days.map { day ->
            val section = document.selectFirst("section[aria-labelledby=schedule-day-$day]")
            section?.select("a[href]")?.mapNotNull { animeCard(it) }?.distinctBy { it.slug }.orEmpty()
        }
    }

    suspend fun anime(slug: String, isMovie: Boolean): AnimeDetails = withContext(Dispatchers.IO) {
        val document = load(if (isMovie) "/movie/$slug" else "/anime/$slug")
        val ld = document.select("script[type=application/ld+json]").map { it.data() }
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .firstOrNull { it.optString("@type") in setOf("TVSeries", "Movie") }
        val genres = ld?.optJSONArray("genre")?.let { array -> (0 until array.length()).map { array.getString(it) } }.orEmpty()
        val info = document.select("span.text-neutral-400").mapNotNull { label ->
            val value = label.nextElementSibling()?.text()?.trim().orEmpty()
            val name = label.text().trim()
            if (name.isEmpty() || value.isEmpty() || value.length > 80) null else name to value
        }.distinctBy { it.first }
        val episodes = if (isMovie) emptyList() else episodeNumbers(document, slug)
        val poster = document.selectFirst("img[src*=/posters/]")?.absUrl("src").orEmpty()
        val pageRows = rows(document)
        AnimeDetails(
            slug = slug,
            isMovie = isMovie,
            title = ld?.optString("name")?.takeIf { it.isNotBlank() } ?: document.selectFirst("h1")?.text().orEmpty(),
            altTitle = ld?.optString("alternateName")?.takeIf { it.isNotBlank() },
            synopsis = ld?.optString("description").orEmpty(),
            poster = poster,
            banner = ld?.optString("image")?.takeIf { it.isNotBlank() } ?: poster,
            genres = genres,
            info = info,
            episodes = episodes,
            episodeCount = ld?.optInt("numberOfEpisodes")?.takeIf { it > 0 },
            related = pageRows.firstOrNull { it.title.contains("صلة") }?.anime.orEmpty().filterNot { it.slug == slug && it.isMovie == isMovie },
            recommended = pageRows.firstOrNull { it.title.contains("يعجبك") }?.anime.orEmpty(),
            trailer = Regex("youtube(?:-nocookie)?\\.com/embed/([\\w-]{11})").find(document.html())?.groupValues?.get(1)
        )
    }

    /** Episode numbers listed on an anime page (used by the new-episode check). */
    suspend fun episodeList(slug: String): List<Int> = withContext(Dispatchers.IO) {
        episodeNumbers(load("/anime/$slug"), slug)
    }

    private fun episodeNumbers(document: Document, slug: String): List<Int> =
        document.select("a[href*=/watch/$slug/]").mapNotNull { link ->
            val path = Uri.parse(link.absUrl("href")).path.orEmpty()
            Regex("^/watch/${Regex.escape(slug)}/(\\d+)/?$").find(path)?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().sorted()

    private fun episodeCard(link: Element): EpisodeCard? {
        val path = Uri.parse(link.absUrl("href")).path.orEmpty()
        val match = Regex("^/watch/([^/]+)/(\\d+)/?$").find(path) ?: return null
        if (match.groupValues[1] == "movie") return null
        val image = link.selectFirst("img") ?: return null
        val title = link.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() } ?: image.attr("alt")
        return EpisodeCard(match.groupValues[1], match.groupValues[2].toInt(), title, image.absUrl("src"))
    }

    private fun animeCard(link: Element): AnimeCard? {
        val url = link.absUrl("href")
        val path = Uri.parse(url).path.orEmpty()
        val match = Regex("^/(anime|movie)/([^/]+)/?$").find(path) ?: return null
        if (!Site.isSite(url)) return null
        val image = link.selectFirst("img") ?: return null
        val title = link.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() } ?: image.attr("alt")
        val badge = link.select("div.rounded-md").firstOrNull()?.text()?.takeIf { it.length in 1..20 }
        return AnimeCard(match.groupValues[2], title, image.absUrl("src"), match.groupValues[1] == "movie", badge)
    }

    private fun slugOf(url: String, kind: String): String? =
        Regex("^/$kind/([^/]+)/?$").find(Uri.parse(url).path.orEmpty())?.groupValues?.get(1)

    private fun load(path: String): Document {
        val url = Site.ORIGIN + path
        return parse(get(url), url)
    }

    private fun parse(html: String, url: String): Document = Jsoup.parse(html, url)

    private fun get(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "ar,en;q=0.8")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body.string()
        }
    }

    @Suppress("unused")
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
