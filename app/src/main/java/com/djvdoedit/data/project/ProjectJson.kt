package com.djvdoedit.data.project

import com.djvdoedit.domain.EditOperations
import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.EffectInstance
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Project
import com.djvdoedit.domain.model.Timeline
import org.json.JSONArray
import org.json.JSONObject

/** JSON codec for projects and clips (clips are also handed between screens as JSON). */
object ProjectJson {
    private const val VERSION = 2

    private fun clipToJson(c: Clip): JSONObject = JSONObject()
        .put("id", c.id)
        .put("uri", c.uri)
        .put("name", c.name)
        .put("sourceDurationMs", c.sourceDurationMs)
        .put("trimStartMs", c.trimStartMs)
        .put("trimEndMs", c.trimEndMs)
        .put("speed", c.speed.toDouble())
        .put("muted", c.muted)

    private fun clipFromJson(o: JSONObject): Clip {
        val source = o.getLong("sourceDurationMs")
        return Clip(
            id = o.getString("id"),
            uri = o.getString("uri"),
            name = o.optString("name", "clip"),
            sourceDurationMs = source,
            trimStartMs = o.optLong("trimStartMs", 0L),
            trimEndMs = o.optLong("trimEndMs", source),
            speed = o.optDouble("speed", 1.0).toFloat(),
            muted = o.optBoolean("muted", false),
        )
    }

    private fun effectsToJson(effects: List<EffectInstance>): JSONArray {
        val arr = JSONArray()
        effects.forEach { e ->
            arr.put(JSONObject().put("id", e.id).put("effectId", e.effectId).put("intensity", e.intensity.toDouble())
                    .put("speed", e.speed.toDouble())
                    .put("startMs", e.startMs)
                    .put("endMs", e.endMs)
                    .put("enabled", e.enabled)
                    .also { o ->
                        if (e.tracks.isNotEmpty()) o.put("tracks", JSONArray().also { ta ->
                            e.tracks.forEach { (prop, keys) ->
                                ta.put(JSONObject().put("prop", prop).put("keys", JSONArray().also { ka ->
                                    keys.forEach { k -> ka.put(JSONObject().put("t", k.timeMs).put("v", k.value.toDouble()).put("e", k.ease.name)) }
                                }))
                            }
                        })
                    }
                    .also { o -> e.params?.let { p -> o.put("params", JSONArray().also { a -> p.forEach { v -> a.put(v.toDouble()) } }) } },
            )
        }
        return arr
    }

