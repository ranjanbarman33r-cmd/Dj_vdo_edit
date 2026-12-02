package com.djvdoedit.ui.picker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.djvdoedit.AppContainer
import com.djvdoedit.data.media.VideoItem
import com.djvdoedit.data.project.ProjectJson
import com.djvdoedit.domain.EditOperations
import com.djvdoedit.domain.model.CanvasAspect
import com.djvdoedit.domain.model.Clip
import com.djvdoedit.domain.model.Project
import com.djvdoedit.domain.model.Timeline
import com.djvdoedit.render.export.ExportSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PickerViewModel(private val container: AppContainer) : ViewModel() {
    private val _videos = MutableStateFlow<List<VideoItem>>(emptyList())
    val videos: StateFlow<List<VideoItem>> = _videos.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Selection order is preserved: it becomes the clip order on the timeline. */
    private val _selected = MutableStateFlow<List<Long>>(emptyList())
    val selected: StateFlow<List<Long>> = _selected.asStateFlow()

    fun load() {
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            _videos.value = runCatching { container.videos.loadVideos() }.getOrDefault(emptyList())
            _loading.value = false
        }
    }

    fun toggle(id: Long) {
        _selected.update { if (id in it) it - id else it + id }
    }

    private fun selectedClips(): List<Clip> {
        val byId = _videos.value.associateBy { it.id }
        return _selected.value.mapNotNull { byId[it] }.map { v ->
            Clip(uri = v.uri.toString(), name = v.name, sourceDurationMs = v.durationMs)
        }
    }

    /** JSON handed back to the editor when adding clips to an existing project. */
    fun pickedClipsJson(): String = ProjectJson.clipsToString(selectedClips())

    fun createProject(onCreated: (String) -> Unit) {
        val clips = selectedClips()
        if (clips.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val name = "Project " + SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(now))
            // Canvas follows the first video: portrait phone clips get a 9:16 canvas, everything else 16:9.
            val portrait = withContext(Dispatchers.IO) { ExportSpec.isPortrait(container.context, clips.first().uri) }
            val project = Project(
                name = name,
                createdAt = now,
                updatedAt = now,
                canvas = if (portrait) CanvasAspect.PORTRAIT_9_16 else CanvasAspect.LANDSCAPE_16_9,
                // One layer per video, stacked bottom -> top and placed back to back (staircase).
                timeline = EditOperations.addClips(Timeline(), clips, 0L),
            )
            container.projects.save(project)
            onCreated(project.id)
        }
    }

    override fun onCleared() {
        container.thumbnails.release()
    }
}
