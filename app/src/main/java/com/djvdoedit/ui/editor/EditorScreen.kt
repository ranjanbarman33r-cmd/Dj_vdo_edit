package com.djvdoedit.ui.editor

import android.view.TextureView
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Timeline
import com.djvdoedit.render.cache.PreviewQuality
import com.djvdoedit.render.cache.RenderCache
import com.djvdoedit.render.preview.LayerPreviewEngine
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import com.djvdoedit.ui.theme.EditorPalette

private val SpeedOptions = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f)

@Composable
fun EditorScreen(
    vm: EditorViewModel,
    thumbnails: ThumbnailLoader,
    pickedClipsJson: String?,
    onPickedClipsConsumed: () -> Unit,
    onBack: () -> Unit,
    onAddClips: () -> Unit,
    onExport: () -> Unit,
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()

    // The preview engine owns one player per active layer; it is created and released with this screen.
    val scope = rememberCoroutineScope()
    val cache = remember { RenderCache(context.applicationContext, scope) }
    val engine = remember { LayerPreviewEngine(context, cache) }
    DisposableEffect(engine) {
        onDispose {
            engine.release()
            cache.release()
        }
    }
    val prefs = remember { context.getSharedPreferences("editor_prefs", android.content.Context.MODE_PRIVATE) }
    var quality by remember { mutableStateOf(PreviewQuality.fromName(prefs.getString("preview_quality", null))) }
    var qualityOpen by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { engine.pause() }
    val zoom = remember { TimelineZoom() }

    val project = state.project
    val layers = project?.timeline?.layers ?: emptyList()
    val selected = layers.firstOrNull { it.id == state.selectedLayerId }

    // Every change to the layers (including each step of a drag) goes straight to the preview.
    // The cache must know the new layers before the engine looks for ready chunks.
    val canvas = project?.canvas
    LaunchedEffect(layers, canvas, quality) {
        if (canvas != null) cache.update(Timeline(layers), canvas, quality)
        engine.setLayers(layers)
    }

    LaunchedEffect(pickedClipsJson) {
        if (pickedClipsJson != null) {
            vm.addClipsFromJson(pickedClipsJson, engine.positionMs)
            onPickedClipsConsumed()
        }
    }

    val actions = remember(vm, engine, cache) {
        TimelineActions(
            onSelect = vm::select,
            onToggleVisible = vm::toggleVisible,
            onScrubStart = engine::beginScrub,
            onScrubEnd = engine::endScrub,
            // While a layer is being dragged the preview uses fast keyframe seeks, then one exact seek on release.
            onBeginGesture = {
                engine.beginScrub()
                cache.pauseRendering()
                vm.beginGesture()
            },
            onMove = vm::liveMove,
            onTrimStart = vm::liveTrimStart,
            onTrimEnd = vm::liveTrimEnd,
            onReorder = vm::liveReorder,
            onEndGesture = {
                vm.endGesture()
                engine.endScrub()
                cache.resumeRendering()
            },
        )
    }

    var fullscreen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.selectedLayerId) { speedOpen = false }

    val timelineHeight = (LocalConfiguration.current.screenHeightDp * 0.34f).coerceIn(190f, 300f).dp

    Column(
        Modifier
            .fillMaxSize()
            .background(EditorPalette.Bar)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = EditorPalette.Accent)
            }
            project == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Project not found", color = EditorPalette.Icon)
            }
            else -> {
                if (!fullscreen) {
                    EditorTopBar(
                        name = project.name,
                        onRename = vm::rename,
                        qualityLabel = if (quality == PreviewQuality.AUTO) "Auto" else "${quality.shortSide}p",
                        onQuality = { qualityOpen = true },
                        onExit = onBack,
                        onSettings = { settingsOpen = true },
                        onExport = { vm.flushSave(onExport) },
                    )
                }

                PreviewArea(layers, project.canvas, engine, Modifier.weight(1f))

                ControlsRow(
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    isPlaying = engine.isPlaying,
                    hasSelection = selected != null,
                    fullscreen = fullscreen,
                    onUndo = vm::undo,
                    onRedo = vm::redo,
                    onToStart = { engine.seekTo(0L) },
                    onPlayPause = { if (engine.isPlaying) engine.pause() else engine.play() },
                    onToEnd = { engine.seekTo(project.timeline.durationMs) },
                    onDuplicate = vm::duplicateSelected,
                    onToggleFullscreen = { fullscreen = !fullscreen },
                )

                if (!fullscreen) {
                    LayerTimeline(
                        layers = layers,
                        selectedId = state.selectedLayerId,
                        markers = project.markers,
                        engine = engine,
                        zoom = zoom,
                        cache = cache,
                        thumbnails = thumbnails,
                        actions = actions,
                        onAdd = onAddClips,
                        modifier = Modifier.fillMaxWidth().height(timelineHeight),
                    )
                    LayerToolbar(
                        selected = selected,
                        speedOpen = speedOpen,
                        onToggleSpeed = { speedOpen = !speedOpen },
                        onSpeed = vm::setSpeedSelected,
                        onSplit = { vm.splitSelectedAt(engine.positionMs) },
                        onDelete = vm::deleteSelected,
                        onMarker = { vm.toggleMarker(engine.positionMs, (14_000f / zoom.dpPerSecond).toLong()) },
                    )
                }

                if (qualityOpen) {
                    QualityDialog(
                        current = quality,
                        effectiveSide = cache.effectiveShortSide,
                        error = cache.lastError,
                        onPick = {
                            quality = it
                            prefs.edit().putString("preview_quality", it.name).apply()
                            qualityOpen = false
                        },
                        onClear = cache::clear,
                        onDismiss = { qualityOpen = false },
                    )
                }

                if (settingsOpen) {
                    CanvasDialog(
                        current = project.canvas,
                        onPick = vm::setCanvas,
                        onDismiss = { settingsOpen = false },
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------- top bar

@Composable
private fun EditorTopBar(
    name: String,
    onRename: (String) -> Unit,
    qualityLabel: String,
    onQuality: () -> Unit,
    onExit: () -> Unit,
    onSettings: () -> Unit,
    onExport: () -> Unit,
) {
    var text by remember { mutableStateOf(name) }
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onExit) {
            Icon(
                Icons.AutoMirrored.Filled.ExitToApp,
                contentDescription = "Back to projects",
                tint = EditorPalette.Icon,
                modifier = Modifier.rotate(180f),
            )
        }
        BasicTextField(
            value = text,
            onValueChange = {
                text = it
                onRename(it)
            },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
            cursorBrush = SolidColor(EditorPalette.Accent),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            decorationBox = { inner ->
                Column {
                    Box(Modifier.padding(vertical = 7.dp)) { inner() }
                    HorizontalDivider(color = EditorPalette.TickMinor)
                }
            },
        )
        TextButton(onClick = onQuality) {
            Text(qualityLabel, color = EditorPalette.Accent, fontSize = 13.sp)
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Filled.Settings, contentDescription = "Project settings", tint = EditorPalette.Icon)
        }
        IconButton(onClick = onExport) {
            Icon(Icons.Filled.OpenInNew, contentDescription = "Export", tint = EditorPalette.Icon)
        }
    }
}

