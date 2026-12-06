package com.djvdoedit.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
    onMove: (instanceId: String, delta: Int) -> Unit,
    onDuplicate: (instanceId: String) -> Unit,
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

    var mode by remember { mutableStateOf(0) } // 0 = applied list, 1 = store, 2 = customize
    var customId by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<EffectCategory?>(null) }
    var query by remember { mutableStateOf("") }
    val shown = remember(category, query) {
        val base = category?.let { EffectCatalog.inCategory(it) } ?: EffectCatalog.all
        val q = query.trim()
        if (q.isEmpty()) base else base.filter { it.name.contains(q, ignoreCase = true) }
    }
    val applied = layer.effects
    val appliedIds = remember(applied) { applied.map { it.effectId }.toSet() }
    LaunchedEffect(layer.id) { mode = 0; customId = null }
    val custom = applied.firstOrNull { it.id == customId }
    if (mode == 2 && custom == null) mode = 0

    Column(modifier.fillMaxWidth().background(Color(0xFF26282B))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(EditorPalette.Divider))
        when (mode) {
            2 -> EffectControls(
                layer = layer,
                instance = custom!!,
                onEditBegin = onEditBegin,
                onEdit = { change -> onEdit(custom.id, change) },
                onEditEnd = onEditEnd,
                onRemove = { onRemove(custom.id); mode = 0 },
                onDuplicate = { onDuplicate(custom.id) },
                onBack = { mode = 0 },
                playheadMs = playheadMs,
                onSeek = onSeek,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            1 -> Column(Modifier.fillMaxWidth().weight(1f)) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { mode = 0; onActiveChange(null) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Text("Add effect", color = Color.White, fontSize = 14.sp)
                    Text("  ${EffectCatalog.all.size} effects", color = EditorPalette.TickMajor, fontSize = 11.sp)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.width(108.dp).height(30.dp).clip(RoundedCornerShape(50)).background(EditorPalette.Pill).padding(horizontal = 12.dp),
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
                        EffectCategory.entries.forEach { c -> CategoryLabel(c.label, category == c) { category = c } }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(92.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(shown, key = { it.id }) { def ->
                        EffectTile(def, frame, frameKey, renderer, applied = def.id in appliedIds, onClick = { onApply(def.id) })
                    }
                }
                if (shown.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                        Text("No effect matches \"$query\"", color = EditorPalette.TickMajor, fontSize = 12.sp)
                    }
                }
            }
            else -> Row(Modifier.fillMaxWidth().weight(1f)) {
                // Left column: close, and the keyframe / easing buttons (they work on a selected value in Customize).
                Column(
                    Modifier.width(54.dp).fillMaxHeight().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.Check, contentDescription = "Done", tint = Color.White)
                    }
                    Text("◇", color = Color(0xFF55585C), fontSize = 20.sp, modifier = Modifier.padding(top = 6.dp))
                    Text("∿", color = Color(0xFF55585C), fontSize = 20.sp)
                }
                Column(Modifier.weight(1f).fillMaxHeight().padding(end = 8.dp, top = 6.dp)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0B2342))
                            .clickable { onActiveChange(null); mode = 1 }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("+", color = Color(0xFF4DA3FF), fontSize = 20.sp)
                        Text("  Add effect", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("›", color = Color(0xFF4DA3FF), fontSize = 20.sp)
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(applied, key = { it.id }) { inst ->
                            AppliedRow(
                                inst,
                                onOpen = { customId = inst.id; onActiveChange(inst.id); mode = 2 },
                                onToggle = { onEdit(inst.id) { it.copy(enabled = !it.enabled) } },
                                onMove = { delta -> onMove(inst.id, delta) },
                            )
                        }
                        if (applied.isEmpty()) {
                            item {
                                Text(
                                    "No effects on this layer yet. Tap Add effect.",
                                    color = EditorPalette.TickMajor, fontSize = 12.sp, modifier = Modifier.padding(12.dp),
                                )
                            }
                        } else if (applied.size > 1) {
                            item {
                                TextButton(onClick = onClear) { Text("Clear all", fontSize = 12.sp, color = EditorPalette.Marker) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One applied effect: name, on/off eye, and a handle to drag it up or down in the stack. */
@Composable
private fun AppliedRow(inst: EffectInstance, onOpen: () -> Unit, onToggle: () -> Unit, onMove: (Int) -> Unit) {
    val def = EffectCatalog.find(inst.effectId)
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
    val move by rememberUpdatedState(onMove)
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF303236))
            .clickable(onClick = onOpen)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Color(0xFF4DA3FF), modifier = Modifier.size(18.dp))
        Text(
            "  ${def?.name ?: "Missing effect"}",
            color = if (inst.enabled) Color.White else EditorPalette.TickMajor,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onToggle, modifier = Modifier.size(40.dp)) {
            Icon(
                if (inst.enabled) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                contentDescription = "Show / hide",
                tint = if (inst.enabled) Color.White else EditorPalette.TickMajor,
            )
        }
        Box(
            Modifier
                .size(width = 44.dp, height = 46.dp)
                .pointerInput(inst.id) {
                    var acc = 0f
                    detectVerticalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { acc = 0f }) { change, dy ->
                        change.consume()
                        acc += dy
                        if (acc > stepPx) { move(1); acc = 0f } else if (acc < -stepPx) { move(-1); acc = 0f }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("≡", color = EditorPalette.TickMajor, fontSize = 20.sp)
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
