package com.djvdoedit.ui.editor

import android.content.Intent
import android.graphics.Bitmap
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import com.djvdoedit.render.effects.EffectStillRenderer
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.domain.model.Layer
import com.djvdoedit.domain.model.Timeline
import com.djvdoedit.render.cache.PreviewQuality
import com.djvdoedit.render.cache.ChunkState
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

    // The preview engine owns the players; the cache renders smooth preview chunks in the background.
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
    val audio = project?.timeline?.audio ?: emptyList()
    val selectedAudio = audio.firstOrNull { it.id == state.selectedAudioId }

    // The cache must know the new layers before the engine looks for ready chunks.
    val canvas = project?.canvas
    LaunchedEffect(layers, canvas, quality) {
        if (canvas != null) cache.update(Timeline(layers), canvas, quality)
        engine.setLayers(layers)
    }

    LaunchedEffect(audio) { engine.setAudio(audio) }

    // A chunk that finishes rendering while paused is shown right away (no need to scroll the playhead).
    LaunchedEffect(cache.version) { engine.refresh() }

    // Background audio comes from the system file picker (audio files, or the sound of a video).
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            vm.addAudio(uri.toString(), engine.positionMs)
        }
    }
    fun pickAudio() = audioPicker.launch(arrayOf("audio/*", "video/*"))

    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.consumeMessage()
        }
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
            onSelectAudio = vm::selectAudio,
            onMoveAudio = vm::liveMoveAudio,
            onTrimAudioStart = vm::liveTrimAudioStart,
            onTrimAudioEnd = vm::liveTrimAudioEnd,
        )
    }

    var fullscreen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    // 0 = none, 1 = volume panel, 2 = fade panel (for the selected audio clip)
    var audioPanel by remember { mutableStateOf(0) }
    // Effect browser for the selected layer, and which applied effect is being tuned/replaced.
    var effectsOpen by remember { mutableStateOf(false) }
    var activeEffectId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.selectedLayerId, state.selectedAudioId) {
        speedOpen = false
        audioPanel = 0
    }
    LaunchedEffect(state.selectedLayerId) {
        activeEffectId = null
        if (state.selectedLayerId == null) effectsOpen = false
    }

    fun soon(feature: String) {
        Toast.makeText(context, "$feature is coming soon", Toast.LENGTH_SHORT).show()
    }

    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val effectsVisible = effectsOpen && selected != null
    // The effect browser needs room, so the timeline shrinks while it is open.
    val timelineHeight = if (effectsVisible) 112.dp else (screenHeightDp * 0.30f).coerceIn(170f, 280f).dp
    val animatedTimelineHeight by androidx.compose.animation.core.animateDpAsState(
        timelineHeight,
        animationSpec = androidx.compose.animation.core.tween(180),
        label = "timelineHeight",
    )
    // Source time of the frame the effect thumbnails use: where the playhead is when the store opens or playback stops.
    val effectFrameMs = remember(effectsVisible, selected?.id, engine.isPlaying) {
        selected?.let { l ->
            l.sourcePositionAt(engine.positionMs.coerceIn(l.startMs, (l.endMs - 1).coerceAtLeast(l.startMs)))
        } ?: 0L
    }
    // Effect screen: real players only, no rendering. The paused frame is grabbed and the effects are applied to it on the GPU.
    LaunchedEffect(effectsVisible) {
        engine.holdLive(effectsVisible)
        cache.setHeld(effectsVisible)
    }
    val stillRenderer = remember { EffectStillRenderer(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { stillRenderer.release() } }
    var rawFrame by remember { mutableStateOf<Bitmap?>(null) }
    var still by remember { mutableStateOf<ImageBitmap?>(null) }
    val pausedPos by remember { derivedStateOf { if (engine.isPlaying) -1L else engine.positionMs } }
    val stillLayer = selected
    val chunkState = cache.state(cache.chunkAt(engine.positionMs))
    val stillWanted = stillLayer != null && stillLayer.effects.isNotEmpty() && pausedPos >= 0L &&
        stillLayer.isActiveAt(pausedPos) &&
        (effectsVisible || (chunkState != ChunkState.READY && chunkState != ChunkState.LIVE))
    val stillLayerId = stillLayer?.id
    LaunchedEffect(stillWanted, stillLayerId, pausedPos, effectsVisible) {
        if (!stillWanted || stillLayerId == null) {
            rawFrame = null
            still = null
            return@LaunchedEffect
        }
        still = null
        delay(160)
        var tries = 0
        while (!engine.layerReady(stillLayerId) && tries < 30) {
            delay(50)
            tries++
        }
        rawFrame = engine.captureLayerFrame(stillLayerId, 720)
    }
    LaunchedEffect(rawFrame, stillLayer?.effects, pausedPos) {
        val frame = rawFrame
        val l = stillLayer
        if (frame == null || l == null || !stillWanted) return@LaunchedEffect
        still = stillRenderer.render(frame, EffectStillRenderer.stepsFor(l, pausedPos))?.asImageBitmap()
    }
    val effectsHeight = (screenHeightDp * 0.40f).coerceIn(280f, 440f).dp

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
                        qualityLabel = if (quality == PreviewQuality.AUTO) "Auto" else "${quality.shortSide}p",
                        onQuality = { qualityOpen = true },
                        onClose = onBack,
                        onExport = { vm.flushSave(onExport) },
                    )
                }

                PreviewArea(layers, project.canvas, engine, if (stillWanted) stillLayerId else null, still, Modifier.weight(1f))

                ControlsRow(
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    isPlaying = engine.isPlaying,
                    fullscreen = fullscreen,
                    onUndo = vm::undo,
                    onRedo = vm::redo,
                    onPlayPause = { if (engine.isPlaying) engine.pause() else engine.play() },
                    onToggleFullscreen = { fullscreen = !fullscreen },
                )

                if (!fullscreen) {
                    LayerTimeline(
                        layers = layers,
                        selectedId = state.selectedLayerId,
                        audio = audio,
                        selectedAudioId = state.selectedAudioId,
                        markers = project.markers,
                        engine = engine,
                        zoom = zoom,
                        cache = cache,
                        thumbnails = thumbnails,
                        actions = actions,
                        allMuted = layers.isNotEmpty() && layers.all { it.clip.muted },
                        onToggleMuteAll = vm::toggleMuteAll,
                        onSoon = ::soon,
                        onAddAudio = ::pickAudio,
                        onAdd = onAddClips,
                        modifier = Modifier.fillMaxWidth().height(animatedTimelineHeight),
                    )
                    if (speedOpen && selected != null && !effectsVisible) {
                        SpeedRow(selected.clip.speed, vm::setSpeedSelected)
                    }
                    if (effectsVisible && selected != null) {
                        EffectsPanel(
                            layers = layers,
                            layer = selected,
                            frameMs = effectFrameMs,
                            rendering = false,
                            activeId = activeEffectId,
                            onActiveChange = { activeEffectId = it },
                            onSelectLayer = { id ->
                                vm.select(id)
                                // Bring the playhead onto the layer so its effects are visible in the preview.
                                layers.firstOrNull { it.id == id }?.let { l ->
                                    if (!l.isActiveAt(engine.positionMs)) engine.seekTo(l.startMs)
                                }
                            },
                            onApply = { effectId ->
                                val current = selected.effects.firstOrNull { it.id == activeEffectId }
                                if (current != null) vm.replaceEffectOfSelected(current.id, effectId)
                                else activeEffectId = vm.addEffectToSelected(effectId)
                            },
                            onRemove = vm::removeEffectFromSelected,
                            onClear = vm::clearEffectsOfSelected,
                            onMove = vm::moveEffectOfSelected,
                            onDuplicate = vm::duplicateEffectOfSelected,
                            // Dragging a control changes the chunk hashes every tick: hold rendering until release.
                            onEditBegin = actions.onBeginGesture,
                            onEdit = vm::editEffect,
                            onEditEnd = actions.onEndGesture,
                            playheadMs = { engine.positionMs },
                            onSeek = { engine.seekTo(it) },
                            onClose = { effectsOpen = false },
                            modifier = Modifier.height(effectsHeight),
                        )
                    } else if (selectedAudio != null) {
                        when (audioPanel) {
                            1 -> AudioVolumeRow(selectedAudio, vm)
                            2 -> AudioFadeRow(selectedAudio, vm)
                        }
                        AudioToolbar(
                            panel = audioPanel,
                            onBack = { vm.selectAudio(null) },
                            onVolume = { audioPanel = if (audioPanel == 1) 0 else 1 },
                            onFade = { audioPanel = if (audioPanel == 2) 0 else 2 },
                            onSplit = { vm.splitSelectedAudioAt(engine.positionMs) },
                            onDelete = vm::deleteSelectedAudio,
                        )
                    } else if (selected == null) {
                        RootToolbar(
                            onEdit = {
                                val target = layers.lastOrNull { it.isActiveAt(engine.positionMs) } ?: layers.lastOrNull()
                                if (target != null) vm.select(target.id)
                                else Toast.makeText(context, "Add a video first", Toast.LENGTH_SHORT).show()
                            },
                            onAudio = ::pickAudio,
                            onText = { soon("Text") },
                            onEffects = {
                                val target = layers.lastOrNull { it.isActiveAt(engine.positionMs) } ?: layers.lastOrNull()
                                if (target != null) {
                                    vm.select(target.id)
                                    effectsOpen = true
                                } else {
                                    Toast.makeText(context, "Add a video first", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onOverlay = onAddClips,
                            onCaptions = { soon("Captions") },
                            onFilters = { soon("Filters") },
                            onFormat = { settingsOpen = true },
                            onMarker = { vm.toggleMarker(engine.positionMs, (14_000f / zoom.dpPerSecond).toLong()) },
                        )
                    } else if (!effectsVisible) {
                        ClipToolbar(
                            layer = selected,
                            speedOpen = speedOpen,
                            onBack = { vm.select(null) },
                            onSplit = { vm.splitSelectedAt(engine.positionMs) },
                            onSpeed = { speedOpen = !speedOpen },
                            onEffects = { effectsOpen = true },
                            onMute = vm::toggleMuteSelected,
                            onCopy = vm::duplicateSelected,
                            onVisible = { vm.toggleVisible(selected.id) },
                            onDelete = vm::deleteSelected,
                        )
                    }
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
                    ProjectDialog(
                        name = project.name,
                        current = project.canvas,
                        onRename = vm::rename,
                        onPick = vm::setCanvas,
                        onPickOriginal = {
                            val source = selected ?: layers.firstOrNull()
                            if (source != null) vm.setCanvasToVideo(source.clip.uri)
                        },
                        sourceLabel = if (selected != null) "Match selected video" else "Match first video",
                        onDismiss = { settingsOpen = false },
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------- top bar

@Composable
private fun EditorTopBar(qualityLabel: String, onQuality: () -> Unit, onClose: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
        }
        Box(Modifier.weight(1f))
        Row(
            Modifier
                .height(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(EditorPalette.Pill)
                .clickable(onClick = onQuality)
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Preview $qualityLabel", color = Color.White, fontSize = 14.sp)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Color.White)
        }
        Box(
            Modifier
                .padding(start = 10.dp, end = 8.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFFB9E3FF), Color(0xFFEFE6FF))))
                .clickable(onClick = onExport)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Export", color = Color(0xFF101014), fontSize = 14.sp)
        }
    }
}

// --------------------------------------------------------------------------------------- preview

/** The canvas (project aspect ratio) with one video surface per live layer, stacked bottom -> top. */
@Composable
private fun PreviewArea(
    layers: List<Layer>,
    canvas: CanvasAspect,
    engine: LayerPreviewEngine,
    overlayLayerId: String?,
    overlay: ImageBitmap?,
    modifier: Modifier,
) {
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
            // Live surfaces stay composed while they still hold the picture (hand-off in progress).
            for (layer in layers) {
                if (layer.visible && layer.id in engine.slotIds) {
                    key(layer.id) { LayerSurface(layer, engine, if (layer.id == overlayLayerId) overlay else null) }
                }
            }
            if (engine.cachedMode || engine.cachedShown) {
                // Pre-rendered chunks: one surface, already composited, effects and speed baked in. It sits on
                // top and fades in only once it has a frame; a hidden TextureView must still get frames.
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { engine.attachCachedView(it) } },
                    modifier = Modifier.fillMaxSize().alpha(if (engine.cachedShown) 1f else 0.01f),
                    onRelease = { engine.detachCachedView(it) },
                )
            }
        }
        if (layers.isEmpty()) {
            Text("Tap + to add a video", color = EditorPalette.TickMajor)
        }
        if (engine.waitingForRender) {
            Column(
                Modifier
                    .background(Color(0xB3000000), RoundedCornerShape(12.dp))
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
private fun LayerSurface(layer: Layer, engine: LayerPreviewEngine, overlay: ImageBitmap?) {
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
                .alpha(if (active && aspect != null) 1f else 0.01f),
            onRelease = { engine.detachView(layer.id, it) },
        )
        if (overlay != null && aspect != null && aspect > 0f) {
            Image(
                bitmap = overlay,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.aspectRatio(aspect),
            )
        }
    }
}

