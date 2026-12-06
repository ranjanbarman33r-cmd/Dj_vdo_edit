package com.djvdoedit.render.effects

import com.djvdoedit.domain.model.EffectInstance
import com.djvdoedit.domain.model.Keyframes

/** What one effect looks like at one moment, keyframes included. Used by preview, stills and export alike. */
object EffectEval {
    /** Time into the effect (keyframe time base) for a time [layerMs] into the layer. */
    fun effectMs(inst: EffectInstance, layerMs: Long): Long = layerMs - inst.startMs

    fun active(inst: EffectInstance, layerMs: Long): Boolean =
        layerMs >= inst.startMs && (inst.endMs <= 0L || layerMs <= inst.endMs)

    fun intensity(inst: EffectInstance, layerMs: Long): Float =
        Keyframes.valueAt(inst.tracks[Keyframes.INTENSITY], effectMs(inst, layerMs), inst.intensity).coerceIn(0f, 1f)

    fun params(inst: EffectInstance, def: EffectDef, layerMs: Long): FloatArray {
        val out = FloatArray(16) { k -> inst.params?.getOrNull(k) ?: def.params[k] }
        if (inst.tracks.isNotEmpty()) {
            val t = effectMs(inst, layerMs)
            for (k in 0 until 16) inst.tracks[k]?.let { out[k] = Keyframes.valueAt(it, t, out[k]) }
        }
        return out
    }

    /** Animation clock in seconds; a keyframed speed is integrated so the animation never jumps. */
    fun timeSeconds(inst: EffectInstance, layerMs: Long): Float {
        val keys = inst.tracks[Keyframes.SPEED]
        if (keys.isNullOrEmpty()) return layerMs / 1000f * inst.speed
        val e = effectMs(inst, layerMs)
        val first = Keyframes.valueAt(keys, 0L, inst.speed)
        if (e <= 0L) return layerMs / 1000f * first
        var sum = 0f
        var t = 0L
        val step = 50L
        while (t < e) {
            val dt = minOf(step, e - t)
            sum += Keyframes.valueAt(keys, t + dt / 2, inst.speed) * dt / 1000f
            t += dt
        }
        return inst.startMs / 1000f * first + sum
    }
}
