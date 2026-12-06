package com.djvdoedit.domain.model

/** Keyframe maths shared by the editor controls, the preview and the export. */
object Keyframes {
    const val INTENSITY = -1
    const val SPEED = -2

    /** A keyframe within this distance of the playhead counts as "on" it. */
    const val SNAP_MS = 40L

    /** The value at [timeMs]: before the first key it is the first value, after the last key the last value. */
    fun valueAt(keys: List<Keyframe>?, timeMs: Long, fallback: Float): Float {
        if (keys.isNullOrEmpty()) return fallback
        if (timeMs <= keys.first().timeMs) return keys.first().value
        if (timeMs >= keys.last().timeMs) return keys.last().value
        var i = 0
        while (i < keys.size - 1 && keys[i + 1].timeMs <= timeMs) i++
        val a = keys[i]
        val b = keys[i + 1]
        if (a.ease == Ease.HOLD) return a.value
        var f = (timeMs - a.timeMs).toFloat() / (b.timeMs - a.timeMs).coerceAtLeast(1L)
        if (a.ease == Ease.SMOOTH) f = f * f * (3f - 2f * f)
        return a.value + (b.value - a.value) * f
    }

    fun keyAt(keys: List<Keyframe>?, timeMs: Long): Keyframe? = keys?.minByOrNull { kotlin.math.abs(it.timeMs - timeMs) }
        ?.takeIf { kotlin.math.abs(it.timeMs - timeMs) <= SNAP_MS }

    /** Adds a key at [timeMs] or changes the one already there (its easing is kept). */
    fun upsert(keys: List<Keyframe>?, timeMs: Long, value: Float): List<Keyframe> {
        val list = keys.orEmpty()
        val existing = keyAt(list, timeMs)
        val t = existing?.timeMs ?: timeMs.coerceAtLeast(0L)
        return (list.filter { it !== existing } + Keyframe(t, value, existing?.ease ?: Ease.LINEAR)).sortedBy { it.timeMs }
    }

    fun setEase(keys: List<Keyframe>, timeMs: Long, ease: Ease): List<Keyframe> {
        val k = keyAt(keys, timeMs) ?: return keys
        return keys.map { if (it === k) it.copy(ease = ease) else it }
    }

    /** Previous / next key time around [timeMs], or null. */
    fun previous(keys: List<Keyframe>?, timeMs: Long): Long? = keys?.lastOrNull { it.timeMs < timeMs - SNAP_MS }?.timeMs
    fun next(keys: List<Keyframe>?, timeMs: Long): Long? = keys?.firstOrNull { it.timeMs > timeMs + SNAP_MS }?.timeMs
}
