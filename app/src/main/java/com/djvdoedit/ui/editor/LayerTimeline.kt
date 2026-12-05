package com.djvdoedit.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.render.cache.ChunkState
import com.djvdoedit.render.cache.RenderCache
import com.djvdoedit.render.preview.LayerPreviewEngine
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import com.djvdoedit.ui.common.formatClock
import com.djvdoedit.ui.theme.EditorPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Horizontal zoom of the timeline: how many dp one second occupies. Pinch with two fingers to change. */
@Stable
class TimelineZoom(initialDpPerSecond: Float = 60f) {
    var dpPerSecond by mutableFloatStateOf(initialDpPerSecond)
}

/** Everything the timeline can ask the editor to do. Created once per screen so it stays stable. */
@Stable
class TimelineActions(
    val onSelect: (String?) -> Unit,
    val onToggleVisible: (String) -> Unit,
    val onScrubStart: () -> Unit,
    val onScrubEnd: () -> Unit,
    val onBeginGesture: () -> Unit,
    val onMove: (layerId: String, startMs: Long) -> Unit,
    val onTrimStart: (layerId: String, edgeMs: Long) -> Unit,
    val onTrimEnd: (layerId: String, edgeMs: Long) -> Unit,
    val onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
    val onEndGesture: () -> Unit,
    val onSelectAudio: (String?) -> Unit,
    val onMoveAudio: (id: String, startMs: Long) -> Unit,
    val onTrimAudioStart: (id: String, edgeMs: Long) -> Unit,
    val onTrimAudioEnd: (id: String, edgeMs: Long) -> Unit,
)

private val RowHeight = 44.dp
private val RowGap = 4.dp
private val RowsTopPadding = 2.dp
private val RulerHeight = 30.dp
private val PillWidth = 54.dp
private val HandleWidth = 36.dp
private val TileWidth = 44.dp
private val EdgeGrab = 24.dp
private const val MIN_DP_PER_SECOND = 12f
private const val MAX_DP_PER_SECOND = 400f
private const val THUMB_QUANT_MS = 250L
private val RulerStepsMs = longArrayOf(100, 200, 500, 1_000, 2_000, 5_000, 10_000, 30_000, 60_000, 300_000)

/**
 * Layer timeline in the style of a short-video editor: the bottom layer is the main track, layers
 * stacked above it are overlays, with "Add audio" / "Add text" tracks underneath. A fixed white playhead
 * sits in the middle and the content scrolls beneath it.
 *
 * - drag on empty space / ruler: scrub (with fling); two fingers: zoom
 * - tap a strip: select; long-press + drag a strip: move it in time (snaps to playhead and other layers)
 * - selected strip: drag its white end handles to trim
 * - selected strip with several layers: drag the ≡ handle at the right to change the stacking order
 *
 * Every drag pushes its change to [actions] immediately so the preview updates in real time.
 */
