package com.animeorbit.app

import com.animeorbit.app.data.*
import com.animeorbit.app.player.PlaybackPolicy
import com.animeorbit.app.site.SiteSource
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    private fun source(quality: String, version: String = "sub", host: String = "hgcloud") =
        SiteSource("players", quality, host, version, "jp", "$quality-$version-$host")

    @Test fun watchingElevenIncludesEarlierEpisodes() {
        assertEquals((1..11).toSet(), PlaybackPolicy.watchedThrough((1..12).toList(), 11))
        assertEquals((1..11).toSet(), PlaybackPolicy.watchedThrough(emptyList(), 11))
        assertEquals(setOf(13, 14, 15), PlaybackPolicy.watchedThrough((13..24).toList(), 15))
        assertEquals(setOf(0), PlaybackPolicy.watchedThrough(emptyList(), 0))
    }
    @Test fun completionRequiresKnownDurationAndHonorsThreshold() {
        assertFalse(PlaybackPolicy.completed(10, 0, 85))
        assertFalse(PlaybackPolicy.completed(849, 1000, 85))
        assertTrue(PlaybackPolicy.completed(850, 1000, 85))
        assertFalse(PlaybackPolicy.completed(999, 1000, 100))
        assertTrue(PlaybackPolicy.completed(1000, 1000, 100))
    }
    @Test fun nextModesRespectSequenceAndGaps() {
        val episodes = (1..5).toList()
        assertEquals(4, PlaybackPolicy.next(episodes, 3, setOf(1, 3, 4), "sequence"))
        assertEquals(2, PlaybackPolicy.next(episodes, 3, setOf(1, 3, 4), "unwatched"))
        assertEquals(2, PlaybackPolicy.next(episodes, 5, setOf(1, 3, 4, 5), "unwatched"))
        assertNull(PlaybackPolicy.next(episodes, 5, episodes.toSet(), "sequence"))
    }
    @Test fun qualityCeilingNeverFallsUpward() {
        val result = PlaybackPolicy.ordered(listOf(source("4K"), source("FHD"), source("HD"), source("SD")), Settings(quality = "HD", qualityCeiling = true))
        assertEquals(listOf("HD", "SD"), result.map { it.quality })
    }
    @Test fun versionAndAutomaticQualityOrdering() {
        val sources = listOf(source("HD"), source("SD", "dub"), source("FHD", "dub"))
        assertEquals(source("FHD", "dub"), PlaybackPolicy.ordered(sources, Settings(quality = "Auto", preferDub = true)).first())
    }
    @Test fun queueSurvivesSerializationIncludingFailures() {
        val original = LibraryData(queue = listOf(QueuedEpisode("test", 11, "Title", "", "job", true, "Host unavailable")))
        assertEquals(original, Json.decodeFromString(LibraryData.serializer(), Json.encodeToString(LibraryData.serializer(), original)))
    }
    @Test fun nativeRestoreKeepsDeviceFilesButNeverRestoresAutomationOrQueue() {
        val local = DownloadRecord(8, "local/1", "local", 1, "Local", "HD", "host", "file.mp4")
        val incoming = LibraryData(follows = mapOf("show" to FollowedAnime("show", "Show")),
            settings = Settings(autoDownload = true), downloads = listOf(local.copy(id = 999)),
            queue = listOf(QueuedEpisode("show", 1, "Show", "", "foreign")))
        val (restored, _) = Backup.restore(Json { encodeDefaults = true }.encodeToString(LibraryData.serializer(), incoming), LibraryData(downloads = listOf(local)))
        assertEquals(listOf(local), restored.downloads)
        assertFalse(restored.settings.autoDownload)
        assertTrue(restored.queue.isEmpty())
        assertTrue(restored.pendingAuto.isEmpty())
        assertEquals("Show", restored.follows["show"]?.title)
    }
    @Test fun invalidBackupIsRejectedWithoutChangingCurrentData() {
        val current = LibraryData(follows = mapOf("safe" to FollowedAnime("safe", "Safe")))
        assertThrows(Exception::class.java) { Backup.restore("{}", current) }
        assertThrows(Exception::class.java) { Backup.restore("not json", current) }
        val invalid = LibraryData(follows = mapOf("show" to FollowedAnime("different", "Bad")))
        assertThrows(Exception::class.java) { Backup.restore(Json.encodeToString(LibraryData.serializer(), invalid), current) }
        assertEquals(1, current.follows.size)
    }
    @Test fun extensionImportUnionsProgressAndKeepsExistingNotes() {
        val current = LibraryData(follows = mapOf("show" to FollowedAnime("show", "Show", notes = "Keep")), watched = mapOf("show" to setOf(1)))
        val (restored, _) = Backup.restore("""{"format":"anime-orbit","schema":1,"list":[{"url":"https://witanime.site/anime/show","title":"Other","knownEpisodes":[1,2],"watchedEpisodes":[2]}]}""", current)
        assertEquals(setOf(1, 2), restored.watched["show"])
        assertEquals("Keep", restored.follows["show"]?.notes)
    }
    @Test fun disablingAutomationRemovesOnlyAutomaticPendingWork() {
        val manual = QueuedEpisode("show", 1, "Show", "", "manual")
        val automatic = manual.copy(number = 2, id = "auto", automatic = true)
        val data = LibraryData(queue = listOf(manual, automatic), pendingAuto = listOf(PendingDownload("show", 3, "Show", "")))
        val changed = data.withSettings(Settings(autoDownload = false))
        assertEquals(listOf(manual), changed.queue)
        assertTrue(changed.pendingAuto.isEmpty())
    }
    @Test fun duplicateQueueEntriesAreRejectedButFailedDownloadsCanBeResolvedAgain() {
        val job = QueuedEpisode("show", 1, "Show", "", "one")
        val failed = DownloadRecord(1, "show/1", "show", 1, "Show", "HD", "host", "file", state = "failed")
        val retried = LibraryData(downloads = listOf(failed)).appendQueue(listOf(job, job.copy(id = "duplicate")))
        assertEquals(listOf(job), retried.queue)
        assertEquals(retried, retried.appendQueue(listOf(job.copy(id = "another"))))
        assertTrue(LibraryData(downloads = listOf(failed.copy(state = "done"))).appendQueue(listOf(job)).queue.isEmpty())
    }
}
