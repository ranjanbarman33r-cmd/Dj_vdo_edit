package com.djvdoedit.render.export

import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.djvdoedit.domain.model.Timeline

/** Turns the domain [Timeline] into a Media3 Transformer [Composition]. Later phases add audio tracks/overlays here. */
object ExportCompositionBuilder {

    fun build(timeline: Timeline, outputHeight: Int): Composition {
        val items = timeline.clips.map { clip ->
            val mediaItem = MediaItem.Builder()
                .setUri(clip.uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.trimStartMs)
                        .setEndPositionMs(clip.trimEndMs)
                        .build(),
                )
                .build()
            EditedMediaItem.Builder(mediaItem).build()
        }
        val sequence = EditedMediaItemSequence.Builder(*items.toTypedArray()).build()

        // Same output frame for every clip so differently sized sources concatenate cleanly (letterboxed).
        val outputWidth = outputHeight * 16 / 9
        val presentation = Presentation.createForWidthAndHeight(
            outputWidth,
            outputHeight,
            Presentation.LAYOUT_SCALE_TO_FIT,
        )
        return Composition.Builder(sequence)
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf(presentation)))
            .build()
    }
}
