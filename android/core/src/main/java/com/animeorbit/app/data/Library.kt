package com.animeorbit.app.data

import com.animeorbit.app.site.AnimeDetails
import com.animeorbit.app.site.EpisodeRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

val STATUSES = listOf("Watching", "Planning", "Completed", "On hold", "Dropped", "Rewatching")

@Serializable
data class FollowedAnime(
    val slug: String,
    val title: String,
    val poster: String = "",
    val isMovie: Boolean = false,
    val status: String = "Watching",
    val rating: Int = 0,
    val notes: String = "",
    val favorite: Boolean = false,
    val tags: List<String> = emptyList(),
    val knownEpisodes: List<Int> = emptyList(),
    val notify: Boolean = true,
    /** Episode where the anime was dropped or put on hold (shown in the library). */
    val stoppedAt: Int? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastCheckedAt: Long = 0,
    val lastNewEpisodeAt: Long = 0
)

@Serializable
data class Progress(
    val key: String,
    val slug: String,
    val number: Int,          // 0 for a movie
    val title: String,
    val poster: String = "",
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val fraction get() = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f
    val ref get() = EpisodeRef(slug, number.takeIf { it > 0 })
}

@Serializable
data class DownloadRecord(
    val id: Long,             // DownloadManager id for files; negative for stream downloads
    val key: String,
    val slug: String,
    val number: Int,
    val title: String,
    val quality: String,
    val host: String,
    val fileName: String,
    val createdAt: Long = System.currentTimeMillis(),
    val poster: String = "",
    /** "file": a host's file in Movies/; "stream": the HLS stream saved inside the app. */
    val kind: String = "file",
    val streamUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val variant: Int = -1,
    val audioTracks: List<Int> = emptyList(),
    val subtitleTracks: List<Int> = emptyList(),
    val state: String = "",   // stream downloads: queued, downloading, done, failed
    val percent: Float = 0f,
    val bytes: Long = 0,
    val error: String = "",
    val unmeteredOnly: Boolean = false,
    val automatic: Boolean = false,
    /** A single video file (MP4, MEGA, videa) rather than an HLS playlist. */
    val progressive: Boolean = false
) {
    val isStream get() = kind == "stream"
    /** Older records only knew HLS and `.mp4` addresses. */
    val isProgressiveStream get() = progressive || streamUrl.substringBefore('?').endsWith(".mp4", true) || streamUrl.startsWith("mega://")
}

@Serializable
data class Settings(
    val quality: String = "FHD",
    /** Quality sent to the TV when casting; separate so a data-saving phone setting does not shrink the TV picture. */
    val castQuality: String = "FHD",
    val serverOrder: List<String> = listOf("yonaplay", "mega", "videa", "uqload", "videas", "hgcloud"),
    // Workupload and Gofile serve the MP4 itself; MediaFire serves a .zip that needs unzipping.
    val downloadHosts: List<String> = listOf("workupload", "gofile", "mediafire", "send"),
    val autoNext: Boolean = true,
    val notifications: Boolean = true,
    val skipSeconds: Int = 90,
    val landscapePlayer: Boolean = true,
    /** Download new episodes of anime you are Watching as soon as they come out. */
    val autoDownload: Boolean = false,
    val autoDownloadWifiOnly: Boolean = true,
    /** Pure-black backgrounds (AMOLED screens turn those pixels off). */
    val amoled: Boolean = false,
    /** Color palette: "violet", "cyber", "aurora", "crimson", "gold", "sakura". */
    val themePalette: String = "violet",
    /** Surface mode: "obsidian", "amoled", "light" (empty falls back to [amoled]). */
    val themeMode: String = "",
    /** Adapt Home and Anime Detail ambient glow to the active poster. */
    val adaptiveAura: Boolean = true,
    /** Play the dubbed version first when an episode has one. */
    val preferDub: Boolean = false,
    /** "stream": save the video stream inside the app (fast); "host": a file-host MP4 in Movies/. */
    val downloadMethod: String = "stream",
    /** Segments downloaded at once. Tested: hgcloud caps each connection near 1.1-1.4 MB/s. */
    val downloadConnections: Int = 32,
    /** Player picture enhancement: off, sharpen, strong, upscale (see ui/Enhance.kt). */
    val enhance: String = "sharpen",
    val askedNotifications: Boolean = false,
    val watchedThreshold: Int = 85,
    val qualityCeiling: Boolean = false,
    val nextMode: String = "sequence",
    val nextCountdown: Int = 5,
    val seekSeconds: Int = 10,
    val playbackSpeed: Float = 1f,
    val resizeMode: String = "fit",
    val subtitleSize: Float = 1f,
    val subtitleBackground: Boolean = true,
    val subtitleDelayMs: Long = 0,
    val language: String = "en",
    /** WitAnime's address; change it in Settings > Site if the site moves again. */
    val siteOrigin: String = com.animeorbit.app.site.Site.DEFAULT_ORIGIN,
    /** Hardware loudness boost percentage (0..200) applied via LoudnessEnhancer. */
    val audioBoost: Int = 0,
    /** Automatically remove downloaded episode files once marked watched. */
    val autoDeleteWatchedDownloads: Boolean = false,
    /** Recent search queries (newest first, up to 10). */
    val recentSearches: List<String> = emptyList(),
    /** Optional AniList personal access token for 2-way watch progress sync. */
    val anilistToken: String = "",
    val anilistUser: String = "",
    /** Learned per streaming server: > 0 plays natively, -2 never does (see player/NativeServers.kt). */
    val nativeScores: Map<String, Int> = emptyMap()
) {
    /** Effective surface mode: "obsidian", "amoled", or "light". */
    val resolvedThemeMode: String get() = themeMode.ifEmpty { if (amoled) "amoled" else "obsidian" }
}

