package com.djvdoedit.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import kotlin.math.roundToInt

/** Zoom level: how many dp one second of video occupies. One thumbnail tile = one second. */
const val TIMELINE_DP_PER_SECOND = 60
private const val TILE_MS = 1000L
private val TimelineHeight = 64.dp

private data class Tile(
    val clipId: String,
    val uri: String,
    val sourceMs: Long,
    val startMs: Long,
    val widthMs: Long,
)

private data class ClipRange(val id: String, val startMs: Long, val endMs: Long)

private fun buildTiles(clips: List<Clip>): List<Tile> {
    val tiles = ArrayList<Tile>()
    var clipStart = 0L
    for (clip in clips) {
        val duration = clip.durationMs
        var offset = 0L
        while (offset < duration) {
            val width = minOf(TILE_MS, duration - offset)
            tiles += Tile(
                clipId = clip.id,
                uri = clip.uri,
                sourceMs = clip.trimStartMs + (offset * clip.speed).toLong(),
                startMs = clipStart + offset,
                widthMs = width,
            )
            offset += TILE_MS
        }
        clipStart += duration
    }
    return tiles
}

/** Index range of tiles that intersect the viewport plus one extra viewport of look-ahead on each side. */
private fun visibleRange(tiles: List<Tile>, pxPerMs: Float, halfPx: Int, scroll: Int, viewportPx: Int): IntRange {
    if (tiles.isEmpty()) return IntRange.EMPTY
    val minMs = (scroll - viewportPx / 2 - halfPx) / pxPerMs
    val maxMs = (scroll + viewportPx * 3 / 2 - halfPx) / pxPerMs
    var lo = 0
    var hi = tiles.size
    while (lo < hi) { // first tile whose end is >= minMs
        val mid = (lo + hi) / 2
        val t = tiles[mid]
        if (t.startMs + t.widthMs < minMs) lo = mid + 1 else hi = mid
    }
    val first = lo
    hi = tiles.size
    while (lo < hi) { // first tile whose start is > maxMs
        val mid = (lo + hi) / 2
        if (tiles[mid].startMs <= maxMs) lo = mid + 1 else hi = mid
    }
    return first until lo
}

/**
 * Horizontally scrolling timeline with a fixed centre playhead (the content moves under it).
 *
 * Only the tiles near the viewport are composed, so a one-hour video costs the same as a ten-second one.
 * Each tile loads its thumbnail on a background dispatcher and falls back to a flat placeholder meanwhile.
 * Scroll position is the single source of truth for the playhead: position(ms) = scrollPx / pxPerMs.
 */
@Composable
fun TimelineView(
    clips: List<Clip>,
    selectedClipId: String?,
    scrollState: ScrollState,
    thumbnails: ThumbnailLoader,
    onSelectClip: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val pxPerMs = with(density) { TIMELINE_DP_PER_SECOND.dp.toPx() } / 1000f

    val tiles = remember(clips) { buildTiles(clips) }
    val ranges = remember(clips) {
        var start = 0L
        clips.map { c -> ClipRange(c.id, start, start + c.durationMs).also { start += c.durationMs } }
    }
    val totalMs = ranges.lastOrNull()?.endMs ?: 0L

    BoxWithConstraints(modifier.fillMaxSize()) {
        val viewportPx = constraints.maxWidth
        val halfPx = viewportPx / 2
        val contentWidthDp = with(density) { (halfPx * 2 + totalMs * pxPerMs).roundToInt().toDp() }

        // derivedStateOf means we only recompose when the visible index range changes, not on every scroll pixel.
        val visible by remember(tiles, viewportPx, pxPerMs) {
            derivedStateOf { visibleRange(tiles, pxPerMs, halfPx, scrollState.value, viewportPx) }
        }

        Box(
            Modifier
                .fillMaxSize()
                .horizontalScroll(scrollState),
        ) {
            Box(
                Modifier
                    .width(contentWidthDp)
                    .height(TimelineHeight)
                    .align(Alignment.CenterStart)
                    .pointerInput(ranges, pxPerMs, halfPx) {
                        detectTapGestures { tap ->
                            val ms = ((tap.x - halfPx) / pxPerMs).toLong()
                            ranges.firstOrNull { ms >= it.startMs && ms < it.endMs }?.let { onSelectClip(it.id) }
                        }
                    },
            ) {
                for (i in visible) {
                    val tile = tiles.getOrNull(i) ?: continue
                    key(tile.clipId, tile.startMs) {
                        ThumbTile(
                            tile = tile,
                            xPx = (halfPx + tile.startMs * pxPerMs).roundToInt(),
                            widthPx = (tile.widthMs * pxPerMs).roundToInt().coerceAtLeast(1),
                            thumbnails = thumbnails,
                        )
                    }
                }
                // Clip outlines on top of the tiles; the selected clip gets a highlighted frame.
                for (r in ranges) {
                    val selected = r.id == selectedClipId
                    Box(
                        Modifier
                            .offset { IntOffset((halfPx + r.startMs * pxPerMs).roundToInt(), 0) }
                            .size(
                                width = with(density) { ((r.endMs - r.startMs) * pxPerMs).roundToInt().toDp() },
                                height = TimelineHeight,
                            )
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color(0x55000000),
                                shape = RoundedCornerShape(4.dp),
                            ),
                    )
                }
            }
        }

        // Fixed playhead in the centre of the viewport.
        Box(
            Modifier
                .align(Alignment.Center)
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White),
        )
    }
}

@Composable
private fun ThumbTile(tile: Tile, xPx: Int, widthPx: Int, thumbnails: ThumbnailLoader) {
    val density = LocalDensity.current
    var bitmap by remember(tile.uri, tile.sourceMs) {
        mutableStateOf<Bitmap?>(thumbnails.cached(tile.uri, tile.sourceMs, EditorViewModel.TILE_THUMB_HEIGHT))
    }
    LaunchedEffect(tile.uri, tile.sourceMs) {
        if (bitmap == null) {
            bitmap = thumbnails.load(tile.uri, tile.sourceMs, EditorViewModel.TILE_THUMB_HEIGHT)
        }
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(
        Modifier
            .offset { IntOffset(xPx, 0) }
            .size(
                width = with(density) { widthPx.toDp() },
                height = TimelineHeight,
            )
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Convenience so callers don't need to import foundation for the scroll state. */
@Composable
fun rememberTimelineScrollState(): ScrollState = rememberScrollState()
