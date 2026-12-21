package com.animeorbit.app.site

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Turns WitAnime's HTML and sitemaps into app data. Pure JVM code (no
 * android.* classes) so the unit tests can run it against saved pages in
 * src/test/resources/witanime/. When the site changes its markup, refresh
 * those pages and the tests show which parser broke.
 */
object WitAnimeParser {
    private val WATCH = Regex("^/watch/([^/]+)/(\\d+)/?$")
    private val TITLE_PAGE = Regex("^/(anime|movie)/([^/]+)/?$")

    /** The path of [url] ("/anime/x"), or "" when it is not a web address. */
    fun pathOf(url: String): String = url.toHttpUrlOrNull()?.encodedPath.orEmpty()

    fun home(document: Document): HomeData {
        val featured = document.select("h2[title] > a[href*=/anime/]").mapNotNull { link ->
            val slug = slugOf(link.absUrl("href"), "anime") ?: return@mapNotNull null
            val banner = link.parents().firstOrNull { it.select("img[src*=/banners/]").isNotEmpty() }
                ?.selectFirst("img[src*=/banners/]")?.absUrl("src").orEmpty()
            FeaturedAnime(slug, link.text(), banner)
        }.distinctBy { it.slug }
        return HomeData(featured, rows(document))
    }

    /**
     * Rows of a page: each <h2> starts a row and the cards after it (links
     * holding an image) belong to it. Used by the home, seasonal and anime pages.
     */
    fun rows(document: Document): List<HomeRow> {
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

    fun seasonal(document: Document): List<HomeRow> = rows(document).filter { it.anime.isNotEmpty() }

    /** Address of the newest episode sitemap listed in sitemap.xml. */
    fun latestEpisodeSitemap(index: String): String? =
        Regex("<loc>([^<]*sitemap-episodes-(\\d+)\\.xml)</loc>").findAll(index)
            .maxByOrNull { it.groupValues[2].toInt() }?.groupValues?.get(1)

    fun releases(xml: String): List<Release> =
        Regex("<loc>([^<]+)</loc>\\s*<lastmod>([^<]+)</lastmod>").findAll(xml).mapNotNull { match ->
            val route = WATCH.find(pathOf(match.groupValues[1].trim())) ?: return@mapNotNull null
            val at = runCatching { java.time.OffsetDateTime.parse(match.groupValues[2].trim()).toInstant().toEpochMilli() }.getOrNull()
                ?: return@mapNotNull null
            Release(route.groupValues[1], route.groupValues[2].toInt(), at)
        }.toList()

    fun catalogue(xml: String, movies: Boolean): List<CatalogueEntry> {
        val kind = if (movies) "movie" else "anime"
        return Regex("<loc>[^<]*/$kind/([^<]+?)/?</loc>").findAll(xml).map { CatalogueEntry(it.groupValues[1], movies) }.toList()
    }

    fun search(document: Document): List<AnimeCard> =
        document.select("a[href]").mapNotNull { link -> animeCard(link)?.takeIf { it.title.isNotBlank() } }
            .distinctBy { it.slug + it.isMovie }

    /** Result cards carry an <h3> title; the sidebar's "most viewed" cards do not. */
    fun browse(document: Document): List<AnimeCard> =
        document.select("a[href]").filter { it.selectFirst("h3") != null }.mapNotNull { animeCard(it) }.distinctBy { it.slug }

    /** Seven days, Sunday = 0, each with the anime WitAnime lists on it. */
    fun schedule(document: Document): List<List<AnimeCard>> =
        listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").map { day ->
            val section = document.selectFirst("section[aria-labelledby=schedule-day-$day]")
            section?.select("a[href]")?.mapNotNull { animeCard(it) }?.distinctBy { it.slug }.orEmpty()
        }

