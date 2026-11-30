package com.djvdoedit.domain.model

import java.util.UUID

/**
 * One piece of a source video placed on the timeline.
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
) {
    /** Duration of this clip on the timeline (after trimming and speed change). */
    val durationMs: Long get() = ((trimEndMs - trimStartMs) / speed).toLong()
}

/** Result of [Timeline.locate]. [offsetMs] is relative to the start of [clip] on the timeline. */
data class ClipPlacement(val index: Int, val clip: Clip, val startMs: Long, val offsetMs: Long)

/** Single main video track. Later phases add audio tracks and overlays next to [clips]. */
data class Timeline(val clips: List<Clip> = emptyList()) {
    val durationMs: Long get() = clips.sumOf { it.durationMs }

    fun locate(timelineMs: Long): ClipPlacement? {
        var start = 0L
        clips.forEachIndexed { index, clip ->
            val end = start + clip.durationMs
            if (timelineMs < end || index == clips.lastIndex) {
                return ClipPlacement(index, clip, start, (timelineMs - start).coerceIn(0L, clip.durationMs))
            }
            start = end
        }
        return null
    }
}

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val timeline: Timeline = Timeline(),
)
