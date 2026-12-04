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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Renders effect thumbnails from a real video frame with the same shader the preview/export use.
 * One offscreen GL context on its own thread; requests are processed one after another.
 */
class EffectThumbRenderer(private val context: Context) {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "fx-thumbs") }
    private val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var texture = 0
    private var textureKey: String? = null
    private var ready = false
    private var failed = false
    private val quad: java.nio.FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)).position(0)
    }
    private val pixels: ByteBuffer = ByteBuffer.allocateDirect(W * H * 4).order(ByteOrder.nativeOrder())

    /** Returns the thumbnail of [def] applied to [frame], or null if GL is unavailable. */
    suspend fun render(frame: Bitmap, frameKey: String, def: EffectDef): Bitmap? = withContext(dispatcher) {
        if (failed) return@withContext null
        try {
            if (!ready) init()
            if (textureKey != frameKey) upload(frame, frameKey)
            draw(def)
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
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, W, EGL14.EGL_HEIGHT, H, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, surface, surface, eglContext)) { "EGL current" }

        val fragment = context.assets.open("shaders/effects_es2.glsl").bufferedReader().use { it.readText() }
        val vertex = "attribute vec4 aFramePosition; varying vec2 vTexSamplingCoord; " +
            "void main(){ gl_Position = aFramePosition; vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5; }"
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(program) }
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        texture = tex[0]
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

    private fun upload(frame: Bitmap, key: String) {
        // Media3 frames have the image top at v = 1, so flip the bitmap to match what the effects see on export.
        val flipped = Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { preScale(1f, -1f) }, false)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, flipped, 0)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (flipped !== frame) flipped.recycle()
        textureKey = key
    }

    private fun draw(def: EffectDef): Bitmap {
        GLES20.glViewport(0, 0, W, H)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexSampler"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uKind"), def.kind.toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAmt"), 1f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uTime"), thumbTime(def))
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uRes"), W.toFloat(), H.toFloat())
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uP"), 1, false, def.params, 0)
        val loc = GLES20.glGetAttribLocation(program, "aFramePosition")
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, 4, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pixels.position(0)
        GLES20.glReadPixels(0, 0, W, H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        pixels.position(0)
        val raw = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(pixels)
        // glReadPixels starts at the bottom row.
        val out = Bitmap.createBitmap(raw, 0, 0, W, H, Matrix().apply { preScale(1f, -1f) }, false)
        if (out !== raw) raw.recycle()
        return out
    }

    /** Animated effects are frozen at a moment where they are clearly visible. */
    private fun thumbTime(def: EffectDef): Float = when (def.kind) {
        42 -> 2f
        31 -> 0.1f
        16, 44 -> 0.17f
        else -> 1.3f
    }

    companion object {
        const val W = 240
        const val H = 160
    }
}