    fun anime(document: Document, slug: String, isMovie: Boolean): AnimeDetails {
        val ld = document.select("script[type=application/ld+json]").map { it.data() }
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
            .firstOrNull { it.optString("@type") in setOf("TVSeries", "Movie") }
        val genres = ld?.optJSONArray("genre")?.let { array -> (0 until array.length()).map { array.getString(it) } }.orEmpty()
        val info = document.select("span.text-neutral-400").mapNotNull { label ->
            val value = label.nextElementSibling()?.text()?.trim().orEmpty()
            val name = label.text().trim()
            if (name.isEmpty() || value.isEmpty() || value.length > 80) null else name to value
        }.distinctBy { it.first }
        val poster = document.selectFirst("img[src*=/posters/]")?.absUrl("src").orEmpty()
        val pageRows = rows(document)
        return AnimeDetails(
            slug = slug,
            isMovie = isMovie,
            title = ld?.optString("name")?.takeIf { it.isNotBlank() } ?: document.selectFirst("h1")?.text().orEmpty(),
            altTitle = ld?.optString("alternateName")?.takeIf { it.isNotBlank() },
            synopsis = ld?.optString("description").orEmpty(),
            poster = poster,
            banner = ld?.optString("image")?.takeIf { it.isNotBlank() } ?: poster,
            genres = genres,
            info = info,
            episodes = if (isMovie) emptyList() else episodeNumbers(document, slug),
            episodeCount = ld?.optInt("numberOfEpisodes")?.takeIf { it > 0 },
            related = pageRows.firstOrNull { it.title.contains("صلة") }?.anime.orEmpty().filterNot { it.slug == slug && it.isMovie == isMovie },
            recommended = pageRows.firstOrNull { it.title.contains("يعجبك") }?.anime.orEmpty(),
            trailer = Regex("youtube(?:-nocookie)?\\.com/embed/([\\w-]{11})").find(document.html())?.groupValues?.get(1)
        )
    }

    /** Episode numbers listed on an anime page (used by the new-episode check). */
    fun episodeNumbers(document: Document, slug: String): List<Int> {
        val own = Regex("^/watch/${Regex.escape(slug)}/(\\d+)/?$")
        return document.select("a[href*=/watch/$slug/]").mapNotNull { link ->
            own.find(pathOf(link.absUrl("href")))?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().sorted()
    }

    /** /search/suggest?q=: JSON {results: [{title, alternative_title, poster, url, type}]}. */
    fun suggestions(json: String): List<AnimeCard> {
        val results = org.json.JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val match = TITLE_PAGE.find(pathOf(item.optString("url"))) ?: return@mapNotNull null
            AnimeCard(match.groupValues[2], item.optString("title").ifBlank { match.groupValues[2] }, item.optString("poster"),
                match.groupValues[1] == "movie")
        }
    }

    /** /new-episodes?page=N: JSON {page, html (the cards), hasOlder}. */
    fun newEpisodes(json: String): NewEpisodesPage {
        val data = org.json.JSONObject(json)
        val cards = org.jsoup.Jsoup.parseBodyFragment(data.optString("html"), Site.ORIGIN + "/")
            .select("a[href]").mapNotNull { episodeCard(it) }.distinctBy { it.ref.key }
        return NewEpisodesPage(data.optInt("page", 1), cards, data.optBoolean("hasOlder", false))
    }

    fun episodeCard(link: Element): EpisodeCard? {
        val match = WATCH.find(pathOf(link.absUrl("href"))) ?: return null
        if (match.groupValues[1] == "movie") return null
        val image = link.selectFirst("img") ?: return null
        val title = link.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() } ?: image.attr("alt")
        return EpisodeCard(match.groupValues[1], match.groupValues[2].toInt(), title, image.absUrl("src"))
    }

    fun animeCard(link: Element): AnimeCard? {
        val url = link.absUrl("href")
        val match = TITLE_PAGE.find(pathOf(url)) ?: return null
        if (!Site.isSite(url)) return null
        val image = link.selectFirst("img") ?: return null
        val title = link.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() } ?: image.attr("alt")
        val badge = link.select("div.rounded-md").firstOrNull()?.text()?.takeIf { it.length in 1..20 }
        return AnimeCard(match.groupValues[2], title, image.absUrl("src"), match.groupValues[1] == "movie", badge)
    }

    private fun slugOf(url: String, kind: String): String? =
        Regex("^/$kind/([^/]+)/?$").find(pathOf(url))?.groupValues?.get(1)
}