// ------------------------------------------------------------------------------------- controls

/** Full-screen toggle on the left, big play button in the middle, undo / redo on the right. */
@Composable
private fun ControlsRow(
    canUndo: Boolean,
    canRedo: Boolean,
    isPlaying: Boolean,
    fullscreen: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPlayPause: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(54.dp).background(EditorPalette.Bar)) {
        IconButton(onClick = onToggleFullscreen, modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp)) {
            Icon(
                if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                contentDescription = "Full preview",
                tint = EditorPalette.Icon,
                modifier = Modifier.size(24.dp),
            )
        }
        IconButton(onClick = onPlayPause, modifier = Modifier.align(Alignment.Center).size(54.dp)) {
            Icon(
                if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = Color.White,
                modifier = Modifier.size(34.dp),
            )
        }
        Row(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) {
            IconButton(onClick = onUndo, enabled = canUndo) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                    tint = if (canUndo) EditorPalette.Icon else EditorPalette.IconDisabled,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(onClick = onRedo, enabled = canRedo) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    tint = if (canRedo) EditorPalette.Icon else EditorPalette.IconDisabled,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

// --------------------------------------------------------------------------------------- toolbars

private val ToolbarHeight = 62.dp

@Composable
private fun ToolbarFrame(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(EditorPalette.Bar)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(EditorPalette.Divider))
        content()
    }
}

