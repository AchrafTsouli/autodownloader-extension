package com.animeorbit.app.ui

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.Presentation

/**
 * Picture enhancement for the native player.
 *
 * A 1080p stream holds 1080p of detail; nothing can add real detail. What
 * helps anime is contrast-adaptive sharpening (after AMD's CAS): it crisps
 * line art and edges without halos. "Upscale" first scales to 1440p, which
 * only shows on a QHD+ screen; at FHD+ the picture is scaled back to 1080p.
 */
@OptIn(UnstableApi::class)
object Enhance {
    fun effects(mode: String): List<Effect> = when (mode) {
        "sharpen" -> listOf(SharpenEffect(0.6f))
        "strong" -> listOf(SharpenEffect(1.0f))
        "upscale" -> listOf(Presentation.createForHeight(1440), SharpenEffect(0.8f))
        else -> emptyList()
    }
}

@OptIn(UnstableApi::class)
private class SharpenEffect(private val strength: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = SharpenProgram(strength, useHdr)
}

@OptIn(UnstableApi::class)
private class SharpenProgram(private val strength: Float, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, FRAGMENT)
    private var width = 1
    private var height = 1

    init {
        program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setFloatsUniform("uTexelSize", floatArrayOf(1f / width, 1f / height))
        program.setFloatUniform("uStrength", strength)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        program.delete()
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        // Contrast-adaptive sharpening on the 4 neighbours: sharpens more where
        // local contrast is low, less where it is already high, so no halos.
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uStrength;
            varying vec2 vTexSamplingCoord;
            void main() {
              vec2 p = vTexSamplingCoord;
              vec3 c = texture2D(uTexSampler, p).rgb;
              vec3 n = texture2D(uTexSampler, p + vec2(0.0, -uTexelSize.y)).rgb;
              vec3 s = texture2D(uTexSampler, p + vec2(0.0,  uTexelSize.y)).rgb;
              vec3 e = texture2D(uTexSampler, p + vec2( uTexelSize.x, 0.0)).rgb;
              vec3 w = texture2D(uTexSampler, p + vec2(-uTexelSize.x, 0.0)).rgb;
              vec3 mn = min(c, min(min(n, s), min(e, w)));
              vec3 mx = max(c, max(max(n, s), max(e, w)));
              vec3 amp = sqrt(clamp(min(mn, 2.0 - mx) / max(mx, vec3(0.0001)), 0.0, 1.0));
              vec3 wgt = amp * (-1.0 / mix(8.0, 5.0, uStrength));
              vec3 result = (c + (n + s + e + w) * wgt) / (1.0 + 4.0 * wgt);
              gl_FragColor = vec4(clamp(result, 0.0, 1.0), 1.0);
            }
        """
    }
}
