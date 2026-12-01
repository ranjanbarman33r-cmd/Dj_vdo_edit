package com.djvdoedit.render.export

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

enum class ExportAspect(val label: String) {
    AUTO("Auto (match first clip)"),
    LANDSCAPE_16_9("16:9 Landscape"),
    PORTRAIT_9_16("9:16 Portrait"),
    SQUARE_1_1("1:1 Square"),
}

data class OutputSize(val width: Int, val height: Int)

object ExportSpec {

    /**
     * @param shortSide quality: the shorter edge of the output in pixels (720 or 1080).
     * Both dimensions are forced to be even, as H.264 encoders require.
     */
    fun sizeFor(aspect: ExportAspect, shortSide: Int, firstClipPortrait: Boolean): OutputSize {
        val short = shortSide.even()
        val long = (shortSide * 16 / 9).even()
        val resolved = when (aspect) {
            ExportAspect.AUTO -> if (firstClipPortrait) ExportAspect.PORTRAIT_9_16 else ExportAspect.LANDSCAPE_16_9
            else -> aspect
        }
        return when (resolved) {
            ExportAspect.LANDSCAPE_16_9 -> OutputSize(long, short)
            ExportAspect.PORTRAIT_9_16 -> OutputSize(short, long)
            ExportAspect.SQUARE_1_1 -> OutputSize(short, short)
            ExportAspect.AUTO -> OutputSize(long, short) // unreachable, kept for exhaustiveness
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

    private fun Int.even() = this and 1.inv()
}
