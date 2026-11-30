package com.djvdoedit.data.project

import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Project
import com.djvdoedit.domain.model.Timeline
import org.json.JSONArray
import org.json.JSONObject

/** JSON codec for projects and clips (also used to hand picked clips between screens). */
object ProjectJson {
    private const val VERSION = 1

    fun clipToJson(c: Clip): JSONObject = JSONObject()
        .put("id", c.id)
        .put("uri", c.uri)
        .put("name", c.name)
        .put("sourceDurationMs", c.sourceDurationMs)
        .put("trimStartMs", c.trimStartMs)
        .put("trimEndMs", c.trimEndMs)
        .put("speed", c.speed.toDouble())

    fun clipFromJson(o: JSONObject): Clip {
        val source = o.getLong("sourceDurationMs")
        return Clip(
            id = o.getString("id"),
            uri = o.getString("uri"),
            name = o.optString("name", "clip"),
            sourceDurationMs = source,
            trimStartMs = o.optLong("trimStartMs", 0L),
            trimEndMs = o.optLong("trimEndMs", source),
            speed = o.optDouble("speed", 1.0).toFloat(),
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
        val clips = JSONArray()
        p.timeline.clips.forEach { clips.put(clipToJson(it)) }
        return JSONObject()
            .put("version", VERSION)
            .put("id", p.id)
            .put("name", p.name)
            .put("createdAt", p.createdAt)
            .put("updatedAt", p.updatedAt)
            .put("clips", clips)
            .toString()
    }

    fun projectFromString(json: String): Project {
        val o = JSONObject(json)
        val arr = o.optJSONArray("clips") ?: JSONArray()
        return Project(
            id = o.getString("id"),
            name = o.optString("name", "Untitled"),
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
            timeline = Timeline(List(arr.length()) { clipFromJson(arr.getJSONObject(it)) }),
        )
    }
}
