package com.djvdoedit.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.djvdoedit.AppContainer
import com.djvdoedit.data.project.ProjectJson
import com.djvdoedit.domain.EditOperations
import com.djvdoedit.domain.model.AudioClip
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.render.export.ExportSpec
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Project
import com.djvdoedit.domain.model.Timeline
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

data class EditorUiState(
    val project: Project? = null,
    val selectedLayerId: String? = null,
    val selectedAudioId: String? = null,
    /** One-shot message for a toast (e.g. an audio file that could not be read). */
    val message: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val loading: Boolean = true,
    val notFound: Boolean = false,
)

class EditorViewModel(
    projectId: String,
    private val container: AppContainer,
) : ViewModel() {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<Timeline>()
    private val redoStack = ArrayDeque<Timeline>()
    private val pendingClips = mutableListOf<Pair<List<Clip>, Long>>()
    private var saveJob: Job? = null

    /** Timeline as it was when the current drag gesture began; live edits are computed from it. */
    private var gestureBase: Timeline? = null

    init {
        viewModelScope.launch {
            val project = container.projects.load(projectId)
            _state.update { it.copy(project = project, loading = false, notFound = project == null) }
            if (project != null) {
                pendingClips.toList().also { pendingClips.clear() }.forEach { (clips, at) -> addClips(clips, at) }
            }
        }
    }

    private val timeline: Timeline? get() = _state.value.project?.timeline

    fun select(layerId: String?) = _state.update { it.copy(selectedLayerId = layerId, selectedAudioId = null) }

    fun selectAudio(audioId: String?) = _state.update { it.copy(selectedAudioId = audioId, selectedLayerId = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // ----------------------------------------------------------------------------- background audio

    /** Adds the audio of [uriString] (an audio file, or a video whose sound is wanted) at [atMs]. */
    fun addAudio(uriString: String, atMs: Long) {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { readAudioInfo(uriString) }
            if (info == null) {
                _state.update { it.copy(message = "Could not read that audio file") }
                return@launch
            }
            val tl = timeline ?: return@launch
            val clip = AudioClip(uri = uriString, name = info.first, sourceDurationMs = info.second, startMs = atMs.coerceAtLeast(0L))
            commit(EditOperations.addAudio(tl, clip))
            _state.update { it.copy(selectedAudioId = clip.id, selectedLayerId = null) }
        }
    }

    private fun readAudioInfo(uriString: String): Pair<String, Long>? {
        val context = container.context
        val uri = Uri.parse(uriString)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (duration <= 0L) return null
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment ?: "Audio"
            name to duration
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun deleteSelectedAudio() {
        val tl = timeline ?: return
        val id = _state.value.selectedAudioId ?: return
        commit(EditOperations.deleteAudio(tl, id))
        _state.update { it.copy(selectedAudioId = null) }
    }

    fun splitSelectedAudioAt(timelineMs: Long) {
        val tl = timeline ?: return
        val id = _state.value.selectedAudioId ?: return
        val (newTimeline, rightId) = EditOperations.splitAudio(tl, id, timelineMs) ?: return
        commit(newTimeline)
        _state.update { it.copy(selectedAudioId = rightId) }
    }

    fun liveMoveAudio(id: String, startMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.moveAudioTo(base, id, startMs))
    }

    fun liveTrimAudioStart(id: String, edgeMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.trimAudioStartTo(base, id, edgeMs))
    }

    fun liveTrimAudioEnd(id: String, edgeMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.trimAudioEndTo(base, id, edgeMs))
    }

    /**
     * Changes any control of an effect. Inside beginGesture()/endGesture() (slider drags) it is a live edit and the
     * whole drag is one undo step; otherwise (taps) it is its own undo step.
     */
    fun editEffect(instanceId: String, change: (com.djvdoedit.domain.model.EffectInstance) -> com.djvdoedit.domain.model.EffectInstance) {
        val layerId = _state.value.selectedLayerId ?: return
        val base = gestureBase
        if (base != null) {
            applyLive(EditOperations.updateEffect(base, layerId, instanceId, change))
        } else {
            val tl = timeline ?: return
            commit(EditOperations.updateEffect(tl, layerId, instanceId, change))
        }
    }

    /** Slider drags: wrap in beginGesture()/endGesture() so a whole drag is one undo step. */
    fun liveAudioVolume(id: String, volume: Float) {
        val base = gestureBase ?: return
        applyLive(EditOperations.setAudioVolume(base, id, volume))
    }

    fun liveAudioFades(id: String, fadeInMs: Long, fadeOutMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.setAudioFades(base, id, fadeInMs, fadeOutMs))
    }

    // ------------------------------------------------------------------ discrete edits (undoable)

    fun addClipsFromJson(json: String, atMs: Long) {
        val clips = runCatching { ProjectJson.clipsFromString(json) }.getOrDefault(emptyList())
        if (clips.isEmpty()) return
        if (_state.value.project == null) pendingClips += clips to atMs else addClips(clips, atMs)
    }

    /** Gives the canvas exactly the shape of the video at [uri]. */
    fun setCanvasToVideo(uri: String) {
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) { ExportSpec.displaySize(container.context, uri) } ?: return@launch
            setCanvas(CanvasAspect.original(size.first, size.second))
        }
    }

    private fun addClips(clips: List<Clip>, atMs: Long) {
        val tl = timeline ?: return
        // The first video put on an empty timeline decides the canvas shape.
        if (tl.layers.isEmpty() && clips.isNotEmpty()) setCanvasToVideo(clips.first().uri)
        val result = EditOperations.addClips(tl, clips, atMs)
        commit(result, selected = result.layers.lastOrNull()?.id)
        // Warm the thumbnail cache for the first tiles of each new layer.
        clips.forEach { clip ->
            val times = (0 until PREFETCH_TILES).map { clip.trimStartMs + it * 700L }.filter { it < clip.trimEndMs }
            container.thumbnails.prefetch(clip.uri, times, TILE_THUMB_HEIGHT)
        }
    }

    fun splitSelectedAt(timelineMs: Long) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        val result = EditOperations.split(tl, id, timelineMs) ?: return
        commit(result.timeline, selected = result.selectedLayerId)
    }

    fun deleteSelected() {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.delete(tl, id), selected = null)
    }

    fun duplicateSelected() {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        val result = EditOperations.duplicate(tl, id) ?: return
        commit(result.timeline, selected = result.selectedLayerId)
    }

    fun setSpeedSelected(speed: Float) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.setSpeed(tl, id, speed))
    }

    // ---------------------------------------------------------------------------------------- effects

    /** Puts catalog effect [effectId] on the selected layer. Returns the new effect's id, or null when the stack is full. */
    fun addEffectToSelected(effectId: String): String? {
        val tl = timeline ?: return null
        val id = _state.value.selectedLayerId ?: return null
        val (newTimeline, instanceId) = EditOperations.addEffect(tl, id, effectId) ?: run {
            _state.update { it.copy(message = "A layer can have up to ${EditOperations.MAX_EFFECTS_PER_LAYER} effects") }
            return null
        }
        commit(newTimeline)
        return instanceId
    }

    fun removeEffectFromSelected(instanceId: String) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.removeEffect(tl, id, instanceId))
    }

    fun moveEffectOfSelected(instanceId: String, delta: Int) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.moveEffect(tl, id, instanceId, delta))
    }

    fun duplicateEffectOfSelected(instanceId: String) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.duplicateEffect(tl, id, instanceId))
    }

    fun clearEffectsOfSelected() {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.clearEffects(tl, id))
    }

    fun replaceEffectOfSelected(instanceId: String, effectId: String) {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.replaceEffect(tl, id, instanceId, effectId))
    }

    /** Slider drags: wrap in beginGesture()/endGesture() so a whole drag is one undo step. */
    fun liveEffectIntensity(layerId: String, instanceId: String, intensity: Float) {
        val base = gestureBase ?: return
        applyLive(EditOperations.setEffectIntensity(base, layerId, instanceId, intensity))
    }

    fun toggleMuteSelected() {
        val tl = timeline ?: return
        val id = _state.value.selectedLayerId ?: return
        commit(EditOperations.toggleMuted(tl, id))
    }

    fun toggleMuteAll() {
        val tl = timeline ?: return
        commit(EditOperations.toggleMuteAll(tl))
    }

    fun toggleVisible(layerId: String) {
        val tl = timeline ?: return
        commit(EditOperations.toggleVisible(tl, layerId))
    }

    // ------------------------------------------------------------- live drag gestures (one undo step)

    fun beginGesture() {
        gestureBase = timeline
    }

    /** Drag a layer in time. [startMs] is absolute (gesture start position + drag distance). */
    fun liveMove(layerId: String, startMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.moveTo(base, layerId, startMs))
    }

    fun liveTrimStart(layerId: String, edgeMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.trimStartTo(base, layerId, edgeMs))
    }

    fun liveTrimEnd(layerId: String, edgeMs: Long) {
        val base = gestureBase ?: return
        applyLive(EditOperations.trimEndTo(base, layerId, edgeMs))
    }

    /** Swap a layer's z-order step by step while its handle is dragged. Works on the current state. */
    fun liveReorder(fromIndex: Int, toIndex: Int) {
        val tl = timeline ?: return
        applyLive(EditOperations.reorder(tl, fromIndex, toIndex))
    }

    fun endGesture() {
        val base = gestureBase ?: return
        gestureBase = null
        val current = timeline ?: return
        if (current != base) {
            undoStack.addLast(base)
            if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
            redoStack.clear()
            _state.update { it.copy(canUndo = true, canRedo = false) }
        }
        scheduleSave()
    }

    private fun applyLive(newTimeline: Timeline) {
        if (newTimeline == timeline) return
        _state.update { s ->
            val project = s.project ?: return@update s
            s.copy(project = project.copy(timeline = newTimeline, updatedAt = System.currentTimeMillis()))
        }
    }

    // ----------------------------------------------------------------------------- project settings

    fun rename(name: String) {
        val trimmed = name.trim().ifBlank { return }
        _state.update { s -> s.copy(project = s.project?.copy(name = trimmed, updatedAt = System.currentTimeMillis())) }
        scheduleSave()
    }

    fun setCanvas(canvas: CanvasAspect) {
        _state.update { s -> s.copy(project = s.project?.copy(canvas = canvas, updatedAt = System.currentTimeMillis())) }
        scheduleSave()
    }

    /** Adds a marker at [timelineMs], or removes the one that is within [toleranceMs] of it. */
    fun toggleMarker(timelineMs: Long, toleranceMs: Long) {
        _state.update { s ->
            val project = s.project ?: return@update s
            val near = project.markers.firstOrNull { abs(it - timelineMs) <= toleranceMs }
            val markers = if (near != null) project.markers - near else (project.markers + timelineMs).sorted()
            s.copy(project = project.copy(markers = markers))
        }
        scheduleSave()
    }

    // ---------------------------------------------------------------------------------- undo / redo

    fun undo() {
        val current = timeline ?: return
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(current)
        apply(previous, _state.value.selectedLayerId)
    }

    fun redo() {
        val current = timeline ?: return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(current)
        apply(next, _state.value.selectedLayerId)
    }

    /** Persists immediately (used before export so the worker reads the latest timeline). */
    fun flushSave(onDone: () -> Unit) {
        saveJob?.cancel()
        val project = _state.value.project
        viewModelScope.launch {
            if (project != null) container.projects.save(project)
            onDone()
        }
    }

    private fun commit(newTimeline: Timeline, selected: String? = _state.value.selectedLayerId) {
        val current = timeline ?: return
        if (newTimeline == current) return
        undoStack.addLast(current)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        apply(newTimeline, selected)
    }

    private fun apply(newTimeline: Timeline, selected: String?) {
        _state.update { s ->
            val project = s.project ?: return@update s
            s.copy(
                project = project.copy(timeline = newTimeline, updatedAt = System.currentTimeMillis()),
                selectedLayerId = selected?.takeIf { id -> newTimeline.layers.any { it.id == id } },
                selectedAudioId = s.selectedAudioId?.takeIf { id -> newTimeline.audio.any { it.id == id } },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        scheduleSave()
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = container.appScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            _state.value.project?.let { container.projects.save(it) }
        }
    }

    override fun onCleared() {
        saveJob?.cancel()
        _state.value.project?.let { project ->
            container.appScope.launch { container.projects.save(project) }
        }
        container.thumbnails.release()
    }

    companion object {
        private const val MAX_UNDO = 50
        private const val SAVE_DEBOUNCE_MS = 400L
        private const val PREFETCH_TILES = 12
        /** Pixel height of timeline thumbnails (rows are ~28dp tall, so this stays sharp on dense screens). */
        const val TILE_THUMB_HEIGHT = 96
    }
}
