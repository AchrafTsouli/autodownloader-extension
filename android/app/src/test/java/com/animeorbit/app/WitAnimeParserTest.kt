package com.animeorbit.app

import com.animeorbit.app.site.Site
import com.animeorbit.app.site.WitAnimeParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Runs the parsers against pages saved from witanime.site on 30 Nov 2026
 * (scripts, styles and SVG drawings stripped). When the site changes its
 * markup, save fresh copies into src/test/resources/witanime/ and these tests
 * show which parser needs updating.
 */
class WitAnimeParserTest {
    @Before fun defaultSite() = Site.use(Site.DEFAULT_ORIGIN)

    private fun text(name: String) = javaClass.getResource("/witanime/$name")!!.readText()
    private fun page(name: String, path: String): Document = Jsoup.parse(text(name), Site.ORIGIN + path)

    @Test fun homeHasFeaturedTitlesAndRows() {
        val home = WitAnimeParser.home(page("home.html", "/"))
        assertTrue("featured", home.featured.isNotEmpty())
        assertTrue("rows", home.rows.size >= 3)
        assertTrue("episode cards", home.rows.any { row -> row.episodes.isNotEmpty() })
        assertTrue("anime cards", home.rows.any { row -> row.anime.isNotEmpty() })
        home.rows.flatMap { it.episodes }.forEach { assertTrue(it.slug.isNotBlank() && it.number > 0) }
    }

    @Test fun scheduleHasSevenDaysWithAnime() {
        val week = WitAnimeParser.schedule(page("schedule.html", "/schedule"))
        assertEquals(7, week.size)
        assertTrue("most days list anime", week.count { it.isNotEmpty() } >= 5)
        week.flatten().forEach { assertTrue(it.title.isNotBlank() && it.poster.startsWith("http")) }
    }

    @Test fun animePageHasMetadataAndEpisodes() {
        val details = WitAnimeParser.anime(page("anime.html", "/anime/sousou-no-frieren"), "sousou-no-frieren", false)
        assertTrue(details.title, details.title.contains("Frieren", ignoreCase = true))
        assertTrue("synopsis", details.synopsis.isNotBlank())
        assertTrue("genres", details.genres.isNotEmpty())
        assertTrue("poster", details.poster.startsWith("http"))
        assertTrue("episodes ${details.episodes}", details.episodes.size >= 28)
        assertEquals(1, details.episodes.first())
        assertTrue("info", details.info.isNotEmpty())
    }

    @Test fun animePageGenresMapToBrowseFilters() {
        val details = WitAnimeParser.anime(page("anime.html", "/anime/sousou-no-frieren"), "sousou-no-frieren", false)
        val mapped = details.genres.mapNotNull { com.animeorbit.app.site.BrowseOptions.genreValue(it) }
        assertTrue("genres ${details.genres} -> $mapped", mapped.isNotEmpty())
    }

    @Test fun moviePageHasTitleAndNoEpisodes() {
        val details = WitAnimeParser.anime(page("movie.html", "/movie/koe-no-katachi"), "koe-no-katachi", true)
        assertTrue("title", details.title.isNotBlank())
        assertTrue(details.episodes.isEmpty())
        assertTrue("poster", details.poster.startsWith("http"))
    }

    @Test fun searchFindsTheTitle() {
        val results = WitAnimeParser.search(page("search.html", "/search?q=frieren"))
        assertTrue(results.any { it.slug.contains("frieren") })
    }

    @Test fun browseHasAFullPageOfResults() {
        val cards = WitAnimeParser.browse(page("browse.html", "/browse"))
        assertTrue("cards ${cards.size}", cards.size >= 12)
        cards.forEach { assertTrue(it.title.isNotBlank()) }
    }

    @Test fun seasonalRowsHoldAnime() {
        val rows = WitAnimeParser.seasonal(page("seasonal.html", "/seasonal"))
        assertTrue(rows.isNotEmpty() && rows.first().anime.isNotEmpty())
    }

    @Test fun sitemapsGiveReleasesAndCatalogue() {
        assertNotNull(WitAnimeParser.latestEpisodeSitemap(text("sitemap.xml")))
        val releases = WitAnimeParser.releases(text("sitemap-episodes.xml"))
        assertTrue("releases ${releases.size}", releases.size >= 20)
        // The site lists episode 0 (specials) too.
        releases.forEach { assertTrue(it.number >= 0 && it.at > 1_700_000_000_000) }
        assertEquals(30, WitAnimeParser.catalogue(text("sitemap-anime.xml"), movies = false).size)
        assertEquals(30, WitAnimeParser.catalogue(text("sitemap-movies.xml"), movies = true).size)
    }

    @Test fun cardsFromAnotherSiteAreIgnored() {
        val link = Jsoup.parse("<a href=\"https://example.com/anime/x\"><img src=\"p.jpg\"></a>", "https://example.com/").selectFirst("a")!!
        assertNull(WitAnimeParser.animeCard(link))
    }

    @Test fun newEpisodesPage() {
        // /new-episodes?page=2, saved 17 Dec 2026.
        val page = WitAnimeParser.newEpisodes(text("new-episodes.json"))
        assertEquals(2, page.page)
        assertEquals(12, page.episodes.size)
        assertTrue(page.hasOlder)
        val first = page.episodes.first()
        assertEquals("sekai-saikyou-no-majo-hajimemashita", first.slug)
        assertEquals(11, first.number)
        assertTrue(first.poster.startsWith("https://"))
        assertTrue(first.title.isNotBlank())
    }

    @Test fun searchSuggestions() {
        // /search/suggest?q=conan, saved 17 Dec 2026.
        val cards = WitAnimeParser.suggestions(text("suggest.json"))
        assertTrue(cards.isNotEmpty())
        val series = cards.first()
        assertEquals("meitantei-conan", series.slug)
        assertTrue(!series.isMovie)
        assertTrue(cards.any { it.isMovie && it.slug.startsWith("meitantei-conan-movie") })
        assertTrue(cards.all { it.poster.startsWith("https://") && it.title.isNotBlank() })
    }
}