@Composable
fun LayerTimeline(
    layers: List<Layer>,
    selectedId: String?,
    audio: List<AudioClip>,
    selectedAudioId: String?,
    markers: List<Long>,
    engine: LayerPreviewEngine,
    zoom: TimelineZoom,
    cache: RenderCache?,
    thumbnails: ThumbnailLoader,
    actions: TimelineActions,
    allMuted: Boolean,
    onToggleMuteAll: () -> Unit,
    onSoon: (String) -> Unit,
    onAddAudio: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pxPerMs = zoom.dpPerSecond * density.density / 1000f
    val pxPerMsState = rememberUpdatedState(pxPerMs)
    val totalMs = layers.maxOfOrNull { it.endMs } ?: 0L
    val totalState = rememberUpdatedState(totalMs)
    val layersState = rememberUpdatedState(layers)
    val selectedState = rememberUpdatedState(selectedId)
    var flingJob by remember { mutableStateOf<Job?>(null) }

    val dragState = rememberDraggableState { dx ->
        val p = (engine.positionMs - dx / pxPerMsState.value).roundToLong().coerceIn(0L, totalState.value)
        engine.seekTo(p)
    }

    BoxWithConstraints(
        modifier
            .background(EditorPalette.Bar)
            .clipToBounds()
            .pinchZoom(zoom)
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = {
                    flingJob?.cancel()
                    actions.onScrubStart()
                },
                onDragStopped = { velocity ->
                    if (abs(velocity) < 150f) {
                        actions.onScrubEnd()
                    } else {
                        flingJob = scope.launch {
                            var last = 0f
                            Animatable(0f).animateDecay(velocity, exponentialDecay()) {
                                val delta = value - last
                                last = value
                                val p = (engine.positionMs - delta / pxPerMsState.value)
                                    .roundToLong().coerceIn(0L, totalState.value)
                                engine.seekTo(p)
                            }
                            actions.onScrubEnd()
                        }
                    }
                },
            ),
    ) {
        val viewportPx = constraints.maxWidth.toFloat()
        val centerPx = viewportPx / 2f
        val pitchPx = with(density) { (RowHeight + RowGap).toPx() }
        val topPadPx = with(density) { RowsTopPadding.toPx() }
        val handleZonePx = with(density) { HandleWidth.toPx() }
        val rowScroll = rememberScrollState()

        Column(Modifier.fillMaxSize()) {
            Ruler(engine, markers, pxPerMs, Modifier.fillMaxWidth().height(RulerHeight))

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures { actions.onSelect(null) } }
                    // Layer re-ordering: a touch that starts on the selected layer's ≡ handle is claimed here
                    // (before the rows see it) and tracked in container coordinates, which don't move when
                    // rows swap places.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val list = layersState.value
                            if (list.size < 2 || down.position.x < size.width - handleZonePx) return@awaitEachGesture
                            fun slotAt(y: Float) = floor((y + rowScroll.value - topPadPx) / pitchPx).toInt()
                            val startSlot = slotAt(down.position.y)
                            if (startSlot !in list.indices) return@awaitEachGesture
                            // Only the selected layer shows a handle, so only it can be dragged from there.
                            if (list[list.lastIndex - startSlot].id != selectedState.value) return@awaitEachGesture

                            down.consume()
                            var index = list.lastIndex - startSlot
                            actions.onSelect(list[index].id)
                            actions.onBeginGesture()
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                val target = list.lastIndex - slotAt(change.position.y).coerceIn(0, list.lastIndex)
                                if (target != index) {
                                    actions.onReorder(index, target)
                                    index = target
                                }
                            }
                            actions.onEndGesture()
                        }
                    },
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rowScroll)
                        .padding(top = RowsTopPadding, bottom = 16.dp),
                ) {
                    val mainExtras: @Composable BoxScope.() -> Unit = {
                        MainTrackExtras(centerPx, pxPerMs, engine, totalMs, allMuted, onToggleMuteAll, onSoon, onAdd)
                    }
                    // Top layer first, so the visual stack matches the real stacking order.
                    for (index in layers.indices.reversed()) {
                        val layer = layers[index]
                        key(layer.id) {
                            LayerRow(
                                layer = layer,
                                allLayers = layers,
                                selected = layer.id == selectedId,
                                centerPx = centerPx,
                                pxPerMs = pxPerMs,
                                engine = engine,
                                cache = cache,
                                thumbnails = thumbnails,
                                actions = actions,
                                extras = if (index == 0) mainExtras else null,
                            )
                        }
                    }
                    if (layers.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(RowHeight + RowGap)) { mainExtras() }
                    }
                    for (clip in audio) {
                        key(clip.id) {
                            AudioRow(clip, audio, layers, clip.id == selectedAudioId, centerPx, pxPerMs, engine, actions)
                        }
                    }
                    TrackPlaceholderRow("♪", "Add audio", centerPx, pxPerMs, engine, totalMs, onAddAudio)
                    TrackPlaceholderRow("T", "Add text", centerPx, pxPerMs, engine, totalMs) { onSoon("Text") }
                }
            }
        }

        // Fixed white playhead.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = RulerHeight - 4.dp)
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White),
        )
        TimeReadout(engine, totalMs, Modifier.align(Alignment.TopStart).height(RulerHeight).padding(start = 12.dp))
    }
}

// ---------------------------------------------------------------------------------------- ruler

private val RulerLabelStepsMs = longArrayOf(1_000, 2_000, 5_000, 10_000, 30_000, 60_000, 120_000, 300_000, 600_000)

