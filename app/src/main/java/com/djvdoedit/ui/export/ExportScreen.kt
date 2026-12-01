package com.djvdoedit.ui.export

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.djvdoedit.render.export.ExportAspect
import kotlin.math.roundToInt

private val Resolutions = listOf(720 to "HD 720p", 1080 to "Full HD 1080p")

@Composable
fun ExportScreen(vm: ExportViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    var height by remember { mutableIntStateOf(720) }
    var aspect by remember { mutableStateOf(ExportAspect.AUTO) }

    // Only Android 9 and below need a runtime permission to write into the shared Movies folder.
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.start(height, aspect)
    }
    fun checkWriteThenStart() {
        val needsPermission = Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else vm.start(height, aspect)
    }
    // Android 13+: ask for notification permission (progress notification). The export runs even if denied.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        checkWriteThenStart()
    }
    fun startExport() {
        val needsNotification = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsNotification) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else checkWriteThenStart()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Export") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val s = state) {
                ExportState.Idle, is ExportState.Failed -> {
                    Text("Resolution", style = MaterialTheme.typography.titleMedium)
                    Resolutions.forEach { (h, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = height == h, onClick = { height = h })
                            Text(label)
                        }
                    }
                    Text("Aspect ratio", style = MaterialTheme.typography.titleMedium)
                    ExportAspect.entries.forEach { option ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = aspect == option, onClick = { aspect = option })
                            Text(option.label)
                        }
                    }
                    Text(
                        "Rendered in the background with the hardware encoder. You can leave this screen while it works.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s is ExportState.Failed) {
                        Text("Export failed: ${s.message}", color = MaterialTheme.colorScheme.error)
                    }
                    Button(onClick = ::startExport, modifier = Modifier.fillMaxWidth()) { Text("Start export") }
                }
                is ExportState.Running -> {
                    Text("Exporting… ${(s.progress * 100).roundToInt()}%", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = vm::cancel) { Text("Cancel") }
                }
                is ExportState.Done -> {
                    Text("Export complete", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Saved to Movies/DjVideoEditor in your gallery.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.parse(s.uri), "video/mp4")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Open video") }
                    OutlinedButton(onClick = vm::reset, modifier = Modifier.fillMaxWidth()) { Text("Export again") }
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to editor") }
                }
            }
        }
    }
}
