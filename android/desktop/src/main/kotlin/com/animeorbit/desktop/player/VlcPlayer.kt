package com.animeorbit.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormat
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.BufferFormatCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.RenderCallback
import uk.co.caprica.vlcj.player.embedded.videosurface.callback.format.RV32BufferFormat
import java.nio.ByteBuffer
import javax.swing.SwingUtilities

/**
 * libVLC playing into a Compose image: VLC decodes into a BGRA buffer, each
 * frame is copied into one of two Skia bitmaps (so drawing never reads a
 * frame being written), and [frame] tells Compose to redraw.
 *
 * VLC media player must be installed (64-bit); [available] says whether it was found.
 */
class VlcPlayer : AutoCloseable {
    // ---- state read by the UI (written on the UI thread) ----
    var image by mutableStateOf<ImageBitmap?>(null)
        private set
    /** Changes on every new frame, so the video redraws. */
    var frame by mutableIntStateOf(0)
        private set
    /** Width / height of the picture as it should be shown (pixel aspect included). */
    var aspect by mutableFloatStateOf(16f / 9f)
        private set
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(true)
        private set
    var timeMs by mutableLongStateOf(0L)
        private set
    var lengthMs by mutableLongStateOf(0L)
        private set
    var volume by mutableIntStateOf(100)
        private set
    var muted by mutableStateOf(false)
        private set
    var started by mutableStateOf(false)
        private set

    var onFinished: () -> Unit = {}
    var onError: (String) -> Unit = {}

    private val factory = MediaPlayerFactory("--quiet", "--no-video-title-show", "--no-snapshot-preview", "--no-osd")
    private val player: EmbeddedMediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()

    private var width = 0
    private var height = 0
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private val images = arrayOfNulls<ImageBitmap>(2)
    private var next = 0
    private var bytes = ByteArray(0)

    init {
        player.videoSurface().set(factory.videoSurfaces().newVideoSurface(Formats(), Renderer(), true))
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = ui { playing = true; buffering = false; started = true }
            override fun paused(mediaPlayer: MediaPlayer) = ui { playing = false }
            override fun stopped(mediaPlayer: MediaPlayer) = ui { playing = false }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) = ui { buffering = newCache < 100f }
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) = ui { timeMs = newTime; if (newTime > 0) buffering = false }
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) = ui { lengthMs = newLength }
            override fun finished(mediaPlayer: MediaPlayer) = ui { playing = false; onFinished() }
            override fun error(mediaPlayer: MediaPlayer) = ui { playing = false; onError("VLC could not play this stream") }
        })
    }

    /** Plays [mrl] from [startMs]. */
    fun play(mrl: String, startMs: Long = 0) {
        started = false; buffering = true; timeMs = startMs; lengthMs = 0
        val options = buildList {
            add(":network-caching=2500")
            add(":http-reconnect")
            if (startMs > 0) add(":start-time=${startMs / 1000.0}")
        }
        player.media().play(mrl, *options.toTypedArray())
        player.audio().setVolume(volume)
    }

    fun togglePause() { if (player.status().isPlaying) player.controls().setPause(true) else player.controls().play() }
    fun pause() = player.controls().setPause(true)
    fun resume() = player.controls().play()

    fun seekTo(ms: Long) {
        val target = ms.coerceIn(0, (lengthMs - 1_000).coerceAtLeast(0))
        player.controls().setTime(target)
        timeMs = target
    }

    fun seekBy(deltaMs: Long) = seekTo(timeMs + deltaMs)

    fun changeVolume(value: Int) {
        volume = value.coerceIn(0, 150)
        player.audio().setVolume(volume)
        if (volume > 0 && muted) toggleMute()
    }

    fun toggleMute() { muted = !muted; player.audio().isMute = muted }

    fun setRate(rate: Float) { player.controls().setRate(rate) }

    fun stop() { player.controls().stop() }

    override fun close() {
        runCatching { player.controls().stop() }
        runCatching { player.release() }
        runCatching { factory.release() }
    }

    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

    private inner class Formats : BufferFormatCallback {
        override fun getBufferFormat(sourceWidth: Int, sourceHeight: Int): BufferFormat {
            width = sourceWidth; height = sourceHeight
            val info = ImageInfo(sourceWidth, sourceHeight, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            // The screen may still be drawing the last frame of the previous video. Free the old
            // bitmaps only on the UI thread, after the screen has dropped them: freeing them here
            // crashed the app inside Skia when switching episodes (21 Dec 2026).
            val old = bitmaps.copyOf()
            for (i in 0..1) {
                bitmaps[i] = Bitmap().apply { allocPixels(info) }
                images[i] = bitmaps[i]!!.asComposeImageBitmap()
            }
            ui { image = null; old.forEach { it?.close() } }
            bytes = ByteArray(sourceWidth * sourceHeight * 4)
            return RV32BufferFormat(sourceWidth, sourceHeight)
        }

        override fun newFormatSize(bufferWidth: Int, bufferHeight: Int, displayWidth: Int, displayHeight: Int) {
            if (displayWidth > 0 && displayHeight > 0) ui { aspect = displayWidth.toFloat() / displayHeight }
        }

        override fun allocatedBuffers(buffers: Array<out ByteBuffer>) {}
    }

    private inner class Renderer : RenderCallback {
        override fun lock(mediaPlayer: MediaPlayer) {}
        override fun unlock(mediaPlayer: MediaPlayer) {}

        override fun display(mediaPlayer: MediaPlayer, nativeBuffers: Array<out ByteBuffer>, bufferFormat: BufferFormat, displayWidth: Int, displayHeight: Int) {
            val bitmap = bitmaps[next] ?: return
            val image = images[next] ?: return
            val buffer = nativeBuffers[0]
            val size = width * height * 4
            buffer.rewind()
            if (buffer.remaining() < size) return
            // Native to native copy into the bitmap's own pixels: no Java array, no allocation per frame.
            val pixels = bitmap.peekPixels()
            if (pixels != null) {
                val target = com.sun.jna.Pointer(pixels.addr).getByteBuffer(0, size.toLong())
                target.put(buffer.duplicate().also { it.limit(size) })
                bitmap.notifyPixelsChanged()
            } else {
                buffer.get(bytes, 0, size)
                bitmap.installPixels(bitmap.imageInfo, bytes, width * 4)
            }
            next = 1 - next
            ui { this@VlcPlayer.image = image; frame++ }
        }
    }

    companion object {
        /** True when libVLC (VLC media player) was found on this PC. */
        val available: Boolean by lazy { runCatching { NativeDiscovery().discover() }.getOrDefault(false) }
    }
}