/** "00:00 • 00:01 • 00:02 •" style ruler; the left part is kept free for the time readout. */
@Composable
private fun Ruler(engine: LayerPreviewEngine, markers: List<Long>, pxPerMs: Float, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = remember { TextStyle(color = EditorPalette.TickMajor, fontSize = 10.sp) }
    Canvas(modifier) {
        val pos = engine.positionMs.toFloat()
        val center = size.width / 2f
        val minX = 104.dp.toPx()
        val fromMs = pos - center / pxPerMs
        val toMs = pos + center / pxPerMs
        val step = RulerLabelStepsMs.firstOrNull { it * pxPerMs >= 54.dp.toPx() } ?: RulerLabelStepsMs.last()

        clipRect(minX, 0f, size.width, size.height) {
            var i = ceil(max(fromMs - step, 0f) / step).toLong()
            while (true) {
                val t = i * step
                if (t > toMs + step) break
                val x = center + (t - pos) * pxPerMs
                val label = measurer.measure(formatClock(t), style)
                drawText(label, topLeft = Offset(x - label.size.width / 2f, (size.height - label.size.height) / 2f))
                drawCircle(
                    EditorPalette.TickMinor,
                    radius = 1.6.dp.toPx(),
                    center = Offset(x + step * pxPerMs / 2f, size.height / 2f),
                )
                i++
            }
            for (m in markers) {
                val x = center + (m - pos) * pxPerMs
                if (x < -4f || x > size.width + 4f) continue
                drawLine(EditorPalette.Marker, Offset(x, size.height * 0.55f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            }
        }
    }
}

/** "00:01 / 00:03": only this tiny composable recomposes while playing. */
@Composable
private fun TimeReadout(engine: LayerPreviewEngine, totalMs: Long, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Row {
            Text(formatClock(engine.positionMs), color = Color.White, fontSize = 12.sp)
            Text(" / ${formatClock(totalMs)}", color = EditorPalette.TickMajor, fontSize = 12.sp)
        }
    }
}

private val CacheGreen = Color(0xFF39D353)
private val CacheYellow = Color(0xFFFFC107)
private val CacheGrey = Color(0xFF8A8D96)
private val CacheRed = Color(0xFFB04A4A)

// ------------------------------------------------------------------------------- main track extras

private val MuteWidth = 58.dp
private val CoverWidth = 46.dp
private val PlaceholderHeight = 36.dp

/** Left of 0: "Mute clip" and "Cover"; right of the last clip: the "+" add button. Both scroll with the timeline. */
@Composable
private fun BoxScope.MainTrackExtras(
    centerPx: Float,
    pxPerMs: Float,
    engine: LayerPreviewEngine,
    totalMs: Long,
    allMuted: Boolean,
    onToggleMuteAll: () -> Unit,
    onSoon: (String) -> Unit,
    onAdd: () -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.toPx() }
    val leftWidthPx = with(density) { (MuteWidth + 6.dp + CoverWidth).toPx() }
    Row(
        Modifier
            .align(Alignment.CenterStart)
            .width(MuteWidth + 6.dp + CoverWidth)
            .height(RowHeight)
            .offset { IntOffset((centerPx - engine.positionMs * pxPerMs - gapPx - leftWidthPx).roundToInt(), 0) },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SideChip(
            width = MuteWidth,
            icon = if (allMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
            label = if (allMuted) "Unmute" else "Mute clip",
            onClick = onToggleMuteAll,
        )
        SideChip(width = CoverWidth, icon = Icons.Filled.Edit, label = "Cover", onClick = { onSoon("Cover") })
    }
    Box(
        Modifier
            .align(Alignment.CenterStart)
            .width(56.dp)
            .height(RowHeight)
            .offset { IntOffset((centerPx + (totalMs - engine.positionMs) * pxPerMs + gapPx).roundToInt(), 0) }
            .clip(RoundedCornerShape(6.dp))
            .background(EditorPalette.Pill)
            .clickable(onClick = onAdd),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add video", tint = Color.Black, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SideChip(width: androidx.compose.ui.unit.Dp, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .width(width)
            .fillMaxHeight()
            .clip(RoundedCornerShape(6.dp))
            .background(EditorPalette.Pill)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = EditorPalette.Icon, modifier = Modifier.size(17.dp))
        Text(label, color = EditorPalette.Icon, fontSize = 9.sp, maxLines = 1)
    }
}