/** Bottom menu when nothing is selected. */
@Composable
private fun RootToolbar(
    onEdit: () -> Unit,
    onAudio: () -> Unit,
    onText: () -> Unit,
    onEffects: () -> Unit,
    onOverlay: () -> Unit,
    onCaptions: () -> Unit,
    onFilters: () -> Unit,
    onFormat: () -> Unit,
    onMarker: () -> Unit,
) {
    ToolbarFrame {
        Row(
            Modifier.fillMaxWidth().height(ToolbarHeight).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolItem(Icons.Filled.ContentCut, "Edit", true, onEdit)
            ToolItem(Icons.Filled.MusicNote, "Audio", true, onAudio)
            ToolItem(Icons.Filled.TextFields, "Text", true, onText)
            ToolItem(Icons.Filled.AutoAwesome, "Effects", true, onEffects)
            ToolItem(Icons.Filled.Layers, "Overlay", true, onOverlay)
            ToolItem(Icons.Filled.ClosedCaption, "Captions", true, onCaptions)
            ToolItem(Icons.Filled.FilterVintage, "Filters", true, onFilters)
            ToolItem(Icons.Filled.AspectRatio, "Format", true, onFormat)
            ToolItem(Icons.Filled.Flag, "Marker", true, onMarker)
        }
    }
}

