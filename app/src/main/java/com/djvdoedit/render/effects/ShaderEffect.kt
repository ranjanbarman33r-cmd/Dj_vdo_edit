package com.djvdoedit.render.effects

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.djvdoedit.domain.model.EffectInstance

/**
 * One effect preset as a Media3 video effect. It is applied by Transformer both for the cached preview
 * chunks and for the export, so what you see is what you export.
 *
 * @param intensity 0..1 mix between the original and the effected picture
 * @param timeOffsetMs time into the layer at which this render starts (keeps animated effects continuous)
 */
class ShaderEffect(
    private val def: EffectDef,
    private val params: FloatArray,
    private val intensity: Float,
    private val speed: Float,
    private val startMs: Long,
    private val endMs: Long,
    private val timeOffsetMs: Long,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        EffectShaderProgram(context, def, params, intensity.coerceIn(0f, 1f), speed, startMs, endMs, timeOffsetMs * 1000L, useHdr)
}

/** The shader effect for one applied effect (with all its customised controls), or null if it does nothing. */
fun shaderEffectFor(instance: EffectInstance, timeOffsetMs: Long): ShaderEffect? {
    val def = EffectCatalog.find(instance.effectId) ?: return null
    if (instance.intensity <= 0.001f) return null
    val params = FloatArray(16) { k -> instance.params?.getOrNull(k) ?: def.params[k] }
    return ShaderEffect(def, params, instance.intensity, instance.speed, instance.startMs, instance.endMs, timeOffsetMs)
}

private class EffectShaderProgram(
    context: Context,
    private val def: EffectDef,
    private val params: FloatArray,
    private val intensity: Float,
    private val speed: Float,
    private val startMs: Long,
    private val endMs: Long,
    private val timeOffsetUs: Long,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {

    private val glProgram: GlProgram
    private val resolution = FloatArray(2)

    init {
        glProgram = try {
            GlProgram(context, VERTEX_SHADER_PATH, FRAGMENT_SHADER_PATH)
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
        try {
            // Draw on the whole normalised device space, like the built-in shader programs.
            glProgram.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            val identity = GlUtil.create4x4IdentityMatrix()
            glProgram.setFloatsUniform("uTransformationMatrix", identity)
            glProgram.setFloatsUniform("uTexTransformationMatrix", identity)
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        resolution[0] = inputWidth.toFloat()
        resolution[1] = inputHeight.toFloat()
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
            glProgram.setFloatUniform("uKind", def.kind.toFloat())
            // Time into the layer on the timeline: gates the effect to its start..end range.
            val layerMs = (presentationTimeUs + timeOffsetUs) / 1000L
            val active = layerMs >= startMs && (endMs <= 0L || layerMs <= endMs)
            glProgram.setFloatUniform("uAmt", if (active) intensity else 0f)
            glProgram.setFloatUniform("uTime", (presentationTimeUs + timeOffsetUs) / 1_000_000f * speed)
            glProgram.setFloatsUniform("uRes", resolution)
            glProgram.setFloatsUniform("uP", params)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first= */ 0, /* count= */ 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX_SHADER_PATH = "shaders/vertex_shader_transformation_es2.glsl"
        const val FRAGMENT_SHADER_PATH = "shaders/effects_es2.glsl"
    }
}