/** "♪ Add audio" / "T Add text" rows; they only announce that the feature is coming. */
@Composable
private fun TrackPlaceholderRow(
    glyph: String,
    label: String,
    centerPx: Float,
    pxPerMs: Float,
    engine: LayerPreviewEngine,
    totalMs: Long,
    onClick: () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val style = remember { TextStyle(color = EditorPalette.TickMajor, fontSize = 12.sp) }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(PlaceholderHeight + RowGap)
            .pointerInput(centerPx, pxPerMs, totalMs) {
                detectTapGestures { tap ->
                    val x0 = centerPx - engine.positionMs * pxPerMs
                    val barW = max(totalMs * pxPerMs, 130.dp.toPx())
                    if (tap.x in (x0 - 52.dp.toPx())..(x0 + barW)) onClick()
                }
            },
    ) {
        val x0 = centerPx - engine.positionMs * pxPerMs
        val h = PlaceholderHeight.toPx()
        val corner = CornerRadius(6.dp.toPx())
        val barW = max(totalMs * pxPerMs, 130.dp.toPx())
        drawRoundRect(EditorPalette.Pill, Offset(x0, 0f), Size(barW, h), corner)
        val text = measurer.measure("+  $label", style)
        val tx = max(x0, 0f) + 12.dp.toPx()
        if (tx + text.size.width < x0 + barW) drawText(text, topLeft = Offset(tx, (h - text.size.height) / 2f))

        val box = PlaceholderHeight.toPx()
        val bx = x0 - 8.dp.toPx() - box
        drawRoundRect(EditorPalette.Pill, Offset(bx, 0f), Size(box, h), corner)
        val g = measurer.measure(glyph, TextStyle(color = EditorPalette.TickMajor, fontSize = 16.sp))
        drawText(g, topLeft = Offset(bx + (box - g.size.width) / 2f, (h - g.size.height) / 2f))
    }
}

// ------------------------------------------------------------------------------------ layer row

