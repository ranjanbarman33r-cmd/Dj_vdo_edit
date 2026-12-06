package com.djvdoedit.render.effects

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import com.djvdoedit.domain.model.Layer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Applies a layer's whole effect stack to one still frame on the GPU, at once (no video render).
 * Used for the instant preview while effects are being added and tuned. Same shader as the render and export.
 */
class EffectStillRenderer(private val context: Context) {
    class Step(val kind: Int, val params: FloatArray, val amount: Float, val timeSeconds: Float)

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "fx-still") }
    private val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var ready = false
    private var failed = false
    private val textures = IntArray(3)
    private var fbo = 0
    private var texW = 0
    private var texH = 0
    private var pixels: ByteBuffer? = null
    private val quad: java.nio.FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)).position(0)
    }

    /** The frame with [steps] applied in order, same size as [frame]; null if GL is unavailable. */
    suspend fun render(frame: Bitmap, steps: List<Step>): Bitmap? = withContext(dispatcher) {
        if (failed) return@withContext null
        try {
            if (!ready) init()
            run(frame, steps)
        } catch (e: Throwable) {
            failed = true
            null
        }
    }

    fun release() {
        executor.execute {
            runCatching {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
                    EGL14.eglTerminate(display)
                }
            }
            ready = false
        }
        executor.shutdown()
    }

    private fun init() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL init" }
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) { "EGL config" }
        eglContext = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, surface, surface, eglContext)) { "EGL current" }

        val fragment = context.assets.open("shaders/effects_es2.glsl").bufferedReader().use { it.readText() }
        val vertex = "attribute vec4 aFramePosition; varying vec2 vTexSamplingCoord; " +
            "void main(){ gl_Position = aFramePosition; vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5; }"
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(program) }
        GLES20.glGenTextures(3, textures, 0)
        val f = IntArray(1)
        GLES20.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        ready = true
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    private fun setupTexture(tex: Int, w: Int, h: Int, bitmap: Bitmap?) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        if (bitmap != null) GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        else GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun run(frame: Bitmap, steps: List<Step>): Bitmap {
        if (steps.isEmpty()) return frame.copy(Bitmap.Config.ARGB_8888, false)
        val w = frame.width
        val h = frame.height
        // Media3 frames have the image top at v = 1, so flip the bitmap to match what the effects see on export.
        val flipped = Bitmap.createBitmap(frame, 0, 0, w, h, Matrix().apply { preScale(1f, -1f) }, false)
        setupTexture(textures[0], w, h, flipped)
        if (flipped !== frame) flipped.recycle()
        if (texW != w || texH != h) {
            setupTexture(textures[1], w, h, null)
            setupTexture(textures[2], w, h, null)
            texW = w
            texH = h
            pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(program)
        val loc = GLES20.glGetAttribLocation(program, "aFramePosition")
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, 4, GLES20.GL_FLOAT, false, 0, quad)

        var src = textures[0]
        var dst = textures[1]
        for (step in steps) {
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, dst, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexSampler"), 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uKind"), step.kind.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAmt"), step.amount)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTime"), step.timeSeconds)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uRes"), w.toFloat(), h.toFloat())
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uP"), 1, false, step.params, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // Next pass reads this result and writes into the other work texture.
            src = dst
            dst = if (src == textures[1]) textures[2] else textures[1]
        }
        val buffer = pixels!!
        buffer.position(0)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        buffer.position(0)
        val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buffer)
        val out = Bitmap.createBitmap(raw, 0, 0, w, h, Matrix().apply { preScale(1f, -1f) }, false)
        if (out !== raw) raw.recycle()
        return out
    }

    companion object {
        /** The steps for [layer]'s effects at timeline position [positionMs] (the layer's own time drives animation and ranges). */
        fun stepsFor(layer: Layer, positionMs: Long): List<Step> {
            val layerMs = (positionMs - layer.startMs).coerceAtLeast(0L)
            return layer.effects.mapNotNull { inst ->
                if (!inst.enabled) return@mapNotNull null
                val def = EffectCatalog.find(inst.effectId) ?: return@mapNotNull null
                val amount = EffectEval.intensity(inst, layerMs)
                if (amount <= 0.001f) return@mapNotNull null
                val active = EffectEval.active(inst, layerMs)
                Step(def.kind, EffectEval.params(inst, def, layerMs), if (active) amount else 0f, EffectEval.timeSeconds(inst, layerMs))
            }
        }
    }
}
