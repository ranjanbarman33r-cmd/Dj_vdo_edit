package com.djvdoedit.ui.export

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.djvdoedit.AppContainer
import com.djvdoedit.render.export.ExportAspect
import com.djvdoedit.render.export.ExportWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val uri: String) : ExportState
    data class Failed(val message: String) : ExportState
}

class ExportViewModel(
    private val projectId: String,
    container: AppContainer,
) : ViewModel() {
    private val workManager = WorkManager.getInstance(container.context)
    private val workName = "export_$projectId"

    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state.asStateFlow()

    private var observeJob: Job? = null

    init {
        // Re-attach to an export that is still running (e.g. the user left this screen and came back).
        viewModelScope.launch {
            val infos = workManager.getWorkInfosForUniqueWorkFlow(workName).first()
            val active = infos.firstOrNull {
                it.state == WorkInfo.State.RUNNING ||
                    it.state == WorkInfo.State.ENQUEUED ||
                    it.state == WorkInfo.State.BLOCKED
            }
            if (active != null && _state.value == ExportState.Idle) observe(active.id)
        }
    }

    /** Enqueues the render as background work; it keeps running if the user leaves this screen. */
    fun start(outputHeight: Int, aspect: ExportAspect) {
        val request = OneTimeWorkRequestBuilder<ExportWorker>()
            .setInputData(
                workDataOf(
                    ExportWorker.KEY_PROJECT_ID to projectId,
                    ExportWorker.KEY_HEIGHT to outputHeight,
                    ExportWorker.KEY_ASPECT to aspect.ordinal,
                ),
            )
            .build()
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request)
        _state.value = ExportState.Running(0f)
        observe(request.id)
    }

    /** Back to the options screen (used by "Export again"). */
    fun reset() {
        observeJob?.cancel()
        _state.value = ExportState.Idle
    }

    private fun observe(workId: UUID) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(workId).collect { info ->
                if (info == null) return@collect
                _state.value = when (info.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> ExportState.Running(0f)
                    WorkInfo.State.RUNNING ->
                        ExportState.Running(info.progress.getInt(ExportWorker.KEY_PROGRESS, 0) / 100f)
                    WorkInfo.State.SUCCEEDED ->
                        ExportState.Done(info.outputData.getString(ExportWorker.KEY_OUTPUT_URI).orEmpty())
                    WorkInfo.State.FAILED ->
                        ExportState.Failed(info.outputData.getString(ExportWorker.KEY_ERROR) ?: "Export failed")
                    WorkInfo.State.CANCELLED -> ExportState.Idle
                }
            }
        }
    }

    fun cancel() {
        workManager.cancelUniqueWork(workName)
    }
}
