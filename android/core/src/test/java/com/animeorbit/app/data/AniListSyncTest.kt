package com.animeorbit.app.data

import com.animeorbit.app.player.NativeServers
import com.animeorbit.app.site.EmbedHosts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListSyncTest {
    @Test
    fun mapsAllOrbitStatusesToAniList() {
        assertEquals("CURRENT", AniListSync.mapStatus("Watching"))
        assertEquals("COMPLETED", AniListSync.mapStatus("Completed"))
        assertEquals("PLANNING", AniListSync.mapStatus("Planning"))
        assertEquals("PAUSED", AniListSync.mapStatus("On hold"))
        assertEquals("DROPPED", AniListSync.mapStatus("Dropped"))
        assertEquals("REPEATING", AniListSync.mapStatus("Rewatching"))
    }

    @Test
    fun exportsValidMalXmlWithCdataEscaping() {
        val lib = LibraryData(
            follows = mapOf(
                "grancrest" to FollowedAnime(
                    slug = "grancrest",
                    title = "Grancrest Senki ]]> Special",
                    status = "Watching",
                    rating = 9,
                    knownEpisodes = (1..24).toList(),
                    notes = "Great fantasy",
                    tags = listOf("fantasy", "action")
                )
            ),
            watched = mapOf("grancrest" to setOf(1, 2, 3, 4))
        )
        val xml = AniListSync.exportMalXml(lib)
        assertTrue(xml.contains("<user_total_anime>1</user_total_anime>"))
        assertTrue(xml.contains("<my_watched_episodes>4</my_watched_episodes>"))
        assertTrue(xml.contains("<my_score>9</my_score>"))
        assertTrue(xml.contains("<my_status>Watching</my_status>"))
        assertTrue(xml.contains("]]]]><![CDATA[>"))
    }

    @Test
    fun uqloadIsKnownNativeAndHandledByEmbedHosts() {
        assertTrue(NativeServers.confirmed("uqload", Settings()))
        assertTrue(EmbedHosts.handles("https://uqload.net/embed-abc123.html"))
        assertTrue(EmbedHosts.handles("https://www.mp4upload.com/embed-xyz.html"))
    }
}
