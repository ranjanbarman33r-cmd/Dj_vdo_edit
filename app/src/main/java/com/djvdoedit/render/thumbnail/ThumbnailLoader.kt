package com.djvdoedit.render.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Memory cache for decoded thumbnails, sized as 1/8 of the app heap and measured in KB. */
class ThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(4 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * Decodes video frames off the main thread and serves them from [ThumbnailCache].
 *
 * Decoding is serialized behind a mutex. Several [MediaMetadataRetriever]s (one per video, least
 * recently used evicted) stay open, because a layered timeline asks for frames of many different
 * files in an interleaved order and re-opening a file for every tile is the most expensive part.
 * Requests whose tile scrolls away are cancelled automatically (they wait on the mutex inside a
 * cancelled composable coroutine).
 */
class ThumbnailLoader(
    private val context: Context,
    private val cache: ThumbnailCache,
    private val scope: CoroutineScope,
) {
    private class Source(val retriever: MediaMetadataRetriever, val aspect: Float)

    private val decodeMutex = Mutex()

    // Only touched while holding decodeMutex.
    private val sources = object : LinkedHashMap<String, Source>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Source>?): Boolean {
            val evict = size > MAX_OPEN_SOURCES
            if (evict) runCatching { eldest?.value?.retriever?.release() }
            return evict
        }
    }

    private fun key(uri: String, timeMs: Long, height: Int) = "$uri@$timeMs@$height"

    fun cached(uri: String, timeMs: Long, height: Int): Bitmap? = cache.get(key(uri, timeMs, height))

    suspend fun load(uri: String, timeMs: Long, height: Int): Bitmap? {
        val k = key(uri, timeMs, height)
        cache.get(k)?.let { return it }
        return withContext(Dispatchers.IO) {
            decodeMutex.withLock {
                val hit = cache.get(k)
                if (hit != null) {
                    hit
                } else {
                    val bmp = decode(uri, timeMs, height)
                    if (bmp != null) cache.put(k, bmp)
                    bmp
                }
            }
        }
    }

    /** Warms the cache in the background so tiles appear instantly when they scroll into view. */
    fun prefetch(uri: String, timesMs: List<Long>, height: Int) {
        scope.launch(Dispatchers.Default) {
            timesMs.forEach { load(uri, it, height) }
        }
    }

    fun release() {
        scope.launch(Dispatchers.IO) {
            decodeMutex.withLock {
                sources.values.forEach { runCatching { it.retriever.release() } }
                sources.clear()
            }
        }
    }

    // --- must only be called while holding decodeMutex ---

    private fun sourceFor(uri: String): Source {
        sources[uri]?.let { return it }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, Uri.parse(uri))
        } catch (e: Exception) {
            runCatching { r.release() }
            throw e
        }
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val aspect = if (w != null && h != null && w > 0 && h > 0) {
            if (rot == 90 || rot == 270) h.toFloat() / w else w.toFloat() / h
        } else {
            16f / 9f
        }
        return Source(r, aspect).also { sources[uri] = it }
    }

    private fun dropSource(uri: String) {
        sources.remove(uri)?.let { runCatching { it.retriever.release() } }
    }

    private fun decode(uri: String, timeMs: Long, height: Int): Bitmap? = try {
        val source = sourceFor(uri)
        val width = (height * source.aspect).roundToInt().coerceIn(1, height * 4)
        val timeUs = timeMs * 1000L
        if (Build.VERSION.SDK_INT >= 27) {
            source.retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height)
        } else {
            source.retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                val scaled = Bitmap.createScaledBitmap(full, width, height, true)
                if (scaled !== full) full.recycle()
                scaled
            }
        }
    } catch (e: Exception) {
        dropSource(uri)
        null
    }

    private companion object {
        const val MAX_OPEN_SOURCES = 6
    }
}
