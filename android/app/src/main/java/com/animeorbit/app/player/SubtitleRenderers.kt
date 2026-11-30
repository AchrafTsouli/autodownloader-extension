package com.animeorbit.app.player

import android.content.Context
import android.os.Looper
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import java.util.concurrent.atomic.AtomicLong

/** Offsets only the text renderer's clock; audio/video and playback speed stay untouched. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SubtitleRenderers(context: Context, private val delayUs: AtomicLong) : DefaultRenderersFactory(context) {
    override fun buildTextRenderers(context: Context, output: TextOutput, looper: Looper, mode: Int, out: ArrayList<Renderer>) {
        val start = out.size
        super.buildTextRenderers(context, output, looper, mode, out)
        for (index in start until out.size) out[index] = object : ForwardingRenderer(out[index]) {
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - delayUs.get(), elapsedRealtimeUs)
            override fun resetPosition(positionUs: Long, joining: Boolean) = super.resetPosition(positionUs - delayUs.get(), joining)
        }
    }
}