@Serializable
data class PendingDownload(val slug: String, val number: Int, val title: String, val poster: String)

@Serializable
data class QueuedEpisode(val slug: String, val number: Int, val title: String, val poster: String,
    val id: String, val automatic: Boolean = false, val error: String = "")

@Serializable
data class LibraryData(
    val follows: Map<String, FollowedAnime> = emptyMap(),
    /** Watched episode numbers per anime slug (0 = the movie itself). */
    val watched: Map<String, Set<Int>> = emptyMap(),
    val progress: Map<String, Progress> = emptyMap(),
    val downloads: List<DownloadRecord> = emptyList(),
    val settings: Settings = Settings(),
    /** Where the opening starts in each anime (ms), learned from the skip button. */
    val introStarts: Map<String, Long> = emptyMap(),
    /** Upload time of recent episodes ("slug/number"), from the site's newest-episodes sitemap. */
    val releases: Map<String, Long> = emptyMap(),
    /** New episodes waiting to be auto-downloaded the next time the app is open. */
    val pendingAuto: List<PendingDownload> = emptyList(),
    val queue: List<QueuedEpisode> = emptyList()
) {
    fun isWatched(ref: EpisodeRef) = (ref.number ?: 0) in watched[ref.slug].orEmpty()
    fun progressOf(ref: EpisodeRef) = progress[ref.key]
}

