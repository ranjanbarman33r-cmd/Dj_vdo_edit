package com.djvdoedit.render.export

import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.djvdoedit.domain.model.Timeline

/** Turns the domain [Timeline] into a Media3 Transformer [Composition]. Later phases add audio tracks/overlays here. */
object ExportCompositionBuilder {

    fun build(timeline: Timeline, size: OutputSize): Composition {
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
            val builder = EditedMediaItem.Builder(mediaItem)
            if (clip.speed != 1f) {
                // Video: retime frames. Audio: Sonic time-stretch with pitch kept at 1x, matching the preview.
                val sonic = SonicAudioProcessor().apply {
                    setSpeed(clip.speed)
                    setPitch(1f)
                }
                builder.setEffects(
                    Effects(listOf<AudioProcessor>(sonic), listOf(SpeedChangeEffect(clip.speed))),
                )
            }
            builder.build()
        }
        val sequence = EditedMediaItemSequence.Builder(*items.toTypedArray()).build()

        // Same output frame for every clip so differently sized sources concatenate cleanly (letterboxed).
        val presentation = Presentation.createForWidthAndHeight(
            size.width,
            size.height,
            Presentation.LAYOUT_SCALE_TO_FIT,
        )
        return Composition.Builder(sequence)
            .setEffects(Effects(emptyList<AudioProcessor>(), listOf(presentation)))
            .build()
    }
}
