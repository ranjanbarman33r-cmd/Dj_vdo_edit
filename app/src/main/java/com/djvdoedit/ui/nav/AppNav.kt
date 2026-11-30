package com.djvdoedit.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.djvdoedit.AppContainer
import com.djvdoedit.ui.editor.EditorScreen
import com.djvdoedit.ui.editor.EditorViewModel
import com.djvdoedit.ui.export.ExportScreen
import com.djvdoedit.ui.export.ExportViewModel
import com.djvdoedit.ui.home.HomeScreen
import com.djvdoedit.ui.home.HomeViewModel
import com.djvdoedit.ui.picker.PickerScreen
import com.djvdoedit.ui.picker.PickerViewModel

private const val ROUTE_HOME = "home"
private const val ROUTE_PICKER_NEW = "picker/new"
private const val ROUTE_PICKER_ADD = "picker/add"
private const val ROUTE_EDITOR = "editor/{projectId}"
private const val ROUTE_EXPORT = "export/{projectId}"
private const val ARG_PROJECT_ID = "projectId"
private const val KEY_PICKED_CLIPS = "picked_clips"

@Composable
fun AppNav(container: AppContainer) {
    val nav = rememberNavController()

    NavHost(navController = nav, startDestination = ROUTE_HOME) {
        composable(ROUTE_HOME) {
            val vm: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(container) } })
            HomeScreen(
                vm = vm,
                onNewProject = { nav.navigate(ROUTE_PICKER_NEW) },
                onOpenProject = { id -> nav.navigate("editor/$id") },
            )
        }

        composable(ROUTE_PICKER_NEW) {
            val vm: PickerViewModel = viewModel(factory = viewModelFactory { initializer { PickerViewModel(container) } })
            PickerScreen(
                addToExisting = false,
                vm = vm,
                thumbnails = container.thumbnails,
                onBack = { nav.popBackStack() },
                onProjectCreated = { id ->
                    nav.navigate("editor/$id") { popUpTo(ROUTE_HOME) }
                },
                onClipsPicked = {},
            )
        }

        composable(ROUTE_PICKER_ADD) {
            val vm: PickerViewModel = viewModel(factory = viewModelFactory { initializer { PickerViewModel(container) } })
            PickerScreen(
                addToExisting = true,
                vm = vm,
                thumbnails = container.thumbnails,
                onBack = { nav.popBackStack() },
                onProjectCreated = {},
                onClipsPicked = { json ->
                    // Hand the chosen clips back to the editor entry underneath us.
                    nav.previousBackStackEntry?.savedStateHandle?.set(KEY_PICKED_CLIPS, json)
                    nav.popBackStack()
                },
            )
        }

        composable(ROUTE_EDITOR) { entry ->
            val projectId = entry.arguments?.getString(ARG_PROJECT_ID).orEmpty()
            val vm: EditorViewModel = viewModel(
                key = "editor_$projectId",
                factory = viewModelFactory { initializer { EditorViewModel(projectId, container) } },
            )
            val picked by entry.savedStateHandle.getStateFlow<String?>(KEY_PICKED_CLIPS, null).collectAsStateWithLifecycle()
            EditorScreen(
                vm = vm,
                thumbnails = container.thumbnails,
                pickedClipsJson = picked,
                onPickedClipsConsumed = { entry.savedStateHandle[KEY_PICKED_CLIPS] = null },
                onBack = { nav.popBackStack() },
                onAddClips = { nav.navigate(ROUTE_PICKER_ADD) },
                onExport = { nav.navigate("export/$projectId") },
            )
        }

        composable(ROUTE_EXPORT) { entry ->
            val projectId = entry.arguments?.getString(ARG_PROJECT_ID).orEmpty()
            val vm: ExportViewModel = viewModel(
                key = "export_$projectId",
                factory = viewModelFactory { initializer { ExportViewModel(projectId, container) } },
            )
            ExportScreen(vm = vm, onBack = { nav.popBackStack() })
        }
    }
}
