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
import java.util.UUID

data class DownloadJob(val ref: EpisodeRef, val title: String, val poster: String, val id: String = UUID.randomUUID().toString())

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
    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()
    private val manager = context.getSystemService(DownloadManager::class.java)

    /** Adds episodes, skipping ones already queued or already downloaded. Returns how many were added. */
    fun add(newJobs: List<DownloadJob>): Int {
        val downloaded = library.value.downloads.map { it.key }.toSet()
        var added = 0
        _jobs.value = _jobs.value + newJobs.filter { job ->
            (job.ref.key !in downloaded && _jobs.value.none { it.ref.key == job.ref.key }).also { if (it) added++ }
        }
        return added
    }

    fun finish(job: DownloadJob) { _jobs.value = _jobs.value.filterNot { it.id == job.id } }

    fun clear() { _jobs.value = emptyList() }

    /** Hands a resolved file URL to DownloadManager, with the cookies and headers the host expects. */
    fun enqueueFile(job: DownloadJob, url: String, userAgent: String, contentDisposition: String?, mimeType: String?,
                    referer: String?, quality: String, host: String): Long {
        // Hosts often send video as application/octet-stream (guessed as .bin); tested: those files are MP4.
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType).substringAfterLast('.', "").lowercase()
        val extension = guessed.takeIf { it in KNOWN_EXTENSIONS } ?: "mp4"
        val title = sanitize(job.title).ifEmpty { job.ref.slug }
        val label = job.ref.number?.let { "$title - E${it.toString().padStart(2, '0')}" } ?: title
        val fileName = "$label [$quality].$extension"
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(label)
            .setDescription("Anime Orbit · $host $quality")
            .setMimeType(mimeType)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "Anime Orbit/$title/$fileName")
            .addRequestHeader("User-Agent", userAgent)
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        referer?.let { request.addRequestHeader("Referer", it) }
        val id = manager.enqueue(request)
        library.addDownload(DownloadRecord(id, job.ref.key, job.ref.slug, job.ref.number ?: 0, job.title, quality, host, fileName, poster = job.poster))
        return id
    }

    /** Records a stream download and queues it for the background worker. */
    fun enqueueStream(job: DownloadJob, stream: com.animeorbit.app.site.CapturedStream, quality: String, server: String) {
        val id = -System.currentTimeMillis()
        val title = job.title.ifEmpty { job.ref.slug }
        val label = job.ref.number?.let { "$title - E${it.toString().padStart(2, '0')}" } ?: title
        library.addDownload(DownloadRecord(
            id = id, key = job.ref.key, slug = job.ref.slug, number = job.ref.number ?: 0, title = title,
            quality = quality, host = server, fileName = "$label [$quality]", poster = job.poster,
            kind = "stream", streamUrl = stream.url, headers = stream.playbackHeaders(), state = "queued"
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
        library.editDownload(record.id) { it.copy(state = "queued", error = "") }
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