@Composable
private fun LayerRow(
    layer: Layer,
    allLayers: List<Layer>,
    selected: Boolean,
    centerPx: Float,
    pxPerMs: Float,
    engine: LayerPreviewEngine,
    cache: RenderCache?,
    thumbnails: ThumbnailLoader,
    actions: TimelineActions,
    extras: (@Composable BoxScope.() -> Unit)?,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(RowHeight + RowGap)
            .padding(bottom = RowGap),
    ) {
        ClipStrip(layer, allLayers, selected, centerPx, pxPerMs, engine, cache, thumbnails, actions, Modifier.fillMaxSize())

        // ≡ handle on the right, only on the selected layer (drag handled by the container, see LayerTimeline).
        if (selected && allLayers.size > 1) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(HandleWidth)
                    .fillMaxHeight()
                    .background(EditorPalette.Bar.copy(alpha = 0.75f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Menu,
                    contentDescription = "Drag to reorder",
                    tint = EditorPalette.Icon,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        extras?.invoke(this)
    }
}

@Composable
private fun ClipStrip(
    layer: Layer,
    allLayers: List<Layer>,
    selected: Boolean,
    centerPx: Float,
    pxPerMs: Float,
    engine: LayerPreviewEngine,
    cache: RenderCache?,
    thumbnails: ThumbnailLoader,
    actions: TimelineActions,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val tilePx = with(density) { TileWidth.toPx() }
    val nameStyle = remember { TextStyle(color = Color.White, fontSize = 10.sp) }
    val fxStyle = remember { TextStyle(color = Color(0xFFFFD66B), fontSize = 9.sp) }

    // Latest values for the long-lived gesture coroutine (it must not restart while a drag is running).
    val layerState = rememberUpdatedState(layer)
    val layersState = rememberUpdatedState(allLayers)
    val selectedState = rememberUpdatedState(selected)
    val pxState = rememberUpdatedState(pxPerMs)
    val centerState = rememberUpdatedState(centerPx)

    val images = remember(layer.id) { HashMap<Long, ImageBitmap>() }
    var version by remember(layer.id) { mutableIntStateOf(0) }

    // Which thumbnails the visible part of this strip needs. Recomputed as the playhead moves,
    // but only changes (and restarts the loader) when the set of needed frames changes.
    val neededKeys by remember(layer, pxPerMs, centerPx, tilePx) {
        derivedStateOf { thumbKeys(layer, engine.positionMs, pxPerMs, centerPx, tilePx) }
    }
    LaunchedEffect(neededKeys, layer.clip.uri) {
        for (key in neededKeys) {
            if (images.containsKey(key)) continue
            val bitmap = thumbnails.load(layer.clip.uri, key, EditorViewModel.TILE_THUMB_HEIGHT) ?: continue
            images[key] = bitmap.asImageBitmap()
            version++
        }
        if (images.size > 80) images.keys.retainAll(neededKeys.toSet())
    }

    Canvas(
        modifier.pointerInput(layer.id) {
            layerGestures(
                layerState, layersState, selectedState, pxState, centerState, engine, actions,
                onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            )
        },
    ) {
        @Suppress("UNUSED_VARIABLE")
        val redrawOnImageLoaded = version

        val left = centerPx + (layer.startMs - engine.positionMs) * pxPerMs
        val width = layer.durationMs * pxPerMs
        val right = left + width
        if (right < 0f || left > size.width) return@Canvas
        val h = size.height
        val corner = CornerRadius(4.dp.toPx())

        drawRoundRect(EditorPalette.BarBase, Offset(left, 0f), Size(width, h), corner)

        val visL = max(left, 0f)
        val visR = min(right, size.width)
        clipRect(visL, 0f, visR, h) {
            val first = floor((visL - left) / tilePx).toInt().coerceAtLeast(0)
            val last = floor((visR - left) / tilePx).toInt()
            val tileAspect = tilePx / h
            for (i in first..last) {
                val image = images[thumbKey(layer, i, tilePx, pxPerMs)] ?: continue
                // Centre-crop the frame into the tile.
                val imageAspect = image.width.toFloat() / image.height
                val srcW: Int
                val srcH: Int
                if (imageAspect > tileAspect) {
                    srcH = image.height
                    srcW = (image.height * tileAspect).toInt().coerceAtLeast(1)
                } else {
                    srcW = image.width
                    srcH = (image.width / tileAspect).toInt().coerceAtLeast(1)
                }
                drawImage(
                    image = image,
                    srcOffset = IntOffset((image.width - srcW) / 2, (image.height - srcH) / 2),
                    srcSize = IntSize(srcW, srcH),
                    dstOffset = IntOffset((left + i * tilePx).roundToInt(), 0),
                    dstSize = IntSize(tilePx.roundToInt() + 1, h.roundToInt()),
                )
            }
        }

        if (!layer.visible) {
            drawRoundRect(EditorPalette.Bar.copy(alpha = 0.62f), Offset(left, 0f), Size(width, h), corner)
        }

        drawRoundRect(
            color = if (selected) Color.White else Color(0x66000000),
            topLeft = Offset(left, 0f),
            size = Size(width, h),
            cornerRadius = corner,
            style = Stroke(width = (if (selected) 2.dp else 1.dp).toPx()),
        )

        // Render-cache line: green = pre-rendered (plays smooth), yellow = rendering now, grey = not yet.
        if (cache != null) {
            val lineH = 3.dp.toPx()
            val first = (layer.startMs / RenderCache.CHUNK_MS).toInt()
            val lastChunk = ((layer.endMs - 1) / RenderCache.CHUNK_MS).toInt()
            clipRect(visL, 0f, visR, h) {
                for (i in first..lastChunk) {
                    val segStart = max(i * RenderCache.CHUNK_MS, layer.startMs)
                    val segEnd = min((i + 1) * RenderCache.CHUNK_MS, layer.endMs)
                    val x0 = centerPx + (segStart - engine.positionMs) * pxPerMs
                    val x1 = centerPx + (segEnd - engine.positionMs) * pxPerMs
                    if (x1 < visL || x0 > visR) continue
                    val color = when (cache.state(i)) {
                        ChunkState.READY, ChunkState.LIVE -> CacheGreen
                        ChunkState.RENDERING -> CacheYellow
                        ChunkState.FAILED -> CacheRed
                        else -> CacheGrey
                    }
                    drawRect(color, Offset(x0, h - lineH), Size((x1 - x0).coerceAtLeast(1f) , lineH))
                }
            }
        }

        // "fx N" badge: this layer has effects (they show in the green rendered preview and in the export).
        if (layer.effects.isNotEmpty() && width > 56.dp.toPx()) {
            val label = textMeasurer.measure("fx ${layer.effects.size}", fxStyle)
            val bx = max(left, 0f) + (if (selected) 16.dp.toPx() else 6.dp.toPx())
            val by = 4.dp.toPx()
            if (bx + label.size.width + 8.dp.toPx() < right) {
                drawRoundRect(
                    Color(0xCC000000),
                    Offset(bx - 4.dp.toPx(), by - 1.dp.toPx()),
                    Size(label.size.width + 8.dp.toPx(), label.size.height + 2.dp.toPx()),
                    CornerRadius(4.dp.toPx()),
                )
                drawText(label, topLeft = Offset(bx, by))
            }
        }

        if (selected) {
            val handleW = 12.dp.toPx()
            val grip = Color(0xFF333336)
            drawRoundRect(Color.White, Offset(left, 0f), Size(handleW, h), corner)
            drawRoundRect(Color.White, Offset(right - handleW, 0f), Size(handleW, h), corner)
            drawLine(grip, Offset(left + handleW / 2f, h * 0.3f), Offset(left + handleW / 2f, h * 0.7f), strokeWidth = 2.dp.toPx())
            drawLine(grip, Offset(right - handleW / 2f, h * 0.3f), Offset(right - handleW / 2f, h * 0.7f), strokeWidth = 2.dp.toPx())
        }
    }
}


// ------------------------------------------------------------------------------------- audio rows

private val AudioColor = Color(0xFF1F5566)

/** One background-audio clip: a coloured strip with its name; selectable, movable and trimmable like a layer. */
@Composable
private fun AudioRow(
    clip: AudioClip,
    allAudio: List<AudioClip>,
    layers: List<Layer>,
    selected: Boolean,
    centerPx: Float,
    pxPerMs: Float,
    engine: LayerPreviewEngine,
    actions: TimelineActions,
) {
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val style = remember { TextStyle(color = Color.White, fontSize = 11.sp) }
    val clipState = rememberUpdatedState(clip)
    val audioState = rememberUpdatedState(allAudio)
    val layersState = rememberUpdatedState(layers)
    val selectedState = rememberUpdatedState(selected)
    val pxState = rememberUpdatedState(pxPerMs)
    val centerState = rememberUpdatedState(centerPx)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(PlaceholderHeight + RowGap)
            .pointerInput(clip.id) {
                audioGestures(
                    clipState, audioState, layersState, selectedState, pxState, centerState, engine, actions,
                    onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                )
            },
    ) {
        val left = centerPx + (clip.startMs - engine.positionMs) * pxPerMs
        val width = clip.durationMs * pxPerMs
        val right = left + width
        if (right < 0f || left > size.width) return@Canvas
        val h = PlaceholderHeight.toPx()
        val corner = CornerRadius(6.dp.toPx())
        drawRoundRect(AudioColor, Offset(left, 0f), Size(width, h), corner)

        // Fade ramps.
        val ramp = Color(0x99FFFFFF)
        if (clip.fadeInMs > 0L) {
            drawLine(ramp, Offset(left, h), Offset(left + clip.fadeInMs * pxPerMs, h * 0.18f), strokeWidth = 1.5.dp.toPx())
        }
        if (clip.fadeOutMs > 0L) {
            drawLine(ramp, Offset(right - clip.fadeOutMs * pxPerMs, h * 0.18f), Offset(right, h), strokeWidth = 1.5.dp.toPx())
        }

        val textLeft = max(left, 0f) + 12.dp.toPx()
        val maxTextWidth = (min(right, size.width) - textLeft - 10.dp.toPx()).toInt()
        if (maxTextWidth > 40.dp.toPx()) {
            val label = measurer.measure(
                text = "♪  ${clip.name}",
                style = style,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                maxLines = 1,
                constraints = Constraints(maxWidth = maxTextWidth),
            )
            drawText(label, topLeft = Offset(textLeft, (h - label.size.height) / 2f))
        }

        if (selected) {
            drawRoundRect(Color.White, Offset(left, 0f), Size(width, h), corner, style = Stroke(width = 2.dp.toPx()))
            val handleW = 10.dp.toPx()
            val grip = Color(0xFF333336)
            drawRoundRect(Color.White, Offset(left, 0f), Size(handleW, h), corner)
            drawRoundRect(Color.White, Offset(right - handleW, 0f), Size(handleW, h), corner)
            drawLine(grip, Offset(left + handleW / 2f, h * 0.3f), Offset(left + handleW / 2f, h * 0.7f), strokeWidth = 2.dp.toPx())
            drawLine(grip, Offset(right - handleW / 2f, h * 0.3f), Offset(right - handleW / 2f, h * 0.7f), strokeWidth = 2.dp.toPx())
        }
    }
}

