package com.djvdoedit.domain

import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.EffectInstance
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
            effects = layer.effects.map { it.copy(id = UUID.randomUUID().toString()) },
        )
        val list = timeline.layers.toMutableList()
        list[index] = left
        list.add(index + 1, right)
        return SplitResult(timeline.copy(layers = list), right.id)
    }

    /** Copy goes directly above the original, at the same time position. */
    fun duplicate(timeline: Timeline, layerId: String): SplitResult? {
        val index = timeline.layers.indexOfFirst { it.id == layerId }
        if (index < 0) return null
        val source = timeline.layers[index]
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            effects = source.effects.map { it.copy(id = UUID.randomUUID().toString()) },
        )
        val list = timeline.layers.toMutableList()
        list.add(index + 1, copy)
        return SplitResult(timeline.copy(layers = list), copy.id)
    }

    fun delete(timeline: Timeline, layerId: String): Timeline =
        timeline.copy(layers = timeline.layers.filterNot { it.id == layerId })

    fun toggleVisible(timeline: Timeline, layerId: String): Timeline =
        update(timeline, layerId) { it.copy(visible = !it.visible) }

    // ------------------------------------------------------------------------------ background audio

    fun addAudio(timeline: Timeline, clip: AudioClip): Timeline = timeline.copy(audio = timeline.audio + clip)

    fun deleteAudio(timeline: Timeline, id: String): Timeline =
        timeline.copy(audio = timeline.audio.filterNot { it.id == id })

    private fun updateAudio(timeline: Timeline, id: String, change: (AudioClip) -> AudioClip): Timeline =
        timeline.copy(audio = timeline.audio.map { if (it.id == id) change(it) else it })

    fun moveAudioTo(timeline: Timeline, id: String, startMs: Long): Timeline =
        updateAudio(timeline, id) { it.copy(startMs = startMs.coerceAtLeast(0L)) }

    fun trimAudioStartTo(timeline: Timeline, id: String, edgeMs: Long): Timeline =
        updateAudio(timeline, id) { a ->
            val latest = a.endMs - MIN_CLIP_MS
            val earliest = maxOf(0L, a.startMs - a.trimStartMs)
            val edge = edgeMs.coerceIn(minOf(earliest, latest), maxOf(earliest, latest))
            a.copy(startMs = edge, trimStartMs = a.trimStartMs + (edge - a.startMs)).withClampedFades()
        }

    fun trimAudioEndTo(timeline: Timeline, id: String, edgeMs: Long): Timeline =
        updateAudio(timeline, id) { a ->
            val earliest = a.startMs + MIN_CLIP_MS
            val latest = a.startMs + (a.sourceDurationMs - a.trimStartMs)
            val edge = edgeMs.coerceIn(minOf(earliest, latest), maxOf(earliest, latest))
            a.copy(trimEndMs = a.trimStartMs + (edge - a.startMs)).withClampedFades()
        }

    /** Cuts an audio clip at [atMs]; returns the new timeline and the id of the right half. */
    fun splitAudio(timeline: Timeline, id: String, atMs: Long): Pair<Timeline, String>? {
        val index = timeline.audio.indexOfFirst { it.id == id }
        if (index < 0) return null
        val a = timeline.audio[index]
        val offset = atMs - a.startMs
        if (offset < MIN_CLIP_MS || a.durationMs - offset < MIN_CLIP_MS) return null
        val cut = a.trimStartMs + offset
        val left = a.copy(trimEndMs = cut, fadeOutMs = 0L).withClampedFades()
        val right = a.copy(id = UUID.randomUUID().toString(), startMs = atMs, trimStartMs = cut, fadeInMs = 0L).withClampedFades()
        val list = timeline.audio.toMutableList()
        list[index] = left
        list.add(index + 1, right)
        return timeline.copy(audio = list) to right.id
    }

    fun setAudioVolume(timeline: Timeline, id: String, volume: Float): Timeline =
        updateAudio(timeline, id) { it.copy(volume = volume.coerceIn(0f, 1f)) }

    fun setAudioFades(timeline: Timeline, id: String, fadeInMs: Long, fadeOutMs: Long): Timeline =
        updateAudio(timeline, id) { it.copy(fadeInMs = fadeInMs, fadeOutMs = fadeOutMs).withClampedFades() }

    // -------------------------------------------------------------------------------------- effects

    const val MAX_EFFECTS_PER_LAYER = 6

    /** Adds the catalog effect [effectId] on top of the layer's effect stack; returns the new instance id too. */
    fun addEffect(timeline: Timeline, layerId: String, effectId: String): Pair<Timeline, String>? {
        val layer = timeline.layers.firstOrNull { it.id == layerId } ?: return null
        if (layer.effects.size >= MAX_EFFECTS_PER_LAYER) return null
        val instance = EffectInstance(effectId = effectId)
        return update(timeline, layerId) { it.copy(effects = it.effects + instance) } to instance.id
    }

    fun removeEffect(timeline: Timeline, layerId: String, instanceId: String): Timeline =
        update(timeline, layerId) { l -> l.copy(effects = l.effects.filterNot { it.id == instanceId }) }

    /** Changes one effect of a layer (any of its controls). */
    fun updateEffect(
        timeline: Timeline,
        layerId: String,
        instanceId: String,
        change: (EffectInstance) -> EffectInstance,
    ): Timeline = update(timeline, layerId) { l ->
        l.copy(effects = l.effects.map { if (it.id == instanceId) change(it) else it })
    }

    /** Moves one effect up (+1: applied later) or down (-1) in the layer's stack. */
    fun moveEffect(timeline: Timeline, layerId: String, instanceId: String, delta: Int): Timeline =
        update(timeline, layerId) { l ->
            val from = l.effects.indexOfFirst { it.id == instanceId }
            val to = (from + delta).coerceIn(0, (l.effects.size - 1).coerceAtLeast(0))
            if (from < 0 || from == to) l else l.copy(effects = l.effects.toMutableList().also { it.add(to, it.removeAt(from)) })
        }

    fun duplicateEffect(timeline: Timeline, layerId: String, instanceId: String): Timeline =
        update(timeline, layerId) { l ->
            val i = l.effects.indexOfFirst { it.id == instanceId }
            if (i < 0 || l.effects.size >= MAX_EFFECTS_PER_LAYER) l
            else l.copy(effects = l.effects.toMutableList().also { it.add(i + 1, l.effects[i].copy(id = java.util.UUID.randomUUID().toString())) })
        }

    fun clearEffects(timeline: Timeline, layerId: String): Timeline =
        update(timeline, layerId) { it.copy(effects = emptyList()) }

    fun setEffectIntensity(timeline: Timeline, layerId: String, instanceId: String, intensity: Float): Timeline =
        update(timeline, layerId) { l ->
            l.copy(effects = l.effects.map { if (it.id == instanceId) it.copy(intensity = intensity.coerceIn(0f, 1f)) else it })
        }

    /** Replaces the effect of one stack slot with another catalog preset (keeps its intensity). */
    fun replaceEffect(timeline: Timeline, layerId: String, instanceId: String, effectId: String): Timeline =
        update(timeline, layerId) { l ->
            l.copy(effects = l.effects.map { if (it.id == instanceId) it.copy(effectId = effectId) else it })
        }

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
