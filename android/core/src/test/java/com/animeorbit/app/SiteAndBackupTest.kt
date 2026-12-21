package com.animeorbit.app

import com.animeorbit.app.data.Backup
import com.animeorbit.app.data.FollowedAnime
import com.animeorbit.app.data.LibraryData
import com.animeorbit.app.data.withSiteMigrated
import com.animeorbit.app.site.Site
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAndBackupTest {
    @After fun resetSite() = Site.use(Site.DEFAULT_ORIGIN)

    @Test fun siteAddressesAreNormalized() {
        assertEquals("https://witanime.example", Site.normalizeOrigin("witanime.example"))
        assertEquals("https://witanime.example", Site.normalizeOrigin(" https://witanime.example/anime/x?y=1 "))
        assertEquals("https://witanime.example:8443", Site.normalizeOrigin("https://witanime.example:8443/"))
        assertNull(Site.normalizeOrigin("http://witanime.example"))
        assertNull(Site.normalizeOrigin("not a site"))
        assertNull(Site.normalizeOrigin("localhost"))
    }

    @Test fun changingTheSiteMovesRequestsAndStoredPosters() {
        val old = Site.ORIGIN
        Site.use("witanime.example")
        assertEquals("https://witanime.example", Site.ORIGIN)
        assertTrue(Site.isSite("https://witanime.example/anime/x"))
        assertFalse(Site.isSite("$old/anime/x"))
        assertFalse(Site.isSite("https://witanime.example.evil.com/"))
        val data = LibraryData(follows = mapOf("x" to FollowedAnime("x", "X", poster = "$old/storage/posters/x.jpg")))
        assertEquals("https://witanime.example/storage/posters/x.jpg", data.withSiteMigrated(old).follows["x"]!!.poster)
        // Addresses elsewhere stay as they are.
        val cdn = LibraryData(follows = mapOf("x" to FollowedAnime("x", "X", poster = "https://cdn.example/x.jpg")))
        assertEquals("https://cdn.example/x.jpg", cdn.withSiteMigrated(old).follows["x"]!!.poster)
    }

    @Test fun invalidSavedAddressFallsBackToDefault() {
        Site.use("ftp://nope")
        assertEquals(Site.DEFAULT_ORIGIN, Site.ORIGIN)
    }

    @Test fun extensionExportMatchesTheExtensionFormat() {
        val data = LibraryData(
            follows = mapOf(
                "frieren" to FollowedAnime("frieren", "Frieren", poster = "https://witanime.site/p.jpg", status = "Watching", rating = 9,
                    favorite = true, tags = listOf("fantasy"), knownEpisodes = listOf(1, 2, 3), notify = false, addedAt = 1_760_000_000_000),
                "a-movie" to FollowedAnime("a-movie", "A movie", isMovie = true)
            ),
            watched = mapOf("frieren" to setOf(1, 2, 5))
        )
        val (text, count) = Backup.toExtension(data, "https://witanime.site", now = 1)
        assertEquals(1, count)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("anime-orbit", root["format"]!!.jsonPrimitive.content)
        assertEquals(1, root["schema"]!!.jsonPrimitive.int)
        assertNull("no settings: the extension keeps its own", root["settings"])
        val item = root["list"]!!.jsonArray.single().jsonObject
        assertEquals("https://witanime.site/anime/frieren", item["url"]!!.jsonPrimitive.content)
        assertEquals("Fall", item["season"]!!.jsonPrimitive.content) // 9 Oct 2025
        assertEquals(2025, item["year"]!!.jsonPrimitive.int)
        assertEquals(listOf(1, 2, 3, 5), item["knownEpisodes"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals(listOf(1, 2, 5), item["watchedEpisodes"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals("muted", item["notificationMode"]!!.jsonPrimitive.content)
    }

    @Test fun extensionExportRoundTripsIntoTheApp() {
        val phone = LibraryData(follows = mapOf("frieren" to FollowedAnime("frieren", "Frieren", knownEpisodes = listOf(1, 2, 3))),
            watched = mapOf("frieren" to setOf(1)))
        val (text, _) = Backup.toExtension(phone, "https://witanime.site")
        // Another phone already follows it with different progress: episodes are combined, details kept.
        val other = LibraryData(follows = mapOf("frieren" to FollowedAnime("frieren", "Frieren (mine)", knownEpisodes = listOf(1, 2, 3, 4))),
            watched = mapOf("frieren" to setOf(3)))
        val (merged, _) = Backup.restore(text, other)
        assertEquals("Frieren (mine)", merged.follows["frieren"]!!.title)
        assertEquals(setOf(1, 3), merged.watched["frieren"])
        assertEquals(listOf(1, 2, 3, 4), merged.follows["frieren"]!!.knownEpisodes)
    }
}
