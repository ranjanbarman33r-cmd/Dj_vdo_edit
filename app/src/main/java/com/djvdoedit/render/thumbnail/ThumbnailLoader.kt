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
 * Decoding is serialized behind a mutex and keeps the last MediaMetadataRetriever open, because
 * neighbouring timeline tiles almost always come from the same file and re-opening a file for
 * every tile is the most expensive part. Requests whose tile scrolls away are cancelled
 * automatically (they are waiting on the mutex inside a cancelled composable coroutine).
 */
class ThumbnailLoader(
    private val context: Context,
    private val cache: ThumbnailCache,
    private val scope: CoroutineScope,
) {
    private val decodeMutex = Mutex()
    private var openUri: String? = null
    private var retriever: MediaMetadataRetriever? = null
    private var aspect: Float = 16f / 9f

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
        scope.launch(Dispatchers.IO) { decodeMutex.withLock { closeRetriever() } }
    }

    // --- must only be called while holding decodeMutex ---

    private fun retrieverFor(uri: String): MediaMetadataRetriever {
        val current = retriever
        if (current != null && openUri == uri) return current
        closeRetriever()
        val r = MediaMetadataRetriever()
        r.setDataSource(context, Uri.parse(uri))
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        aspect = if (w != null && h != null && w > 0 && h > 0) {
            if (rot == 90 || rot == 270) h.toFloat() / w else w.toFloat() / h
        } else {
            16f / 9f
        }
        retriever = r
        openUri = uri
        return r
    }

    private fun closeRetriever() {
        runCatching { retriever?.release() }
        retriever = null
        openUri = null
    }

    private fun decode(uri: String, timeMs: Long, height: Int): Bitmap? = try {
        val r = retrieverFor(uri)
        val width = (height * aspect).roundToInt().coerceIn(1, height * 4)
        val timeUs = timeMs * 1000L
        if (Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height)
        } else {
            r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                val scaled = Bitmap.createScaledBitmap(full, width, height, true)
                if (scaled !== full) full.recycle()
                scaled
            }
        }
    } catch (e: Exception) {
        closeRetriever()
        null
    }
}
