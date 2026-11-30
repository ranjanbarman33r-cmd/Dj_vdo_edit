package com.djvdoedit.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.djvdoedit.AppContainer
import com.djvdoedit.domain.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    fun refresh() {
        viewModelScope.launch { _projects.value = container.projects.list() }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            container.projects.delete(id)
            refresh()
        }
    }
}
