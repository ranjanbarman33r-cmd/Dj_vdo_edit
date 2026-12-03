package com.djvdoedit.domain

import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Timeline
import java.util.UUID

data class SplitResult(val timeline: Timeline, val selectedLayerId: String)

/**
 * Pure, side-effect-free edit operations on the layer stack. Every function returns a new [Timeline],
 * which makes undo/redo trivial and keeps the logic unit-testable.
 * Layer order: index 0 = bottom, last index = top.
 */
object EditOperations {
    const val MIN_CLIP_MS = 300L
    const val MIN_SPEED = 0.25f
    const val MAX_SPEED = 4f

    /** Adds one new layer per clip on top of the stack, placed back to back starting at [atMs] (staircase). */
    fun addClips(timeline: Timeline, clips: List<Clip>, atMs: Long): Timeline {
        var t = atMs.coerceAtLeast(0L)
        val added = clips.map { clip ->
            Layer(clip = clip, startMs = t).also { t += clip.durationMs }
        }
        return timeline.copy(layers = timeline.layers + added)
    }

    /** Cuts layer [layerId] into two at timeline position [atMs]. The new right half sits just above it. */
    fun split(timeline: Timeline, layerId: String, atMs: Long): SplitResult? {
        val index = timeline.layers.indexOfFirst { it.id == layerId }
        if (index < 0) return null
        val layer = timeline.layers[index]
        val offset = atMs - layer.startMs
        if (offset < MIN_CLIP_MS || layer.durationMs - offset < MIN_CLIP_MS) return null

        val splitSourceMs = layer.sourcePositionAt(atMs)
        val left = layer.copy(clip = layer.clip.copy(trimEndMs = splitSourceMs))
        val right = Layer(
            id = UUID.randomUUID().toString(),
            clip = layer.clip.copy(trimStartMs = splitSourceMs),
            startMs = atMs,
            visible = layer.visible,
        )
        val list = timeline.layers.toMutableList()
        list[index] = left
        list.add(index + 1, right)
        return SplitResult(Timeline(list), right.id)
    }

    /** Copy goes directly above the original, at the same time position. */
    fun duplicate(timeline: Timeline, layerId: String): SplitResult? {
        val index = timeline.layers.indexOfFirst { it.id == layerId }
        if (index < 0) return null
        val copy = timeline.layers[index].copy(id = UUID.randomUUID().toString())
        val list = timeline.layers.toMutableList()
        list.add(index + 1, copy)
        return SplitResult(Timeline(list), copy.id)
    }

    fun delete(timeline: Timeline, layerId: String): Timeline =
        timeline.copy(layers = timeline.layers.filterNot { it.id == layerId })

    fun toggleVisible(timeline: Timeline, layerId: String): Timeline =
        update(timeline, layerId) { it.copy(visible = !it.visible) }

    fun toggleMuted(timeline: Timeline, layerId: String): Timeline =
        update(timeline, layerId) { it.copy(clip = it.clip.copy(muted = !it.clip.muted)) }

    /** Mutes every layer, or un-mutes them all when they are already all muted. */
    fun toggleMuteAll(timeline: Timeline): Timeline {
        val mute = timeline.layers.any { !it.clip.muted }
        return timeline.copy(layers = timeline.layers.map { it.copy(clip = it.clip.copy(muted = mute)) })
    }

    fun setSpeed(timeline: Timeline, layerId: String, speed: Float): Timeline =
        update(timeline, layerId) { it.copy(clip = it.clip.copy(speed = speed.coerceIn(MIN_SPEED, MAX_SPEED))) }

    fun moveTo(timeline: Timeline, layerId: String, startMs: Long): Timeline =
        update(timeline, layerId) { it.copy(startMs = startMs.coerceAtLeast(0L)) }

    /** Drags the left edge of a layer to timeline time [edgeMs]; the source in-point moves with it. */
    fun trimStartTo(timeline: Timeline, layerId: String, edgeMs: Long): Timeline =
        update(timeline, layerId) { layer ->
            val clip = layer.clip
            val latest = layer.endMs - MIN_CLIP_MS
            // can't reveal source before 0, and can't start before timeline 0
            val earliest = maxOf(0L, layer.startMs - (clip.trimStartMs / clip.speed).toLong())
            val edge = edgeMs.coerceIn(minOf(earliest, latest), maxOf(earliest, latest))
            val sourceDelta = ((edge - layer.startMs) * clip.speed).toLong()
            layer.copy(
                startMs = edge,
                clip = clip.copy(trimStartMs = (clip.trimStartMs + sourceDelta).coerceIn(0L, clip.trimEndMs - 1)),
            )
        }

    /** Drags the right edge of a layer to timeline time [edgeMs]. */
    fun trimEndTo(timeline: Timeline, layerId: String, edgeMs: Long): Timeline =
        update(timeline, layerId) { layer ->
            val clip = layer.clip
            val earliest = layer.startMs + MIN_CLIP_MS
            val latest = layer.startMs + ((clip.sourceDurationMs - clip.trimStartMs) / clip.speed).toLong()
            val edge = edgeMs.coerceIn(minOf(earliest, latest), maxOf(earliest, latest))
            val newEnd = clip.trimStartMs + ((edge - layer.startMs) * clip.speed).toLong()
            layer.copy(clip = clip.copy(trimEndMs = newEnd.coerceIn(clip.trimStartMs + 1, clip.sourceDurationMs)))
        }

    /** Moves the layer at [fromIndex] to [toIndex] in the stack (z-order). 0 = bottom. */
    fun reorder(timeline: Timeline, fromIndex: Int, toIndex: Int): Timeline {
        if (fromIndex !in timeline.layers.indices) return timeline
        val target = toIndex.coerceIn(0, timeline.layers.lastIndex)
        if (target == fromIndex) return timeline
        val list = timeline.layers.toMutableList()
        list.add(target, list.removeAt(fromIndex))
        return timeline.copy(layers = list)
    }

    private inline fun update(timeline: Timeline, layerId: String, change: (Layer) -> Layer): Timeline =
        timeline.copy(layers = timeline.layers.map { if (it.id == layerId) change(it) else it })
}
