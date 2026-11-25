package com.animeorbit.app.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.C
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.upstream.ParsingLoadable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.offline.HlsDownloader
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.R
import com.animeorbit.app.data.DownloadRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Stream downloads: the HLS stream the player uses (hgcloud), saved segment by
 * segment into the app's own storage and played back from there offline.
 * Faster and more reliable than file hosts (no host pages, captchas or zips),
 * but the episode lives inside the app rather than in the gallery.
 */
@OptIn(UnstableApi::class)
object StreamStore {
    @Volatile private var cache: SimpleCache? = null

    /**
     * One client for every download: keeps up to 48 connections alive, so
     * parallel segments reuse them instead of a new TLS handshake each time
     * (the platform HTTP stack keeps only 5 per host).
     */
    val httpClient: okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(48, 5, TimeUnit.MINUTES))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun cache(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(File(context.filesDir, "streams"), NoOpCacheEvictor(), StandaloneDatabaseProvider(context.applicationContext))
            .also { cache = it }
    }

    fun dataSource(context: Context, record: DownloadRecord, userAgent: String): CacheDataSource.Factory {
        val http = OkHttpDataSource.Factory(httpClient).setUserAgent(userAgent).setDefaultRequestProperties(record.headers)
        return CacheDataSource.Factory().setCache(cache(context)).setUpstreamDataSourceFactory(http)
    }

    fun mediaItem(record: DownloadRecord): MediaItem = MediaItem.Builder()
        .setUri(record.streamUrl)
        .setMimeType(MimeTypes.APPLICATION_M3U8)
        .apply { if (record.variant >= 0) setStreamKeys(listOf(StreamKey(HlsMultivariantPlaylist.GROUP_INDEX_VARIANT, record.variant))) }
        .build()

    fun remove(context: Context, record: DownloadRecord, userAgent: String) {
        runCatching { HlsDownloader(mediaItem(record), dataSource(context, record, userAgent)).remove() }
    }

    fun enqueue(context: Context, recordId: Long) {
        val request = OneTimeWorkRequestBuilder<StreamDownloadWorker>()
            .setInputData(workDataOf(StreamDownloadWorker.KEY_ID to recordId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .addTag(tag(recordId))
            .build()
        // One at a time, in the order they were asked for.
        WorkManager.getInstance(context).enqueueUniqueWork("stream-downloads", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun cancel(context: Context, recordId: Long) = WorkManager.getInstance(context).cancelAllWorkByTag(tag(recordId))

    private fun tag(id: Long) = "stream-$id"

    const val CHANNEL = "downloads"

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }
}

@OptIn(UnstableApi::class)
class StreamDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OrbitApp
        val id = inputData.getLong(KEY_ID, 0)
        var record = app.library.value.downloads.firstOrNull { it.id == id } ?: return Result.success()
        if (record.state == "done") return Result.success()
        setForeground(foreground(record, 0))
        app.library.editDownload(id) { it.copy(state = "downloading", error = "") }
        return try {
            downloadParallel(app, record)
            app.library.editDownload(id) { it.copy(state = "done", percent = 100f) }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val retry = runAttemptCount < 3
            app.library.editDownload(id) {
                it.copy(state = if (retry) "queued" else "failed", error = error.message ?: error.javaClass.simpleName)
            }
            if (retry) Result.retry() else Result.failure()
        }
    }

    /**
     * Media3's HlsDownloader fetches segments one after another over one
     * connection. Tested: the host caps each connection near 1.1-1.4 MB/s
     * (1 connection 1.4 MB/s, 6 connections 6.7 MB/s), so speed comes from
     * fetching many segments at once (Settings: download connections), into
     * the same cache under the same keys, so offline playback is unchanged.
     */
    private suspend fun downloadParallel(app: OrbitApp, start: DownloadRecord) = withContext(Dispatchers.IO) {
        val factory = StreamStore.dataSource(applicationContext, start, app.userAgent)
        val parser = HlsPlaylistParser()
        // Playlists are read through the cache, which also saves them for offline playback.
        val masterUri = Uri.parse(start.streamUrl)
        val top = ParsingLoadable.load(factory.createDataSource(), parser, masterUri, C.DATA_TYPE_MANIFEST)
        var record = start
        val mediaUri: Uri = if (top is HlsMultivariantPlaylist && top.variants.isNotEmpty()) {
            val index = if (record.variant in top.variants.indices) record.variant else chooseVariant(top, record.quality)
            if (index != record.variant) {
                app.library.editDownload(record.id) { it.copy(variant = index) }
                record = record.copy(variant = index)
            }
            top.variants[index].url
        } else masterUri
        val media = ParsingLoadable.load(factory.createDataSource(), parser, mediaUri, C.DATA_TYPE_MANIFEST) as? HlsMediaPlaylist
            ?: error("The stream has no playable episode list")

        // Everything playback will ask for: init segment, keys, then every segment.
        val specs = LinkedHashMap<String, DataSpec>()
        fun add(uri: Uri, offset: Long = 0, length: Long = C.LENGTH_UNSET.toLong()) {
            specs.getOrPut("$uri@$offset") { DataSpec.Builder().setUri(uri).setPosition(offset).setLength(length).build() }
        }
        for (segment in media.segments) {
            segment.initializationSegment?.let { init -> add(UriUtil.resolveToUri(media.baseUri, init.url), init.byteRangeOffset, init.byteRangeLength) }
            segment.fullSegmentEncryptionKeyUri?.let { add(UriUtil.resolveToUri(media.baseUri, it)) }
            add(UriUtil.resolveToUri(media.baseUri, segment.url), segment.byteRangeOffset, segment.byteRangeLength)
        }
        val total = specs.size
        val done = AtomicInteger(0)
        val bytes = AtomicLong(start.bytes) // continues the count after a retry
        var lastPercent = -1
        val gate = Semaphore(app.library.value.settings.downloadConnections.coerceIn(1, 48))
        coroutineScope {
            specs.values.map { spec ->
                async {
                    gate.withPermit {
                        // A slow segment is retried (already-saved bytes are kept) before the job gives up.
                        var attempt = 0
                        while (true) {
                            try {
                                runInterruptible {
                                    CacheWriter(factory.createDataSource(), spec, null) { _, _, newBytes -> bytes.addAndGet(newBytes) }.cache()
                                }
                                break
                            } catch (io: java.io.IOException) {
                                if (++attempt >= 3) throw io
                                kotlinx.coroutines.delay(1_000L * attempt)
                            }
                        }
                        val percent = done.incrementAndGet() * 100 / total
                        if (percent != lastPercent) {
                            lastPercent = percent
                            app.library.editDownload(record.id) { it.copy(percent = percent.toFloat(), bytes = bytes.get()) }
                            setForegroundAsync(foreground(record, percent))
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /** The variant whose height best matches the preferred quality (FHD 1080, HD 720, SD 480). */
    private fun chooseVariant(playlist: HlsMultivariantPlaylist, quality: String): Int {
        val target = when (quality) { "4K" -> 2160; "FHD" -> 1080; "HD" -> 720; else -> 480 }
        return playlist.variants.indices.minBy { index ->
            val height = playlist.variants[index].format.height.takeIf { it > 0 } ?: target
            kotlin.math.abs(height - target) * 10 + (if (height > target) 1 else 0)
        }
    }

    private fun foreground(record: DownloadRecord, percent: Int): ForegroundInfo {
        val label = record.title + if (record.number > 0) " · ${record.number}" else ""
        val notification = NotificationCompat.Builder(applicationContext, StreamStore.CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(label)
            .setContentText("Downloading · $percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(record.id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val KEY_ID = "id"
    }
}
