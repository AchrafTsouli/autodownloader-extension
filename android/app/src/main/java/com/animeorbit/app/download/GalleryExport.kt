package com.animeorbit.app.download

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.compose.runtime.mutableStateMapOf
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.animeorbit.app.data.DownloadRecord
import java.io.File

/**
 * "Save to gallery": turns a saved stream (HLS segments inside the app) into
 * one MP4 in Movies/Anime Orbit/<anime>/. The video is copied, not re-encoded
 * (Transformer transmuxes when nothing is edited), so it is quick and lossless.
 */
@OptIn(UnstableApi::class)
object GalleryExport {
    /** Per download: "45%", "Saved to gallery", or "Failed: …". */
    val status = mutableStateMapOf<Long, String>()

    fun start(context: Context, record: DownloadRecord, userAgent: String) {
        if (status[record.id]?.endsWith("%") == true) return
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val output = File(app.cacheDir, "export-${record.id}.mp4").apply { delete() }
        val sources = DefaultMediaSourceFactory(StreamStore.dataSource(app, record, userAgent))
        val loader = DefaultAssetLoaderFactory(app, DefaultDecoderFactory.Builder(app).build(), Clock.DEFAULT, sources, DataSourceBitmapLoader(app))
        status[record.id] = "0%"
        lateinit var transformer: Transformer
        val progress = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) status[record.id] = "${progress.progress}%"
                if (status[record.id]?.endsWith("%") == true) main.postDelayed(this, 500)
            }
        }
        transformer = Transformer.Builder(app)
            .setAssetLoaderFactory(loader)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    status[record.id] = "Copying to gallery…"
                    Thread {
                        status[record.id] = runCatching { copyToGallery(app, output, record); "Saved to gallery" }
                            .getOrElse { "Failed: ${it.message}" }
                        output.delete()
                    }.start()
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    status[record.id] = "Failed: ${exportException.errorCodeName}"
                    output.delete()
                }
            })
            .build()
        transformer.start(StreamStore.mediaItem(record), output.absolutePath)
        main.postDelayed(poll, 500)
    }

    private fun copyToGallery(context: Context, file: File, record: DownloadRecord) {
        val folder = record.title.replace(Regex("""[<>:"/\\|?*\u0000-\u001f]"""), " ").trim().take(80).ifEmpty { "Anime" }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${record.fileName}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Anime Orbit/$folder")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("The gallery refused the file")
        resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
    }
}