private suspend fun PointerInputScope.audioGestures(
    clipState: State<AudioClip>,
    audioState: State<List<AudioClip>>,
    layersState: State<List<Layer>>,
    selectedState: State<Boolean>,
    pxState: State<Float>,
    centerState: State<Float>,
    engine: LayerPreviewEngine,
    actions: TimelineActions,
    onLongPress: () -> Unit,
) {
    val edgeGrabPx = EdgeGrab.toPx()
    val snapPx = 10.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.isConsumed) return@awaitEachGesture

        val clip = clipState.value
        val pxPerMs = pxState.value
        val left = centerState.value + (clip.startMs - engine.positionMs) * pxPerMs
        val right = left + clip.durationMs * pxPerMs
        val x = down.position.x
        val onClip = x >= left && x <= right
        val selected = selectedState.value
        val grabLeft = selected && onClip && x <= left + edgeGrabPx
        val grabRight = selected && onClip && !grabLeft && x >= right - edgeGrabPx

        if (grabLeft || grabRight) {
            var over = 0f
            val moved = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                change.consume()
                over = overSlop
            }
            if (moved != null) {
                actions.onBeginGesture()
                var edge = (if (grabLeft) clip.startMs else clip.endMs).toFloat() + over / pxPerMs
                fun push() {
                    if (grabLeft) actions.onTrimAudioStart(clip.id, edge.roundToLong())
                    else actions.onTrimAudioEnd(clip.id, edge.roundToLong())
                }
                push()
                horizontalDrag(moved.id) { change ->
                    edge += change.positionChange().x / pxState.value
                    change.consume()
                    push()
                }
                actions.onEndGesture()
            }
            return@awaitEachGesture
        }

        val longPress = awaitLongPressOrCancellation(down.id)
        if (longPress == null) {
            val change = currentEvent.changes.firstOrNull { it.id == down.id }
            if (change != null && !change.pressed) actions.onSelectAudio(if (onClip) clip.id else null)
            return@awaitEachGesture
        }
        if (!onClip) return@awaitEachGesture

        onLongPress()
        actions.onSelectAudio(clip.id)
        actions.onBeginGesture()
        var raw = clip.startMs.toFloat()
        drag(longPress.id) { change ->
            raw += change.positionChange().x / pxState.value
            change.consume()
            val targets = ArrayList<Long>()
            targets += 0L
            targets += engine.positionMs
            layersState.value.forEach { targets += it.startMs; targets += it.endMs }
            audioState.value.forEach { if (it.id != clip.id) { targets += it.startMs; targets += it.endMs } }
            actions.onMoveAudio(clip.id, snapToTargets(raw, clip.durationMs, targets, snapPx / pxState.value))
        }
        actions.onEndGesture()
    }
}

