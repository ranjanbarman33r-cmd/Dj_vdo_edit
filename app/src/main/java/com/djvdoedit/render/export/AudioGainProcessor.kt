package com.djvdoedit.render.export

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Applies a constant [volume] plus a linear fade in / fade out to 16-bit PCM audio.
 * Used for background audio in the export, so it sounds like the preview (which sets the player volume).
 */
class AudioGainProcessor(
    private val volume: Float,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
    private val durationMs: Long,
) : BaseAudioProcessor() {
    private var sampleRate = 0
    private var channels = 0
    private var frameIndex = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / (2 * channels)
        val out = replaceOutputBuffer(frames * 2 * channels)
        repeat(frames) {
            val tMs = frameIndex * 1000.0 / sampleRate
            var gain = volume
            if (fadeInMs > 0 && tMs < fadeInMs) gain *= (tMs / fadeInMs).toFloat()
            val remaining = durationMs - tMs
            if (fadeOutMs > 0 && remaining < fadeOutMs) gain *= (remaining / fadeOutMs).toFloat().coerceAtLeast(0f)
            repeat(channels) {
                val sample = inputBuffer.short
                out.putShort((sample * gain).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            frameIndex++
        }
        out.flip()
    }

    override fun onFlush() {
        frameIndex = 0L
    }

    override fun onReset() {
        frameIndex = 0L
        sampleRate = 0
        channels = 0
    }
}
