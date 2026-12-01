package com.djvdoedit.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.djvdoedit.AppContainer
import com.djvdoedit.data.project.ProjectJson
import com.djvdoedit.domain.EditOperations
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Project
import com.djvdoedit.domain.model.Timeline
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val project: Project? = null,
    val selectedClipId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val loading: Boolean = true,
    val notFound: Boolean = false,
)

class EditorViewModel(
    private val projectId: String,
    private val container: AppContainer,
) : ViewModel() {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<Timeline>()
    private val redoStack = ArrayDeque<Timeline>()
    private val pendingClips = mutableListOf<Clip>()
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            val project = container.projects.load(projectId)
            _state.update { it.copy(project = project, loading = false, notFound = project == null) }
            if (project != null && pendingClips.isNotEmpty()) {
                val clips = pendingClips.toList()
                pendingClips.clear()
                addClips(clips)
            }
        }
    }

    fun select(clipId: String?) = _state.update { it.copy(selectedClipId = clipId) }

    fun addClipsFromJson(json: String) {
        val clips = runCatching { ProjectJson.clipsFromString(json) }.getOrDefault(emptyList())
        if (clips.isEmpty()) return
        if (_state.value.project == null) pendingClips += clips else addClips(clips)
    }

    private fun addClips(clips: List<Clip>) {
        val timeline = _state.value.project?.timeline ?: return
        commit(EditOperations.addClips(timeline, clips))
        // Warm the thumbnail cache for the first tiles of each new clip.
        clips.forEach { clip ->
            val times = (0 until PREFETCH_TILES).map { clip.trimStartMs + it * 1000L }
                .filter { it < clip.trimEndMs }
            container.thumbnails.prefetch(clip.uri, times, TILE_THUMB_HEIGHT)
        }
    }

    fun splitAt(timelineMs: Long) {
        val timeline = _state.value.project?.timeline ?: return
        val result = EditOperations.split(timeline, timelineMs) ?: return
        commit(result.timeline, selected = result.selectedClipId)
    }

    fun deleteSelected() {
        val s = _state.value
        val id = s.selectedClipId ?: return
        val timeline = s.project?.timeline ?: return
        commit(EditOperations.delete(timeline, id), selected = null)
    }

    fun trimSelected(startMs: Long, endMs: Long) {
        val s = _state.value
        val id = s.selectedClipId ?: return
        val timeline = s.project?.timeline ?: return
        commit(EditOperations.trim(timeline, id, startMs, endMs))
    }

    fun setSpeedSelected(speed: Float) {
        val s = _state.value
        val id = s.selectedClipId ?: return
        val timeline = s.project?.timeline ?: return
        commit(EditOperations.setSpeed(timeline, id, speed))
    }

    fun undo() {
        val current = _state.value.project?.timeline ?: return
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(current)
        apply(previous, _state.value.selectedClipId)
    }

    fun redo() {
        val current = _state.value.project?.timeline ?: return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(current)
        apply(next, _state.value.selectedClipId)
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

    private fun commit(newTimeline: Timeline, selected: String? = _state.value.selectedClipId) {
        val current = _state.value.project?.timeline ?: return
        if (newTimeline == current) return
        undoStack.addLast(current)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        apply(newTimeline, selected)
    }

    private fun apply(timeline: Timeline, selected: String?) {
        _state.update { s ->
            val project = s.project ?: return@update s
            s.copy(
                project = project.copy(timeline = timeline, updatedAt = System.currentTimeMillis()),
                selectedClipId = selected?.takeIf { id -> timeline.clips.any { it.id == id } },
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
        const val TILE_THUMB_HEIGHT = 120
    }
}