/** Bottom menu when a clip is selected. */
@Composable
private fun ClipToolbar(
    layer: Layer,
    speedOpen: Boolean,
    onBack: () -> Unit,
    onSplit: () -> Unit,
    onSpeed: () -> Unit,
    onEffects: () -> Unit,
    onMute: () -> Unit,
    onCopy: () -> Unit,
    onVisible: () -> Unit,
    onDelete: () -> Unit,
) {
    ToolbarFrame {
        Row(Modifier.fillMaxWidth().height(ToolbarHeight), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.width(52.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = EditorPalette.Icon)
            }
            Box(Modifier.width(1.dp).height(30.dp).background(EditorPalette.Divider))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                ToolItem(Icons.Filled.ContentCut, "Split", true, onSplit)
                ToolItem(Icons.Filled.Speed, "Speed", true, onSpeed, highlighted = speedOpen)
                ToolItem(
                    Icons.Filled.AutoAwesome,
                    if (layer.effects.isEmpty()) "Effects" else "Effects ·${layer.effects.size}",
                    true,
                    onEffects,
                    highlighted = layer.effects.isNotEmpty(),
                )
                ToolItem(
                    if (layer.clip.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    if (layer.clip.muted) "Unmute" else "Volume",
                    true,
                    onMute,
                )
                ToolItem(Icons.Filled.ContentCopy, "Copy", true, onCopy)
                ToolItem(
                    if (layer.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    if (layer.visible) "Hide" else "Show",
                    true,
                    onVisible,
                )
                ToolItem(Icons.Filled.Delete, "Delete", true, onDelete)
            }
        }
    }
}

