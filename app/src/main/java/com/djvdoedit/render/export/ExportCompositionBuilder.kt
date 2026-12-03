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

        val builder = if (!overlapping) {
            val items = byStart.map { clipItem(it, null) }
            Composition.Builder(EditedMediaItemSequence.Builder(items).build())
        } else {
            val spacer = transparentSpacer(context, size)
            // `layers` is bottom -> top, which becomes the sequence order.
            val sequences = layers.map { layer ->
                val items = ArrayList<EditedMediaItem>()
                if (layer.startMs > 0L) items += spacerItem(spacer, layer.startMs)
                items += clipItem(layer, fit)
                EditedMediaItemSequence.Builder(items).build()
            }
            Composition.Builder(sequences).experimentalSetForceAudioTrack(true)
        }
        return builder
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf(fit)))
            .build()
    }

    internal fun clipItem(layer: Layer, fit: Presentation?, removeAudio: Boolean = false): EditedMediaItem {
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
        if (fit != null) video += fit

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