/** Snaps a dragged clip's start (or end) to the nearest target within [thresholdMs]. */
private fun snapToTargets(raw: Float, durationMs: Long, targets: List<Long>, thresholdMs: Float): Long {
    var best = raw
    var bestDist = thresholdMs
    for (target in targets) {
        val dStart = abs(raw - target)
        if (dStart < bestDist) {
            bestDist = dStart
            best = target.toFloat()
        }
        val dEnd = abs(raw + durationMs - target)
        if (dEnd < bestDist) {
            bestDist = dEnd
            best = (target - durationMs).toFloat()
        }
    }
    return best.roundToLong().coerceAtLeast(0L)
}

// --------------------------------------------------------------------------------------- gestures

/**
 * Gestures of one layer strip. A short drag falls through to the timeline (scrub); a tap selects;
 * a long-press followed by a drag moves the layer; on a selected layer, dragging near either end trims it.
 */
private suspend fun PointerInputScope.layerGestures(
    layerState: State<Layer>,
    layersState: State<List<Layer>>,
    selectedState: State<Boolean>,
    pxState: State<Float>,
    centerState: State<Float>,
    engine: LayerPreviewEngine,
    actions: TimelineActions,
    onLongPress: () -> Unit,
) {
    val edgeGrabPx = EdgeGrab.toPx()
    val snapPx = 10.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.isConsumed) return@awaitEachGesture // claimed by the re-order handle

        val layer = layerState.value
        val pxPerMs = pxState.value
        val left = centerState.value + (layer.startMs - engine.positionMs) * pxPerMs
        val right = left + layer.durationMs * pxPerMs
        val x = down.position.x
        val onClip = x >= left && x <= right
        val selected = selectedState.value
        val grabLeft = selected && onClip && x <= left + edgeGrabPx
        val grabRight = selected && onClip && !grabLeft && x >= right - edgeGrabPx

        if (grabLeft || grabRight) {
            var over = 0f
            val moved = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                change.consume()
                over = overSlop
            }
            if (moved != null) {
                actions.onBeginGesture()
                var edge = (if (grabLeft) layer.startMs else layer.endMs).toFloat() + over / pxPerMs
                fun push() {
                    if (grabLeft) actions.onTrimStart(layer.id, edge.roundToLong())
                    else actions.onTrimEnd(layer.id, edge.roundToLong())
                }
                push()
                horizontalDrag(moved.id) { change ->
                    edge += change.positionChange().x / pxState.value
                    change.consume()
                    push()
                }
                actions.onEndGesture()
            }
            return@awaitEachGesture
        }

        val longPress = awaitLongPressOrCancellation(down.id)
        if (longPress == null) {
            // Released without moving = tap. (If the finger moved, the timeline scrub took over.)
            val change = currentEvent.changes.firstOrNull { it.id == down.id }
            if (change != null && !change.pressed) actions.onSelect(if (onClip) layer.id else null)
            return@awaitEachGesture
        }
        if (!onClip) return@awaitEachGesture

        onLongPress()
        actions.onSelect(layer.id)
        actions.onBeginGesture()
        var raw = layer.startMs.toFloat()
        drag(longPress.id) { change ->
            raw += change.positionChange().x / pxState.value
            change.consume()
            actions.onMove(
                layer.id,
                snapStart(raw, layer, layersState.value, engine.positionMs, pxState.value, snapPx),
            )
        }
        actions.onEndGesture()
    }
}

