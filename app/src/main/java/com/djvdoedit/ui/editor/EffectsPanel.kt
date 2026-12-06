package com.djvdoedit.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.pointerInput
import com.djvdoedit.domain.model.EffectInstance
import com.djvdoedit.ui.common.formatClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.render.effects.EffectCatalog
import com.djvdoedit.render.effects.EffectCategory
import com.djvdoedit.render.effects.EffectDef
import com.djvdoedit.render.effects.EffectThumbRenderer
import com.djvdoedit.ui.theme.EditorPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The effect screen under the preview: a layer selector (swipe left/right, or up/down, to pick another layer),
 * the effect store ("Effects") and full controls for every applied effect ("Customize").
 *
 * Tapping an effect in the store while one of the applied effects is selected swaps it (fast browsing);
 * pick "+ New" to stack another one instead.
 */
@Composable
fun EffectsPanel(
    layers: List<Layer>,
    layer: Layer,
    frameMs: Long,
    rendering: Boolean,
    activeId: String?,
    onActiveChange: (String?) -> Unit,
    onSelectLayer: (String) -> Unit,
    onApply: (effectId: String) -> Unit,
    onRemove: (instanceId: String) -> Unit,
    onClear: () -> Unit,
    onEditBegin: () -> Unit,
    onEdit: (instanceId: String, change: (EffectInstance) -> EffectInstance) -> Unit,
    onEditEnd: () -> Unit,
    playheadMs: () -> Long,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Thumbnails show the clip's own frame at the playhead, with each effect applied by the GPU.
    val context = LocalContext.current
    val renderer = remember { EffectThumbRenderer(context.applicationContext) }
    DisposableEffect(renderer) { onDispose { renderer.release() } }
    val frameUri = layer.clip.uri
    val frame by produceState<Bitmap?>(null, frameUri, frameMs) {
        value = withContext(Dispatchers.IO) { loadFrame(context, frameUri, frameMs) }
    }
    val frameKey = "$frameUri@$frameMs"

    var tab by remember { mutableStateOf(0) } // 0 = store, 1 = customize
    var category by remember { mutableStateOf<EffectCategory?>(null) }
    var query by remember { mutableStateOf("") }
    val shown = remember(category, query) {
        val base = category?.let { EffectCatalog.inCategory(it) } ?: EffectCatalog.all
        val q = query.trim()
        if (q.isEmpty()) base else base.filter { it.name.contains(q, ignoreCase = true) }
    }
    val applied = layer.effects
    val active = applied.firstOrNull { it.id == activeId }
    val appliedIds = remember(applied) { applied.map { it.effectId }.toSet() }

    Column(modifier.fillMaxWidth().background(EditorPalette.Bar)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(EditorPalette.Divider))

        // Header
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Effects", color = Color.White, fontSize = 14.sp)
            Text(
                if (rendering) "  Rendering preview…" else "  ${EffectCatalog.all.size} effects",
                color = if (rendering) Color(0xFFFFD66B) else EditorPalette.TickMajor,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            if (applied.isNotEmpty()) {
                TextButton(onClick = onClear) { Text("Clear all", fontSize = 12.sp, color = EditorPalette.Marker) }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Check, contentDescription = "Done", tint = EditorPalette.Icon)
            }
        }

        LayerSelector(layers, layer.id, onSelectLayer)

        // Applied effects of this layer
        if (applied.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                applied.forEach { inst ->
                    val def = EffectCatalog.find(inst.effectId)
                    val isActive = inst.id == active?.id
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (isActive) Color.White else EditorPalette.Pill)
                            .clickable { onActiveChange(if (isActive) null else inst.id) }
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            def?.name ?: "Missing effect",
                            color = if (isActive) Color.Black else Color.White,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 120.dp),
                        )
                        IconButton(onClick = { onRemove(inst.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Remove",
                                tint = if (isActive) Color.Black else EditorPalette.Icon,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
                Text(
                    "+ New",
                    color = if (active == null) Color(0xFF7FD6FF) else Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .border(BorderStroke(1.dp, EditorPalette.Handle), RoundedCornerShape(50))
                        .clickable { onActiveChange(null) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Tabs
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            TabLabel("Effects", tab == 0) { tab = 0 }
            TabLabel(if (applied.isEmpty()) "Customize" else "Customize (${applied.size})", tab == 1) { tab = 1 }
        }

        if (tab == 0) {
            // Search + categories
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .width(108.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(50))
                        .background(EditorPalette.Pill)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (query.isEmpty()) Text("Search", color = EditorPalette.TickMajor, fontSize = 12.sp)
                            inner()
                        },
                    )
                }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CategoryLabel("All", category == null) { category = null }
                    EffectCategory.entries.forEach { c ->
                        CategoryLabel(c.label, category == c) { category = c }
                    }
                }
            }

            // Effect grid
            LazyVerticalGrid(
                columns = GridCells.Adaptive(92.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shown, key = { it.id }) { def ->
                    EffectTile(def, frame, frameKey, renderer, applied = def.id in appliedIds, onClick = {
                        onApply(def.id)
                    })
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                    Text("No effect matches \"$query\"", color = EditorPalette.TickMajor, fontSize = 12.sp)
                }
            }
        } else {
            val target = active ?: applied.lastOrNull()
            if (target == null) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("Add an effect first, then tune every control here", color = EditorPalette.TickMajor, fontSize = 12.sp)
                }
            } else {
                EffectControls(
                    layer = layer,
                    instance = target,
                    onEditBegin = onEditBegin,
                    onEdit = { change -> onEdit(target.id, change) },
                    onEditEnd = onEditEnd,
                    onRemove = { onRemove(target.id) },
                    playheadMs = playheadMs,
                    onSeek = onSeek,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TabLabel(text: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            color = if (selected) Color.White else EditorPalette.TickMajor,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 5.dp),
        )
        Box(Modifier.width(24.dp).height(2.dp).background(if (selected) Color.White else Color.Transparent))
    }
}

