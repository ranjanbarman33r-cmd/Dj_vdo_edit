package com.djvdoedit.render.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Timeline
import com.djvdoedit.render.effects.EffectCatalog
import com.djvdoedit.render.effects.ShaderEffect
import java.io.File

/**
 * Turns the layer stack into a Media3 Transformer [Composition].
 *
 * - Layers that don't overlap in time are concatenated in time order as ONE sequence
 *   (the reliable path; gaps between layers are closed up).
 * - Layers that overlap become one sequence each, bottom layer first, so they are composited on top of
 *   each other. Media3 gaps only work for audio, so a layer that starts later is delayed by a short
 *   transparent still image placed before it in its sequence, and an audio track is forced so the
 *   delayed audio doesn't abort the export. (Experimental: depends on Media3 compositing order.)
 */
object ExportCompositionBuilder {
    private const val OVERLAP_TOLERANCE_MS = 20L
    private const val SPACER_FRAME_RATE = 30

    fun build(context: Context, timeline: Timeline, size: OutputSize): Composition {
        val layers = timeline.layers.filter { it.visible }
        require(layers.isNotEmpty()) { "No visible layers to export" }

        val fit = Presentation.createForWidthAndHeight(size.width, size.height, Presentation.LAYOUT_SCALE_TO_FIT)
        val byStart = layers.sortedBy { it.startMs }
        val overlapping = byStart.zipWithNext().any { (a, b) -> b.startMs < a.endMs - OVERLAP_TOLERANCE_MS }
        val hasGaps = byStart.first().startMs > OVERLAP_TOLERANCE_MS ||
            byStart.zipWithNext().any { (a, b) -> b.startMs > a.endMs + OVERLAP_TOLERANCE_MS }
        // Background audio is placed on the real timeline, so gaps between layers must be kept when it is used.
        val preserveTime = overlapping || (hasGaps && timeline.audio.isNotEmpty())
        val totalMs = layers.maxOf { it.endMs }

        val sequences = ArrayList<EditedMediaItemSequence>()
        if (!preserveTime) {
            sequences += EditedMediaItemSequence.Builder(byStart.map { clipItem(it, null) }).build()
        } else {
            val spacer = transparentSpacer(context, size)
            // `layers` is bottom -> top, which becomes the sequence order.
            layers.forEach { layer ->
                val items = ArrayList<EditedMediaItem>()
                if (layer.startMs > 0L) items += spacerItem(spacer, layer.startMs)
                items += clipItem(layer, fit)
                sequences += EditedMediaItemSequence.Builder(items).build()
            }
        }
        // Background sounds: one audio-only sequence each, so they can overlap and are mixed with the video audio.
        sequences += audioSequences(timeline, totalMs)

        val builder = Composition.Builder(sequences)
        if (preserveTime) builder.experimentalSetForceAudioTrack(true)
        return builder
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf(fit)))
            .build()
    }

    private fun audioSequences(timeline: Timeline, totalMs: Long): List<EditedMediaItemSequence> =
        timeline.audio.mapNotNull { a ->
            if (a.startMs >= totalMs) return@mapNotNull null
            val endOnTimeline = minOf(a.endMs, totalMs)
            val durationMs = endOnTimeline - a.startMs
            if (durationMs < 50L) return@mapNotNull null
            val mediaItem = MediaItem.Builder()
                .setUri(a.uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(a.trimStartMs)
                        .setEndPositionMs(a.trimStartMs + durationMs)
                        .build(),
                )
                .build()
            val item = EditedMediaItem.Builder(mediaItem).setRemoveVideo(true)
            val needsGain = a.volume != 1f || a.fadeInMs > 0L || a.fadeOutMs > 0L
            if (needsGain) {
                val gain = AudioGainProcessor(a.volume, a.fadeInMs, a.fadeOutMs, durationMs)
                item.setEffects(Effects(listOf<AudioProcessor>(gain), emptyList<Effect>()))
            }
            val sequence = EditedMediaItemSequence.Builder()
            if (a.startMs > 0L) sequence.addGap(a.startMs * 1000L)
            sequence.addItem(item.build()).build()
        }

    /**
     * @param effectOffsetMs how far into the layer this item starts (a preview chunk covers only a slice of a
     * layer), so animated effects continue seamlessly from chunk to chunk and match the export.
     * @param withEffects false builds the plain clip without the layer's effects.
     */
    internal fun clipItem(
        layer: Layer,
        fit: Presentation?,
        removeAudio: Boolean = false,
        effectOffsetMs: Long = 0L,
        withEffects: Boolean = true,
        fitBeforeEffects: Boolean = false,
    ): EditedMediaItem {
        val clip = layer.clip
        val mediaItem = MediaItem.Builder()
            .setUri(clip.uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs)
                    .setEndPositionMs(clip.trimEndMs)
                    .build(),
            )
            .build()

        val audio = ArrayList<AudioProcessor>()
        val video = ArrayList<Effect>()
        if (clip.speed != 1f) {
            // Video: retime frames. Audio: Sonic time-stretch with pitch kept at 1x, matching the preview.
            audio += SonicAudioProcessor().apply {
                setSpeed(clip.speed)
                setPitch(1f)
            }
            video += SpeedChangeEffect(clip.speed)
        }
        // Effects run on the source picture, before it is fitted to the canvas, so they follow the clip's own edges.
        // Preview chunks scale down first so effects run on a small frame (much cheaper than on 4K source).
        if (fitBeforeEffects && fit != null && layer.effects.isNotEmpty()) video += fit
        if (withEffects) {
            layer.effects.forEach { instance ->
                val def = EffectCatalog.find(instance.effectId) ?: return@forEach
                if (instance.intensity > 0.001f) video += ShaderEffect(def, instance.intensity, effectOffsetMs)
            }
        }
        if (fit != null && !(fitBeforeEffects && layer.effects.isNotEmpty())) video += fit

        val noAudio = removeAudio || clip.muted
        val builder = EditedMediaItem.Builder(mediaItem).setRemoveAudio(noAudio)
        val audioEffects: List<AudioProcessor> = if (noAudio) emptyList() else audio
        if (audioEffects.isNotEmpty() || video.isNotEmpty()) builder.setEffects(Effects(audioEffects, video))
        return builder.build()
    }

    internal fun spacerItem(uri: Uri, durationMs: Long): EditedMediaItem =
        EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setDurationUs(durationMs * 1000L)
            .setFrameRate(SPACER_FRAME_RATE)
            .build()

    /**
     * A fully transparent PNG, used to delay layers that don't start at time 0.
     * It has the OUTPUT size on purpose: the compositor takes its canvas size from the first input,
     * so a tiny spacer would shrink the whole composited frame.
     */
    internal fun transparentSpacer(context: Context, size: OutputSize): Uri {
        val file = File(context.cacheDir, "spacer_${size.width}x${size.height}.png")
        if (!file.exists() || file.length() == 0L) {
            val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.TRANSPARENT)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        return Uri.fromFile(file)
    }
}