// --------------------------------------------------------------------------------------- preview

/** The canvas (project aspect ratio) with one video surface per live layer, stacked bottom -> top. */
@Composable
private fun PreviewArea(layers: List<Layer>, canvas: CanvasAspect, engine: LayerPreviewEngine, modifier: Modifier) {
    Box(
        modifier.fillMaxWidth().background(EditorPalette.PreviewBg),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .aspectRatio(canvas.ratio)
                .clipToBounds()
                .background(Color.Black),
        ) {
            if (engine.cachedMode) {
                // Pre-rendered chunks: one surface, already composited, effects and speed baked in.
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { engine.attachCachedView(it) } },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { engine.detachCachedView(it) },
                )
            } else {
                for (layer in layers) {
                    if (layer.visible && layer.id in engine.slotIds) {
                        key(layer.id) { LayerSurface(layer, engine) }
                    }
                }
            }
        }
        if (layers.isEmpty()) {
            Text("Tap + to add a video layer", color = EditorPalette.TickMajor)
        }
        if (engine.waitingForRender) {
            Column(
                Modifier
                    .background(Color(0xB3000000), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    color = EditorPalette.Accent,
                    modifier = Modifier.size(26.dp),
                    strokeWidth = 3.dp,
                )
                Text("Rendering preview…", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun LayerSurface(layer: Layer, engine: LayerPreviewEngine) {
    // Recomposes only when the layer enters/leaves its time range, not on every playhead tick.
    val active by remember(layer.startMs, layer.endMs) {
        derivedStateOf { layer.isActiveAt(engine.positionMs) }
    }
    val aspect = engine.aspects[layer.id]
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply { isOpaque = false }.also { engine.attachView(layer.id, it) }
            },
            // Pre-warmed (not yet started) layers stay attached but practically invisible; a fully hidden
            // TextureView would stop consuming frames and stall its decoder.
            modifier = (if (aspect != null && aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize())
                .alpha(if (active) 1f else 0.01f),
            onRelease = { engine.detachView(layer.id, it) },
        )
    }
}

// ------------------------------------------------------------------------------------- controls

@Composable
private fun ControlsRow(
    canUndo: Boolean,
    canRedo: Boolean,
    isPlaying: Boolean,
    hasSelection: Boolean,
    fullscreen: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToStart: () -> Unit,
    onPlayPause: () -> Unit,
    onToEnd: () -> Unit,
    onDuplicate: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).background(EditorPalette.Bar),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlIcon(Icons.AutoMirrored.Filled.Undo, "Undo", canUndo, onUndo)
        ControlIcon(Icons.AutoMirrored.Filled.Redo, "Redo", canRedo, onRedo)
        ControlIcon(Icons.Filled.SkipPrevious, "Go to start", true, onToStart)
        ControlIcon(
            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            if (isPlaying) "Pause" else "Play",
            true,
            onPlayPause,
            size = 32.dp,
        )
        ControlIcon(Icons.Filled.SkipNext, "Go to end", true, onToEnd)
        ControlIcon(Icons.Filled.ContentCopy, "Duplicate layer", hasSelection, onDuplicate)
        ControlIcon(
            if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
            "Toggle full preview",
            true,
            onToggleFullscreen,
        )
    }
}

