package com.djvdoedit.ui.picker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.djvdoedit.data.media.VideoItem
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import com.djvdoedit.ui.common.formatDuration

private const val PICKER_THUMB_HEIGHT = 240

private fun readPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun has(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** Full access, or (Android 14+) the "selected photos and videos" partial grant. */
private fun hasVideoAccess(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 ->
        has(context, Manifest.permission.READ_MEDIA_VIDEO) ||
            has(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> has(context, Manifest.permission.READ_MEDIA_VIDEO)
    else -> has(context, Manifest.permission.READ_EXTERNAL_STORAGE)
}

/**
 * @param addToExisting true when opened from the editor ("+"): clips are returned to the caller.
 *                      false when starting a new project from Home.
 */
@Composable
fun PickerScreen(
    addToExisting: Boolean,
    vm: PickerViewModel,
    thumbnails: ThumbnailLoader,
    onBack: () -> Unit,
    onProjectCreated: (String) -> Unit,
    onClipsPicked: (String) -> Unit,
) {
    val context = LocalContext.current
    val videos by vm.videos.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()

    var granted by remember { mutableStateOf(hasVideoAccess(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasVideoAccess(context)
        if (granted) vm.load()
    }
    LaunchedEffect(Unit) {
        if (granted) vm.load() else launcher.launch(readPermissions())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (addToExisting) "Add clips" else "Choose videos") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            Box(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(
                    onClick = {
                        if (addToExisting) onClipsPicked(vm.pickedClipsJson()) else vm.createProject(onProjectCreated)
                    },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            selected.isEmpty() -> "Select videos"
                            addToExisting -> "Add ${selected.size} clip(s)"
                            else -> "Create project with ${selected.size} clip(s)"
                        },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            when {
                !granted -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text("Allow access to your videos to start editing.")
                    Button(onClick = { launcher.launch(readPermissions()) }, modifier = Modifier.padding(top = 12.dp)) {
                        Text("Grant permission")
                    }
                }
                loading && videos.isEmpty() -> CircularProgressIndicator()
                videos.isEmpty() -> Text("No videos found on this device.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(110.dp),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(videos, key = { it.id }) { video ->
                        val order = selected.indexOf(video.id)
                        VideoCell(video, order, thumbnails) { vm.toggle(video.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoCell(video: VideoItem, selectionOrder: Int, thumbnails: ThumbnailLoader, onClick: () -> Unit) {
    val uri = video.uri.toString()
    val frameMs = minOf(1000L, video.durationMs / 2)
    // Only visible cells run this; cells that scroll away cancel their request automatically.
    val bitmap by produceState<Bitmap?>(thumbnails.cached(uri, frameMs, PICKER_THUMB_HEIGHT), uri) {
        if (value == null) value = thumbnails.load(uri, frameMs, PICKER_THUMB_HEIGHT)
    }
    val isSelected = selectionOrder >= 0
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(if (isSelected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier)
            .clickable(onClick = onClick),
    ) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Text(
            formatDuration(video.durationMs),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
                .background(Color(0x99000000), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
        )
        if (isSelected) {
            Text(
                "${selectionOrder + 1}",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}
