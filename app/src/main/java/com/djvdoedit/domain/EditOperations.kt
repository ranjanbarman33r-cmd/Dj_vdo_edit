package com.djvdoedit.domain

import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Timeline
import java.util.UUID

data class SplitResult(val timeline: Timeline, val selectedClipId: String)

/**
 * Pure, side-effect-free edit operations. Every function returns a new [Timeline],
 * which makes undo/redo trivial and keeps the logic unit-testable.
 */
object EditOperations {
    const val MIN_CLIP_MS = 300L

    fun addClips(timeline: Timeline, clips: List<Clip>): Timeline =
        timeline.copy(clips = timeline.clips + clips)

    /** Cuts the clip under [timelineMs] into two. Returns null if either piece would be too short. */
    fun split(timeline: Timeline, timelineMs: Long): SplitResult? {
        val placement = timeline.locate(timelineMs) ?: return null
        val clip = placement.clip
        if (placement.offsetMs < MIN_CLIP_MS || clip.durationMs - placement.offsetMs < MIN_CLIP_MS) return null

        val splitSourceMs = clip.trimStartMs + (placement.offsetMs * clip.speed).toLong()
        val left = clip.copy(trimEndMs = splitSourceMs)
        val right = clip.copy(id = UUID.randomUUID().toString(), trimStartMs = splitSourceMs)

        val list = timeline.clips.toMutableList()
        list.removeAt(placement.index)
        list.add(placement.index, left)
        list.add(placement.index + 1, right)
        return SplitResult(Timeline(list), right.id)
    }

    fun trim(timeline: Timeline, clipId: String, newStartMs: Long, newEndMs: Long): Timeline =
        timeline.copy(
            clips = timeline.clips.map { clip ->
                if (clip.id != clipId) {
                    clip
                } else {
                    val minLen = minOf(MIN_CLIP_MS, clip.sourceDurationMs)
                    val start = newStartMs.coerceIn(0L, clip.sourceDurationMs - minLen)
                    val end = newEndMs.coerceIn(start + minLen, clip.sourceDurationMs)
                    clip.copy(trimStartMs = start, trimEndMs = end)
                }
            },
        )

    const val MIN_SPEED = 0.25f
    const val MAX_SPEED = 4f

    fun setSpeed(timeline: Timeline, clipId: String, speed: Float): Timeline =
        timeline.copy(
            clips = timeline.clips.map { clip ->
                if (clip.id == clipId) clip.copy(speed = speed.coerceIn(MIN_SPEED, MAX_SPEED)) else clip
            },
        )

    fun delete(timeline: Timeline, clipId: String): Timeline =
        timeline.copy(clips = timeline.clips.filterNot { it.id == clipId })

    fun move(timeline: Timeline, fromIndex: Int, toIndex: Int): Timeline {
        if (fromIndex !in timeline.clips.indices || toIndex !in timeline.clips.indices) return timeline
        val list = timeline.clips.toMutableList()
        list.add(toIndex, list.removeAt(fromIndex))
        return timeline.copy(clips = list)
    }
}