@Composable
private fun ControlIcon(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 26.dp,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) EditorPalette.Icon else EditorPalette.IconDisabled,
            modifier = Modifier.size(size),
        )
    }
}

// --------------------------------------------------------------------------------------- toolbar

@Composable
private fun LayerToolbar(
    selected: Layer?,
    speedOpen: Boolean,
    onToggleSpeed: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onMarker: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(EditorPalette.Bar)) {
        if (speedOpen && selected != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Speed", color = EditorPalette.Icon, fontSize = 12.sp)
                SpeedOptions.forEach { option ->
                    FilterChip(
                        selected = selected.clip.speed == option,
                        onClick = { onSpeed(option) },
                        label = { Text(formatSpeed(option)) },
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(52.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(Icons.Filled.Flag, "Marker", true, onMarker)
            ToolButton(Icons.Filled.ContentCut, "Split", selected != null, onSplit)
            ToolButton(Icons.Filled.Speed, "Speed", selected != null, onToggleSpeed)
            ToolButton(Icons.Filled.Delete, "Delete", selected != null, onDelete)
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val tint = if (enabled) EditorPalette.Icon else EditorPalette.IconDisabled
    Column(
        Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, color = tint, fontSize = 10.sp)
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"

// ---------------------------------------------------------------------------------------- dialogs

@Composable
private fun QualityDialog(
    current: PreviewQuality,
    effectiveSide: Int,
    error: String?,
    onPick: (PreviewQuality) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Preview quality") },
        text = {
            Column {
                PreviewQuality.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(option) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == current, onClick = null)
                        val label = if (option == PreviewQuality.AUTO) "Auto (now ${effectiveSide}p)" else option.label
                        Text(label, modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    "Lower quality renders faster and plays smoother. Changing it re-renders the preview " +
                        "(the line under each layer turns grey, then green). Export quality is not affected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (error != null) {
                    Text(
                        "Last render error: $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = onClear) { Text("Clear cache") } },
    )
}

@Composable
private fun CanvasDialog(current: CanvasAspect, onPick: (CanvasAspect) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Canvas shape") },
        text = {
            Column {
                CanvasAspect.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(option) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == current, onClick = null)
                        Text(option.label, modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    "The preview and the exported video use this frame shape.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