/**
 * Layers as cards, bottom -> top. Swipe left/right to move to the neighbouring layer, or up/down
 * (up = the layer above, down = the layer below).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LayerSelector(layers: List<Layer>, selectedId: String, onSelect: (String) -> Unit) {
    if (layers.isEmpty()) return
    val index = layers.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = index) { layers.size }
    LaunchedEffect(index, layers.size) {
        if (pager.currentPage != index && index < layers.size) pager.animateScrollToPage(index)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            val id = layers.getOrNull(page)?.id
            if (id != null && id != selectedId) onSelect(id)
        }
    }
    val currentIndex by rememberUpdatedState(index)
    val currentLayers by rememberUpdatedState(layers)
    Box(
        Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        val step = when {
                            total < -48f -> 1 // swipe up: the layer above
                            total > 48f -> -1 // swipe down: the layer below
                            else -> 0
                        }
                        val target = (currentIndex + step).coerceIn(0, currentLayers.size - 1)
                        if (step != 0 && target != currentIndex) onSelect(currentLayers[target].id)
                    },
                ) { _, dy -> total += dy }
            },
    ) {
        HorizontalPager(
            state = pager,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 56.dp),
            pageSpacing = 8.dp,
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) { page ->
            val l = layers[page]
            val isSelected = l.id == selectedId
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EditorPalette.Pill)
                    .then(if (isSelected) Modifier.border(BorderStroke(1.5.dp, Color.White), RoundedCornerShape(10.dp)) else Modifier)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Layer ${page + 1} of ${layers.size}", color = Color.White, fontSize = 12.sp)
                    Text(
                        "${l.clip.name} · ${formatClock(l.startMs)}–${formatClock(l.endMs)}",
                        color = EditorPalette.TickMajor,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (l.effects.isNotEmpty()) {
                    Text("fx ${l.effects.size}", color = Color(0xFFFFD66B), fontSize = 11.sp)
                }
            }
        }
    }
}

/** Decoded thumbnails survive scrolling and reopening the panel (about 110 small images). */
private object ThumbCache {
    private val cache = android.util.LruCache<String, ImageBitmap>(160)
    fun get(id: String): ImageBitmap? = cache.get(id)
    fun put(id: String, bitmap: ImageBitmap) { cache.put(id, bitmap) }
}

@Composable
private fun CategoryLabel(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (selected) Color.White else EditorPalette.TickMajor,
        fontSize = 13.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 6.dp),
    )
}

@Composable
private fun EffectTile(
    def: EffectDef,
    frame: Bitmap?,
    frameKey: String,
    renderer: EffectThumbRenderer,
    applied: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val key = "$frameKey|${def.id}"
    // The real thing: this clip's frame with the effect applied (rendered once, then cached).
    val live by produceState<ImageBitmap?>(ThumbCache.get(key), frame, key) {
        if (value == null && frame != null) {
            value = renderer.render(frame, frameKey, def)?.asImageBitmap()?.also { ThumbCache.put(key, it) }
        }
    }
    // Until then (or if GL is unavailable): the bundled sample thumbnail.
    val sample by produceState<ImageBitmap?>(ThumbCache.get(def.id), def.id) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open(def.thumbnailAsset).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                }.getOrNull()
            }?.also { ThumbCache.put(def.id, it) }
        }
    }
    val thumb = live ?: sample
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.5f)
                .clip(shape)
                .background(EditorPalette.Pill)
                .then(if (applied) Modifier.border(BorderStroke(2.dp, Color.White), shape) else Modifier),
        ) {
            thumb?.let { Image(it, contentDescription = def.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Text(
            def.name,
            color = if (applied) Color.White else EditorPalette.TickMajor,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

/** The video frame at [ms] of the source, centre-cropped to 3:2 and scaled for thumbnails. */
private fun loadFrame(context: android.content.Context, uri: String, ms: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, Uri.parse(uri))
        val raw = retriever.getFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        val targetH = (raw.width / 1.5f).toInt().coerceAtMost(raw.height)
        val targetW = (targetH * 1.5f).toInt().coerceAtMost(raw.width)
        val cropped = Bitmap.createBitmap(raw, (raw.width - targetW) / 2, (raw.height - targetH) / 2, targetW, targetH)
        Bitmap.createScaledBitmap(cropped, EffectThumbRenderer.W * 2, EffectThumbRenderer.H * 2, true)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
