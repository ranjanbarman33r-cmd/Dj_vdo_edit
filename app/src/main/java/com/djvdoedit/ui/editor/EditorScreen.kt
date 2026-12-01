package com.djvdoedit.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.render.preview.PreviewController
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import com.djvdoedit.ui.common.formatTime
import kotlinx.coroutines.flow.conflate
import kotlin.math.roundToInt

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

    // Preview player: created once per screen and always released with the screen (no leaks).
    val controller = remember { PreviewController(context) }
    DisposableEffect(controller) { onDispose { controller.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.pause() }
    val isPlaying by controller.isPlaying.collectAsStateWithLifecycle()

    LaunchedEffect(pickedClipsJson) {
        if (pickedClipsJson != null) {
            vm.addClipsFromJson(pickedClipsJson)
            onPickedClipsConsumed()
        }
    }

    val clips: List<Clip> = state.project?.timeline?.clips ?: emptyList()
    val totalMs = clips.sumOf { it.durationMs }
    LaunchedEffect(clips) { controller.setClips(clips) }

    // ---- playhead <-> scroll synchronisation -------------------------------------------------
    val pxPerSecond = with(LocalDensity.current) { TIMELINE_DP_PER_SECOND.dp.toPx() }
    val scroll = rememberTimelineScrollState()
    var positionMs by remember { mutableLongStateOf(0L) }
    var programmaticTarget by remember { mutableIntStateOf(-1) }

    // Finger down on the timeline: pause and switch to fast keyframe seeking.
    LaunchedEffect(scroll, controller) {
        scroll.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    controller.pause()
                    controller.beginScrub()
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> controller.endScrub()
                else -> Unit
            }
        }
    }
    // Any scroll change that we did not cause ourselves is the user scrubbing: seek the preview.
    LaunchedEffect(scroll, controller, pxPerSecond) {
        snapshotFlow { scroll.value }.conflate().collect { value ->
            if (value != programmaticTarget) {
                val ms = (value / pxPerSecond * 1000f).toLong()
                positionMs = ms
                controller.seekToTimeline(ms)
            }
        }
    }
    // Keep the scroll position inside the content after deletions/trims shorten the timeline.
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.maxValue }.collect { max ->
            if (max != Int.MAX_VALUE && scroll.value > max) scroll.scrollTo(max)
        }
    }
    // During playback, move the timeline once per frame to follow the player.
    LaunchedEffect(isPlaying, pxPerSecond) {
        if (!isPlaying) return@LaunchedEffect
        try {
            while (true) {
                androidx.compose.runtime.withFrameNanos { }
                val pos = controller.timelinePositionMs()
                positionMs = pos
                val target = (pos / 1000f * pxPerSecond).roundToInt().coerceIn(0, scroll.maxValue)
                programmaticTarget = target
                scroll.scrollTo(target)
            }
        } finally {
            programmaticTarget = -1
        }
    }

    val selectedClip = clips.firstOrNull { it.id == state.selectedClipId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.project?.name ?: "Editor", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = vm::undo, enabled = state.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = vm::redo, enabled = state.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                    }
                    Button(
                        onClick = { vm.flushSave(onExport) },
                        enabled = clips.isNotEmpty(),
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text("Export") }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.notFound -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Project not found")
            }
            else -> Column(Modifier.fillMaxSize().padding(padding)) {
                // --- preview -----------------------------------------------------------------
                Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = controller.player
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setShutterBackgroundColor(android.graphics.Color.BLACK)
                            }
                        },
                        onRelease = { it.player = null },
                    )
                    if (clips.isEmpty()) {
                        Text("Add a video clip to begin", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // --- transport + edit tools --------------------------------------------------
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledIconButton(onClick = { if (isPlaying) controller.pause() else controller.play() }, enabled = clips.isNotEmpty()) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                        )
                    }
                    TimeLabel(positionProvider = { positionMs }, totalMs = totalMs, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.splitAt(positionMs) }, enabled = clips.isNotEmpty()) {
                        Icon(Icons.Filled.ContentCut, contentDescription = "Split at playhead")
                    }
                    IconButton(onClick = vm::deleteSelected, enabled = selectedClip != null) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete selected clip")
                    }
                    IconButton(onClick = onAddClips) {
                        Icon(Icons.Filled.Add, contentDescription = "Add clips")
                    }
                }

                // --- timeline ----------------------------------------------------------------
                TimelineView(
                    clips = clips,
                    selectedClipId = state.selectedClipId,
                    scrollState = scroll,
                    thumbnails = thumbnails,
                    onSelectClip = vm::select,
                    modifier = Modifier.fillMaxWidth().height(84.dp),
                )

                // --- trim panel for the selected clip ----------------------------------------
                if (selectedClip != null) {
                    TrimPanel(clip = selectedClip, onTrimFinished = vm::trimSelected)
                    SpeedPanel(clip = selectedClip, onSpeed = vm::setSpeedSelected)
                } else {
                    Text(
                        "Tap a clip to select it, then trim or delete. Drag the timeline to scrub; “✂” splits at the playhead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

/** Only this small composable recomposes as the playhead moves (the position is read inside it). */
@Composable
private fun TimeLabel(positionProvider: () -> Long, totalMs: Long, modifier: Modifier = Modifier) {
    Text(
        "${formatTime(positionProvider())} / ${formatTime(totalMs)}",
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier,
    )
}

private val SpeedOptions = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f)

private fun formatSpeed(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"

@Composable
private fun SpeedPanel(clip: Clip, onSpeed: (Float) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Speed", style = MaterialTheme.typography.labelMedium)
        SpeedOptions.forEach { option ->
            FilterChip(
                selected = clip.speed == option,
                onClick = { onSpeed(option) },
                label = { Text(formatSpeed(option)) },
            )
        }
    }
}

@Composable
private fun TrimPanel(clip: Clip, onTrimFinished: (Long, Long) -> Unit) {
    // Dragging only updates this local state; the timeline/player are rebuilt once, when the finger lifts.
    var range by remember(clip.id, clip.trimStartMs, clip.trimEndMs) {
        mutableStateOf(clip.trimStartMs.toFloat()..clip.trimEndMs.toFloat())
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            "Trim “${clip.name}”: ${formatTime(range.start.toLong())} – ${formatTime(range.endInclusive.toLong())}",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
        RangeSlider(
            value = range,
            onValueChange = { range = it },
            valueRange = 0f..clip.sourceDurationMs.toFloat(),
            onValueChangeFinished = { onTrimFinished(range.start.toLong(), range.endInclusive.toLong()) },
        )
    }
}
