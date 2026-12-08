package com.animeorbit.app.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import com.animeorbit.app.data.DownloadRecord
import com.animeorbit.app.data.Library
import com.animeorbit.app.site.EpisodeRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import com.animeorbit.app.data.QueuedEpisode
import com.animeorbit.app.data.appendQueue
import java.util.UUID

data class DownloadJob(val ref: EpisodeRef, val title: String, val poster: String, val id: String = UUID.randomUUID().toString(), val automatic: Boolean = false, val error: String = "")

data class FileStatus(val status: Int, val downloaded: Long, val total: Long, val reason: Int, val localUri: String?) {
    val running get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING
    val done get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed get() = status == DownloadManager.STATUS_FAILED
    val paused get() = status == DownloadManager.STATUS_PAUSED
}

/**
 * Episodes waiting to be resolved into a file (done by DownloadSheet, one at
 * a time), and the files themselves, handed to Android's DownloadManager so
 * they continue in the background with a system notification.
 */
class DownloadQueue(private val context: Context, private val library: Library) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val jobs: StateFlow<List<DownloadJob>> = library.state.map { data -> data.queue.map { it.job() } }
        .stateIn(scope, SharingStarted.Eagerly, library.value.queue.map { it.job() })
    private val manager = context.getSystemService(DownloadManager::class.java)
    private fun QueuedEpisode.job() = DownloadJob(EpisodeRef(slug, number.takeIf { it > 0 }), title, poster, id, automatic, error)
    private fun DownloadJob.saved() = QueuedEpisode(ref.slug, ref.number ?: 0, title, poster, id, automatic, error)

    fun add(newJobs: List<DownloadJob>): Int {
        var added = 0
        library.update { data ->
            val next = data.appendQueue(newJobs.map { it.saved() })
            added = next.queue.size - data.queue.size
            next
        }
        return added
    }
    fun finish(job: DownloadJob) = library.update { it.copy(queue = it.queue.filterNot { q -> q.id == job.id }) }
    fun fail(job: DownloadJob, error: String) = library.update { data ->
        data.copy(queue = data.queue.map { if (it.id == job.id) it.copy(error = error.take(300)) else it })
    }
    fun retry(job: DownloadJob) = library.update { data -> data.copy(queue = data.queue.map { if (it.id == job.id) it.copy(error = "") else it }) }
    fun clear() = library.update { it.copy(queue = emptyList()) }
    fun cancelAutomatic() {
        androidx.work.WorkManager.getInstance(context).cancelAllWorkByTag("orbit-automatic")
        library.value.downloads.filter { it.automatic && it.state in setOf("queued", "downloading") }.forEach { record ->
            if (!record.isStream) manager.remove(record.id)
            library.editDownload(record.id) { it.copy(state = "failed", error = "Automatic downloads disabled") }
        }
    }
    fun reconcile() {
        val records = library.value.downloads
        val states = status(records.filterNot { it.isStream }.map { it.id })
        val missingStreams = records.filter { it.isStream && it.state == "done" && StreamStore.cache(context).getCachedLength(it.streamUrl, 0, 1) <= 0 }.map { it.id }.toSet()
        library.update { data -> data.copy(downloads = data.downloads.map { record ->
            if (record.isStream) {
                if (record.id in missingStreams) record.copy(state = "missing", error = "Saved media is missing") else record
            } else record.copy(state = when {
                states[record.id]?.done == true -> "done"
                states[record.id]?.failed == true -> "failed"
                states[record.id] == null -> "missing"
                else -> "downloading"
            })
        }) }
    }
    /** Called on IO, never in a composition/frame callback. */
    fun completed(key: String): DownloadRecord? = completedRecords(library.value.downloads.filter { it.key == key }).firstOrNull()
    fun completedFor(slug: String): List<DownloadRecord> = completedRecords(library.value.downloads.filter { it.slug == slug })
    private fun completedRecords(records: List<DownloadRecord>): List<DownloadRecord> {
        val states = status(records.filterNot { it.isStream }.map { it.id })
        val missing = mutableSetOf<Long>()
        val complete = records.filter { record ->
            val available = if (record.isStream) record.state == "done" && StreamStore.cache(context).getCachedLength(record.streamUrl, 0, 1) > 0
            else states[record.id]?.done == true && runCatching {
                manager.openDownloadedFile(record.id)?.use { true } ?: false
            }.getOrDefault(false)
            if (!available && (record.state == "done" || (!record.isStream && states[record.id]?.done == true))) missing += record.id
            available
        }
        if (missing.isNotEmpty()) library.update { data -> data.copy(downloads = data.downloads.map {
            if (it.id in missing) it.copy(state = "missing", error = "Saved media is missing") else it
        }) }
        return complete
    }

    /** Hands a resolved file URL to DownloadManager, with the cookies and headers the host expects. */
    fun enqueueFile(job: DownloadJob, url: String, userAgent: String, contentDisposition: String?, mimeType: String?,
                    referer: String?, quality: String, host: String): Long {
        // Hosts often send video as application/octet-stream (guessed as .bin); tested: those files are MP4.
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType).substringAfterLast('.', "").lowercase()
        val extension = guessed.takeIf { it in KNOWN_EXTENSIONS } ?: "mp4"
        val title = sanitize(job.title).ifEmpty { job.ref.slug }
        val label = job.ref.number?.let { "$title - E${it.toString().padStart(2, '0')}" } ?: title
        val fileName = "$label [$quality].$extension"
        if (job.automatic) require(library.value.settings.autoDownload) { "Automatic downloads disabled" }
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(label)
            .setDescription("Anime Orbit · $host $quality")
            .setMimeType(mimeType)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "Anime Orbit/$title/$fileName")
            .addRequestHeader("User-Agent", userAgent)
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        referer?.let { request.addRequestHeader("Referer", it) }
        if (job.automatic && library.value.settings.autoDownloadWifiOnly) request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
        val id = manager.enqueue(request)
        library.addDownload(DownloadRecord(id, job.ref.key, job.ref.slug, job.ref.number ?: 0, job.title, quality, host, fileName, poster = job.poster, automatic = job.automatic))
        return id
    }

    /** Records a stream download and queues it for the background worker. */
    fun enqueueStream(job: DownloadJob, stream: com.animeorbit.app.site.CapturedStream, quality: String, server: String) {
        if (job.automatic) require(library.value.settings.autoDownload) { "Automatic downloads disabled" }
        val id = -java.util.UUID.randomUUID().mostSignificantBits.ushr(1).coerceAtLeast(1)
        val title = job.title.ifEmpty { job.ref.slug }
        val label = job.ref.number?.let { "$title - E${it.toString().padStart(2, '0')}" } ?: title
        library.addDownload(DownloadRecord(
            id = id, key = job.ref.key, slug = job.ref.slug, number = job.ref.number ?: 0, title = title,
            quality = quality, host = server, fileName = "$label [$quality]", poster = job.poster,
            kind = "stream", streamUrl = stream.url, headers = stream.playbackHeaders(), state = "queued", progressive = !stream.isHls,
            automatic = job.automatic, unmeteredOnly = job.automatic && library.value.settings.autoDownloadWifiOnly
        ))
        StreamStore.enqueue(context, id)
    }

    /** Removes any download: stops a running stream download and deletes its data, or deletes the file. */
    fun deleteAny(record: DownloadRecord, userAgent: String) {
        if (record.isStream) {
            StreamStore.cancel(context, record.id)
            library.removeDownload(record.id)
            Thread { StreamStore.remove(context, record, userAgent) }.start()
        } else delete(record.id)
    }

    /** Starts a failed stream download again. */
    fun retryStream(record: DownloadRecord) {
        library.editDownload(record.id) { it.copy(state = "queued", error = "", automatic = false, unmeteredOnly = false) }
        StreamStore.enqueue(context, record.id)
    }

    fun status(ids: Collection<Long>): Map<Long, FileStatus> {
        if (ids.isEmpty()) return emptyMap()
        val result = mutableMapOf<Long, FileStatus>()
        manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val status = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val done = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val total = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val reason = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
            val local = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            while (cursor.moveToNext()) {
                result[cursor.getLong(id)] = FileStatus(cursor.getInt(status), cursor.getLong(done), cursor.getLong(total),
                    cursor.getInt(reason), cursor.getString(local))
            }
        }
        return result
    }

    /** A content:// URI ExoPlayer can play, once the file is complete. */
    fun playableUri(id: Long): Uri? = manager.getUriForDownloadedFile(id)

    /** Removes the download and deletes its file. */
    fun delete(id: Long) {
        manager.remove(id)
        library.removeDownload(id)
    }

    private companion object {
        val KNOWN_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "zip", "rar", "7z")
    }

    private fun sanitize(value: String) = value.replace(Regex("""[<>:"/\\|?*\u0000-\u001f]"""), " ")
        .replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ').take(80)
}