    private fun effectsFromJson(arr: JSONArray?): List<EffectInstance> =
        if (arr == null) emptyList() else List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            EffectInstance(
                id = o.getString("id"),
                effectId = o.getString("effectId"),
                intensity = o.optDouble("intensity", 1.0).toFloat(),
                speed = o.optDouble("speed", 1.0).toFloat(),
                enabled = o.optBoolean("enabled", true),
                startMs = o.optLong("startMs", 0L),
                endMs = o.optLong("endMs", 0L),
                params = o.optJSONArray("params")?.let { a -> List(a.length()) { k -> a.getDouble(k).toFloat() } },
                tracks = o.optJSONArray("tracks")?.let { ta ->
                    buildMap {
                        for (n in 0 until ta.length()) {
                            val t = ta.getJSONObject(n)
                            val ka = t.getJSONArray("keys")
                            put(t.getInt("prop"), List(ka.length()) { j ->
                                val k = ka.getJSONObject(j)
                                com.djvdoedit.domain.model.Keyframe(
                                    k.getLong("t"), k.getDouble("v").toFloat(),
                                    runCatching { com.djvdoedit.domain.model.Ease.valueOf(k.optString("e", "LINEAR")) }
                                        .getOrDefault(com.djvdoedit.domain.model.Ease.LINEAR),
                                )
                            })
                        }
                    }
                } ?: emptyMap(),
            )
        }

    fun clipsToString(clips: List<Clip>): String {
        val arr = JSONArray()
        clips.forEach { arr.put(clipToJson(it)) }
        return arr.toString()
    }

    fun clipsFromString(json: String): List<Clip> {
        val arr = JSONArray(json)
        return List(arr.length()) { clipFromJson(arr.getJSONObject(it)) }
    }

    fun projectToString(p: Project): String {
        val layers = JSONArray()
        p.timeline.layers.forEach { layer ->
            layers.put(
                JSONObject()
                    .put("id", layer.id)
                    .put("startMs", layer.startMs)
                    .put("visible", layer.visible)
                    .put("effects", effectsToJson(layer.effects))
                    .put("clip", clipToJson(layer.clip)),
            )
        }
        val markers = JSONArray()
        p.markers.forEach { markers.put(it) }
        val audio = JSONArray()
        p.timeline.audio.forEach { a ->
            audio.put(
                JSONObject()
                    .put("id", a.id)
                    .put("uri", a.uri)
                    .put("name", a.name)
                    .put("sourceDurationMs", a.sourceDurationMs)
                    .put("startMs", a.startMs)
                    .put("trimStartMs", a.trimStartMs)
                    .put("trimEndMs", a.trimEndMs)
                    .put("volume", a.volume.toDouble())
                    .put("fadeInMs", a.fadeInMs)
                    .put("fadeOutMs", a.fadeOutMs),
            )
        }
        return JSONObject()
            .put("version", VERSION)
            .put("id", p.id)
            .put("name", p.name)
            .put("createdAt", p.createdAt)
            .put("updatedAt", p.updatedAt)
            .put("canvas", p.canvas.id)
            .put("markers", markers)
            .put("layers", layers)
            .put("audio", audio)
            .toString()
    }

    fun projectFromString(json: String): Project {
        val o = JSONObject(json)
        val layerArr = o.optJSONArray("layers")
        val timeline = if (layerArr != null) {
            Timeline(
                List(layerArr.length()) { i ->
                    val l = layerArr.getJSONObject(i)
                    Layer(
                        id = l.getString("id"),
                        clip = clipFromJson(l.getJSONObject("clip")),
                        startMs = l.optLong("startMs", 0L),
                        visible = l.optBoolean("visible", true),
                        effects = effectsFromJson(l.optJSONArray("effects")),
                    )
                },
            )
        } else {
            // Version 1 projects were one sequential clip list: turn them into a back-to-back layer staircase.
            val clipArr = o.optJSONArray("clips") ?: JSONArray()
            val clips = List(clipArr.length()) { clipFromJson(clipArr.getJSONObject(it)) }
            EditOperations.addClips(Timeline(), clips, 0L)
        }
        val audioArr = o.optJSONArray("audio")
        val audio = if (audioArr == null) emptyList() else List(audioArr.length()) { i ->
            val a = audioArr.getJSONObject(i)
            val source = a.getLong("sourceDurationMs")
            AudioClip(
                id = a.getString("id"),
                uri = a.getString("uri"),
                name = a.optString("name", "audio"),
                sourceDurationMs = source,
                startMs = a.optLong("startMs", 0L),
                trimStartMs = a.optLong("trimStartMs", 0L),
                trimEndMs = a.optLong("trimEndMs", source),
                volume = a.optDouble("volume", 1.0).toFloat(),
                fadeInMs = a.optLong("fadeInMs", 0L),
                fadeOutMs = a.optLong("fadeOutMs", 0L),
            )
        }
        val markerArr = o.optJSONArray("markers")
        val markers = if (markerArr == null) emptyList() else List(markerArr.length()) { markerArr.getLong(it) }
        val canvas = CanvasAspect.fromId(o.optString("canvas")) ?: CanvasAspect.LANDSCAPE_16_9
        return Project(
            id = o.getString("id"),
            name = o.optString("name", "Untitled"),
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
            canvas = canvas,
            markers = markers,
            timeline = timeline.copy(audio = audio),
        )
    }
}