/** Bottom menu when a background-audio clip is selected. */
@Composable
private fun AudioToolbar(
    panel: Int,
    onBack: () -> Unit,
    onVolume: () -> Unit,
    onFade: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
) {
    ToolbarFrame {
        Row(Modifier.fillMaxWidth().height(ToolbarHeight), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.width(52.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = EditorPalette.Icon)
            }
            Box(Modifier.width(1.dp).height(30.dp).background(EditorPalette.Divider))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                ToolItem(Icons.AutoMirrored.Filled.VolumeUp, "Volume", true, onVolume, highlighted = panel == 1)
                ToolItem(Icons.Filled.GraphicEq, "Fade", true, onFade, highlighted = panel == 2)
                ToolItem(Icons.Filled.ContentCut, "Split", true, onSplit)
                ToolItem(Icons.Filled.Delete, "Delete", true, onDelete)
            }
        }
    }
}

@Composable
private fun AudioVolumeRow(clip: AudioClip, vm: EditorViewModel) {
    var dragging by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(EditorPalette.Bar).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Volume", color = EditorPalette.TickMajor, fontSize = 12.sp, modifier = Modifier.width(54.dp))
        Slider(
            value = clip.volume,
            onValueChange = {
                if (!dragging) {
                    dragging = true
                    vm.beginGesture()
                }
                vm.liveAudioVolume(clip.id, it)
            },
            onValueChangeFinished = {
                vm.endGesture()
                dragging = false
            },
            valueRange = 0f..1f,
            modifier = Modifier.weight(1f),
        )
        Text("${(clip.volume * 100).toInt()}%", color = Color.White, fontSize = 12.sp, modifier = Modifier.width(44.dp))
    }
}

@Composable
private fun AudioFadeRow(clip: AudioClip, vm: EditorViewModel) {
    var dragging by remember { mutableStateOf(false) }
    val maxFade = minOf(clip.durationMs, 5_000L).coerceAtLeast(300L).toFloat()
    fun begin() {
        if (!dragging) {
            dragging = true
            vm.beginGesture()
        }
    }
    fun finish() {
        vm.endGesture()
        dragging = false
    }
    Column(Modifier.fillMaxWidth().background(EditorPalette.Bar).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Fade in", color = EditorPalette.TickMajor, fontSize = 12.sp, modifier = Modifier.width(54.dp))
            Slider(
                value = clip.fadeInMs.toFloat().coerceAtMost(maxFade),
                onValueChange = {
                    begin()
                    vm.liveAudioFades(clip.id, it.toLong(), clip.fadeOutMs)
                },
                onValueChangeFinished = ::finish,
                valueRange = 0f..maxFade,
                modifier = Modifier.weight(1f),
            )
            Text("%.1fs".format(clip.fadeInMs / 1000f), color = Color.White, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Fade out", color = EditorPalette.TickMajor, fontSize = 12.sp, modifier = Modifier.width(54.dp))
            Slider(
                value = clip.fadeOutMs.toFloat().coerceAtMost(maxFade),
                onValueChange = {
                    begin()
                    vm.liveAudioFades(clip.id, clip.fadeInMs, it.toLong())
                },
                onValueChangeFinished = ::finish,
                valueRange = 0f..maxFade,
                modifier = Modifier.weight(1f),
            )
            Text("%.1fs".format(clip.fadeOutMs / 1000f), color = Color.White, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        }
    }
}

@Composable
private fun SpeedRow(current: Float, onSpeed: (Float) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(EditorPalette.Bar)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Speed", color = EditorPalette.TickMajor, fontSize = 12.sp)
        SpeedOptions.forEach { option ->
            FilterChip(
                selected = current == option,
                onClick = { onSpeed(option) },
                label = { Text(formatSpeed(option)) },
            )
        }
    }
}

@Composable
private fun ToolItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    width: Dp = 66.dp,
) {
    val tint = when {
        !enabled -> EditorPalette.IconDisabled
        highlighted -> Color(0xFF7FD6FF)
        else -> EditorPalette.Icon
    }
    Column(
        Modifier
            .width(width)
            .height(ToolbarHeight)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, color = tint, fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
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

/** Project name + canvas shape (the "Format" tool). */
@Composable
private fun ProjectDialog(
    name: String,
    current: CanvasAspect,
    onRename: (String) -> Unit,
    onPick: (CanvasAspect) -> Unit,
    onPickOriginal: () -> Unit,
    sourceLabel: String,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Format") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        onRename(it)
                    },
                    singleLine = true,
                    label = { Text("Project name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Canvas",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                )
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onPickOriginal).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = CanvasAspect.entries.none { it == current }, onClick = null)
                    Text(
                        if (CanvasAspect.entries.none { it == current }) "$sourceLabel (${current.label})" else sourceLabel,
                        modifier = Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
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