/** Snaps a dragged layer's start (or end) to 0, the playhead, or the edges of other layers when close. */
private fun snapStart(
    raw: Float,
    layer: Layer,
    all: List<Layer>,
    playheadMs: Long,
    pxPerMs: Float,
    thresholdPx: Float,
): Long {
    val duration = layer.durationMs
    var best = raw
    var bestDist = thresholdPx / pxPerMs
    fun consider(target: Long) {
        val dStart = abs(raw - target)
        if (dStart < bestDist) {
            bestDist = dStart
            best = target.toFloat()
        }
        val dEnd = abs(raw + duration - target)
        if (dEnd < bestDist) {
            bestDist = dEnd
            best = (target - duration).toFloat()
        }
    }
    consider(0L)
    consider(playheadMs)
    for (other in all) {
        if (other.id == layer.id) continue
        consider(other.startMs)
        consider(other.endMs)
    }
    return best.roundToLong().coerceAtLeast(0L)
}

/** Two-finger pinch changes the zoom. One-finger gestures are left untouched for scrub / layer drags. */
private fun Modifier.pinchZoom(zoom: TimelineZoom): Modifier = pointerInput(zoom) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var lastDistance = 0f
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                val distance = (pressed[0].position - pressed[1].position).getDistance()
                if (lastDistance > 0f) {
                    zoom.dpPerSecond =
                        (zoom.dpPerSecond * distance / lastDistance).coerceIn(MIN_DP_PER_SECOND, MAX_DP_PER_SECOND)
                }
                lastDistance = distance
                event.changes.forEach { it.consume() }
            } else {
                lastDistance = 0f
            }
        } while (event.changes.any { it.pressed })
    }
}

// ------------------------------------------------------------------------------------ thumbnails

/** Source-video timestamp (quantised so neighbouring tiles share cache entries) shown in tile [tileIndex]. */
private fun thumbKey(layer: Layer, tileIndex: Int, tilePx: Float, pxPerMs: Float): Long {
    val timelineOffsetMs = tileIndex * tilePx / pxPerMs
    val sourceMs = layer.clip.trimStartMs + (timelineOffsetMs * layer.clip.speed).toLong()
    val quantised = (sourceMs / THUMB_QUANT_MS) * THUMB_QUANT_MS
    return quantised.coerceIn(0L, maxOf(0L, layer.clip.sourceDurationMs - 1))
}

/** Thumbnails needed for the part of [layer] on screen (plus one tile of margin each side). */
private fun thumbKeys(layer: Layer, positionMs: Long, pxPerMs: Float, centerPx: Float, tilePx: Float): List<Long> {
    val left = centerPx + (layer.startMs - positionMs) * pxPerMs
    val right = left + layer.durationMs * pxPerMs
    val visL = max(left, -tilePx)
    val visR = min(right, centerPx * 2f + tilePx)
    if (visR <= visL) return emptyList()
    val first = floor((visL - left) / tilePx).toInt().coerceAtLeast(0)
    val last = floor((visR - left) / tilePx).toInt()
    return (first..last).map { thumbKey(layer, it, tilePx, pxPerMs) }.distinct()
}
