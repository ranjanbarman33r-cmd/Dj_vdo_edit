package com.djvdoedit.render.export

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.djvdoedit.domain.model.CanvasAspect
import kotlin.math.roundToInt

data class OutputSize(val width: Int, val height: Int)

object ExportSpec {

    /**
     * @param shortSide quality: the shorter edge of the output in pixels (720 or 1080).
     * Both dimensions are forced to be even, as H.264 encoders require.
     */
    fun sizeFor(canvas: CanvasAspect, shortSide: Int): OutputSize {
        val short = shortSide.even()
        val long = (shortSide * maxOf(canvas.w, canvas.h).toFloat() / minOf(canvas.w, canvas.h)).roundToInt().even()
        return when {
            canvas.w > canvas.h -> OutputSize(long, short)
            canvas.w < canvas.h -> OutputSize(short, long)
            else -> OutputSize(short, short)
        }
    }

    /** True when the video is displayed taller than wide (rotation metadata taken into account). */
    fun isPortrait(context: Context, uri: String): Boolean {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, Uri.parse(uri))
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return false
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return false
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val rotated = rot == 90 || rot == 270
            if (rotated) w > h else h > w
        } catch (e: Exception) {
            false
        } finally {
            runCatching { r.release() }
        }
    }

    /** Displayed size of the video (rotation applied), or null if it cannot be read. */
    fun displaySize(context: Context, uri: String): Pair<Int, Int>? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, Uri.parse(uri))
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) h to w else w to h
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun Int.even() = this and 1.inv()
}
