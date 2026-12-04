package com.djvdoedit.domain.model

import java.util.UUID

/** Shape of the project canvas (what the preview shows and what the export renders). */
enum class CanvasAspect(val label: String, val w: Int, val h: Int) {
    LANDSCAPE_16_9("16:9 Landscape", 16, 9),
    PORTRAIT_9_16("9:16 Portrait", 9, 16),
    SQUARE_1_1("1:1 Square", 1, 1),
    PORTRAIT_4_5("4:5 Portrait", 4, 5);

    val ratio: Float get() = w.toFloat() / h
}

/**
 * A source video with its edit settings.
 * [trimStartMs]/[trimEndMs] are positions inside the source file; [speed] stretches it on the timeline.
 */
data class Clip(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val name: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val muted: Boolean = false,
) {
    /** Duration on the timeline (after trimming and speed change). */
    val durationMs: Long get() = ((trimEndMs - trimStartMs) / speed).toLong()
}

/**
 * One effect applied to a layer: a preset from the effect catalog ([effectId], e.g. "k13_5") and how strongly
 * it is mixed in. Effects of a layer are applied in list order.
 */
data class EffectInstance(
    val id: String = UUID.randomUUID().toString(),
    val effectId: String,
    /** 0..1 */
    val intensity: Float = 1f,
)

/** A clip placed on the timeline. One video = one layer; [startMs] is where it begins on the project timeline. */
data class Layer(
    val id: String = UUID.randomUUID().toString(),
    val clip: Clip,
    val startMs: Long = 0L,
    val visible: Boolean = true,
    val effects: List<EffectInstance> = emptyList(),
) {
    val durationMs: Long get() = clip.durationMs
    val endMs: Long get() = startMs + durationMs

    fun isActiveAt(timelineMs: Long): Boolean = timelineMs >= startMs && timelineMs < endMs

    /** Position inside the source file that is shown at [timelineMs]. */
    fun sourcePositionAt(timelineMs: Long): Long =
        (clip.trimStartMs + ((timelineMs - startMs) * clip.speed).toLong())
            .coerceIn(clip.trimStartMs, clip.trimEndMs)
}

/** A background sound on the timeline: music, a voice-over, or the audio of any video file. */
data class AudioClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val name: String,
    val sourceDurationMs: Long,
    val startMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    /** 0..1 */
    val volume: Float = 1f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
) {
    val durationMs: Long get() = trimEndMs - trimStartMs
    val endMs: Long get() = startMs + durationMs

    fun isActiveAt(timelineMs: Long): Boolean = timelineMs >= startMs && timelineMs < endMs

    fun sourcePositionAt(timelineMs: Long): Long =
        (trimStartMs + (timelineMs - startMs)).coerceIn(trimStartMs, trimEndMs)

    /** Volume at [timelineMs] including the fade in / fade out ramps. */
    fun gainAt(timelineMs: Long): Float {
        var g = volume
        val fromStart = timelineMs - startMs
        val toEnd = endMs - timelineMs
        if (fadeInMs > 0 && fromStart < fadeInMs) g *= (fromStart.toFloat() / fadeInMs).coerceIn(0f, 1f)
        if (fadeOutMs > 0 && toEnd < fadeOutMs) g *= (toEnd.toFloat() / fadeOutMs).coerceIn(0f, 1f)
        return g
    }

    /** Fades can never be longer than the clip itself. */
    fun withClampedFades(): AudioClip {
        val inMs = fadeInMs.coerceIn(0L, durationMs)
        return copy(fadeInMs = inMs, fadeOutMs = fadeOutMs.coerceIn(0L, durationMs - inMs))
    }
}

/**
 * Layer stack ordered bottom -> top: index 0 is drawn first (lowest), the last layer is on top.
 * [audio] are background sounds, mixed in under the layers' own sound.
 */
data class Timeline(val layers: List<Layer> = emptyList(), val audio: List<AudioClip> = emptyList()) {
    val durationMs: Long get() = layers.maxOfOrNull { it.endMs } ?: 0L
}

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val canvas: CanvasAspect = CanvasAspect.LANDSCAPE_16_9,
    /** Timeline markers (ms), shown as coloured ticks on the ruler. */
    val markers: List<Long> = emptyList(),
    val timeline: Timeline = Timeline(),
)