/** Everything the app remembers, in one JSON file in [dir] (the phone's app files, or the desktop app's data folder). */
class Library(dir: File) {
    private val file = File(dir, "library.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val lock = Any()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryData> = _state.asStateFlow()
    val value get() = _state.value

    fun update(transform: (LibraryData) -> LibraryData) = synchronized(lock) {
        val next = transform(_state.value)
        if (next != _state.value) {
            _state.value = next
            save(next)
        }
    }

    fun follow(details: AnimeDetails) = update { data ->
        val existing = data.follows[details.slug]
        val item = existing?.copy(title = details.title, poster = details.poster.ifEmpty { existing.poster },
            knownEpisodes = (existing.knownEpisodes + details.episodes).distinct().sorted())
            ?: FollowedAnime(details.slug, details.title, details.poster, details.isMovie,
                status = "Watching", knownEpisodes = details.episodes)
        data.copy(follows = data.follows + (details.slug to item))
    }

    fun unfollow(slug: String) = update { it.copy(follows = it.follows - slug) }

    fun editFollow(slug: String, change: (FollowedAnime) -> FollowedAnime) = update { data ->
        val item = data.follows[slug] ?: return@update data
        data.copy(follows = data.follows + (slug to change(item)))
    }

    fun setWatched(ref: EpisodeRef, watched: Boolean) = setWatched(ref.slug, listOf(ref.number ?: 0), watched)

    fun setWatched(slug: String, numbers: Collection<Int>, watched: Boolean) = update { data ->
        val current = data.watched[slug].orEmpty()
        val next = if (watched) current + numbers else current - numbers.toSet()
        data.copy(watched = data.watched + (slug to next))
    }

    fun saveProgress(ref: EpisodeRef, title: String, poster: String, positionMs: Long, durationMs: Long) = update { data ->
        if (durationMs <= 0 || positionMs < 0) return@update data
        val previous = data.progress[ref.key]
        if (previous != null && kotlin.math.abs(previous.positionMs - positionMs) < 1_000 && previous.durationMs == durationMs) return@update data
        val entry = Progress(ref.key, ref.slug, ref.number ?: 0, title, poster, positionMs, durationMs)
        var next = data.copy(progress = (data.progress + (ref.key to entry)).entries
            .sortedByDescending { it.value.updatedAt }.take(300).associate { it.key to it.value })
        // Watched once 85 % of the episode has played, together with every earlier episode.
        if (com.animeorbit.app.player.PlaybackPolicy.completed(positionMs, durationMs, data.settings.watchedThreshold)) next = withWatchedThrough(next, ref)
        next
    }

    /** Marks [ref] watched and every episode before it (nobody watches episode 11 before 1-10). */
    fun setWatchedThrough(ref: EpisodeRef) = update { withWatchedThrough(it, ref) }

    private fun withWatchedThrough(data: LibraryData, ref: EpisodeRef): LibraryData {
        val n = ref.number ?: 0
        // Use the anime's real episode numbers when known (a season may start at 13).
        val through = com.animeorbit.app.player.PlaybackPolicy.watchedThrough(data.follows[ref.slug]?.knownEpisodes.orEmpty(), n)
        return data.copy(watched = data.watched + (ref.slug to (data.watched[ref.slug].orEmpty() + through)))
    }

    fun removeProgress(key: String) = update { it.copy(progress = it.progress - key) }

    /** Puts back a Continue-watching entry removed by mistake (Undo). */
    fun restoreProgress(entry: Progress) = update { it.copy(progress = it.progress + (entry.key to entry)) }

    fun setIntroStart(slug: String, startMs: Long) = update { it.copy(introStarts = it.introStarts + (slug to startMs)) }

    fun addReleases(found: Map<String, Long>) = update { data ->
        data.copy(releases = (data.releases + found).entries.sortedByDescending { it.value }.take(500).associate { it.key to it.value })
    }

    fun addDownload(record: DownloadRecord) = update { it.copy(downloads = listOf(record) + it.downloads) }

    fun removeDownload(id: Long) = update { data -> data.copy(downloads = data.downloads.filterNot { it.id == id }) }

    fun editDownload(id: Long, change: (DownloadRecord) -> DownloadRecord) = update { data ->
        data.copy(downloads = data.downloads.map { if (it.id == id) change(it) else it })
    }

    /**
     * Follows (or re-files) an anime under [status]. Completed marks every
     * known episode watched; Dropped / On hold remember the last watched episode.
     */
    fun setStatus(slug: String, status: String, markAllWatched: Boolean = status == "Completed") = update { data ->
        val item = data.follows[slug] ?: return@update data
        val watched = data.watched[slug].orEmpty()
        val stopped = if (status in setOf("Dropped", "On hold")) (watched.maxOrNull() ?: 0) else null
        var next = data.copy(follows = data.follows + (slug to item.copy(status = status, stoppedAt = stopped)))
        if (markAllWatched && (item.isMovie || item.knownEpisodes.isNotEmpty())) {
            next = next.copy(watched = next.watched + (slug to (watched + if (item.isMovie) listOf(0) else item.knownEpisodes)))
        }
        next
    }

    fun settings(change: (Settings) -> Settings) = update { data ->
        data.withSettings(change(data.settings))
    }

    /**
     * Moves the app to a new WitAnime address: saves it and rewrites stored
     * poster addresses that pointed at the old one (anime pages are stored by
     * slug, so they follow automatically).
     */
    fun changeSite(origin: String) = update { data ->
        val old = com.animeorbit.app.site.Site.ORIGIN
        com.animeorbit.app.site.Site.use(origin)
        data.withSiteMigrated(old).copy(settings = data.settings.copy(siteOrigin = com.animeorbit.app.site.Site.ORIGIN))
    }

    fun exportJson(): String = json.encodeToString(LibraryData.serializer(), value)

    fun replaceAll(data: LibraryData) = update { data }

    fun saveRecovery() = synchronized(lock) { File(file.parentFile, "library-recovery.json").writeText(exportJson()) }
    fun recover(): Boolean {
        val recovery = File(file.parentFile, "library-recovery.json")
        if (!recovery.exists()) return false
        replaceAll(json.decodeFromString(LibraryData.serializer(), recovery.readText()))
        return true
    }

    private fun load(): LibraryData {
        if (!file.exists()) return LibraryData()
        return runCatching {
            val data = json.decodeFromString(LibraryData.serializer(), file.readText())
            var settings = data.settings
            if (settings.skipSeconds == 85) settings = settings.copy(skipSeconds = 90)
            if ("yonaplay" !in settings.serverOrder) {
                val upgraded = listOf("yonaplay") + settings.serverOrder.filter { it != "hgcloud" } +
                    settings.serverOrder.filter { it == "hgcloud" }
                settings = settings.copy(serverOrder = upgraded)
            }
            if (settings != data.settings) data.copy(settings = settings) else data
        }.getOrElse {
            val damaged = File(file.parentFile, "library-damaged-${System.currentTimeMillis()}.json")
            if (!file.renameTo(damaged)) { file.copyTo(damaged); file.delete() }
            val backup = File(file.parentFile, "library-last-good.json")
            runCatching { json.decodeFromString(LibraryData.serializer(), backup.readText()) }.getOrDefault(LibraryData())
        }
    }

    // Saving happens on a background thread so playback and scrolling never wait for the disk;
    // only the newest state is written when several changes arrive together.
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val pending = java.util.concurrent.atomic.AtomicReference<LibraryData?>(null)

    private fun save(data: LibraryData) {
        if (pending.getAndSet(data) == null) writer.execute { pending.getAndSet(null)?.let { write(it) } }
    }

    private fun write(data: LibraryData) {
        val temp = File(file.parentFile, "library.json.tmp")
        temp.writeText(json.encodeToString(LibraryData.serializer(), data))
        if (file.exists()) file.copyTo(File(file.parentFile, "library-last-good.json"), overwrite = true)
        java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
