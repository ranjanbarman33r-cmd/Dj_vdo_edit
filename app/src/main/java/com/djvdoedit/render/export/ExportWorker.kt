package com.djvdoedit.render.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.djvdoedit.DjApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Renders the project in the background with Media3 Transformer (hardware MediaCodec encoder/decoder),
 * then publishes the finished file to the gallery via MediaStore (scoped storage).
 */
class ExportWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as DjApp).container
        val projectId = inputData.getString(KEY_PROJECT_ID) ?: return Result.failure()
        val shortSide = inputData.getInt(KEY_HEIGHT, 720)
        val aspect = ExportAspect.entries.getOrElse(inputData.getInt(KEY_ASPECT, 0)) { ExportAspect.AUTO }
        val project = container.projects.load(projectId)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Project not found"))
        if (project.timeline.clips.isEmpty()) {
            return Result.failure(workDataOf(KEY_ERROR to "Timeline is empty"))
        }

        // Promote to a foreground service so the system doesn't kill long renders. If the OS refuses
        // (e.g. started from the background on Android 12+), the export still runs as normal work.
        runCatching { setForeground(ExportNotifications.foregroundInfo(applicationContext, id, project.name, 0)) }

        val outFile = File(applicationContext.cacheDir, "export_$projectId.mp4")
        outFile.delete()
        return try {
            val firstPortrait = withContext(Dispatchers.IO) {
                ExportSpec.isPortrait(applicationContext, project.timeline.clips.first().uri)
            }
            val size = ExportSpec.sizeFor(aspect, shortSide, firstPortrait)
            val composition = ExportCompositionBuilder.build(project.timeline, size)
            runTransformer(composition, outFile, project.name)
            val uri = withContext(Dispatchers.IO) { publishToGallery(outFile, project.name) }
            runCatching { ExportNotifications.notifyDone(applicationContext, project.name, uri) }
            Result.success(workDataOf(KEY_OUTPUT_URI to uri.toString()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (e.message ?: e.javaClass.simpleName)))
        } finally {
            outFile.delete()
        }
    }

    private suspend fun runTransformer(composition: Composition, outFile: File, projectName: String) {
        // Transformer must be created/started/cancelled on a thread with a Looper -> main thread.
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val handler = Handler(Looper.getMainLooper())
                val transformer = Transformer.Builder(applicationContext)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()

                val holder = ProgressHolder()
                var lastPercent = -1
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED &&
                            holder.progress != lastPercent
                        ) {
                            lastPercent = holder.progress
                            setProgressAsync(workDataOf(KEY_PROGRESS to lastPercent))
                            runCatching { ExportNotifications.updateProgress(applicationContext, id, projectName, lastPercent) }
                        }
                        handler.postDelayed(this, PROGRESS_POLL_MS)
                    }
                }

                cont.invokeOnCancellation {
                    handler.removeCallbacks(poll)
                    handler.post { transformer.cancel() }
                }
                transformer.start(composition, outFile.absolutePath)
                handler.post(poll)
            }
        }
    }

    private fun publishToGallery(file: File, projectName: String): Uri {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = projectName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "video" }
        val displayName = "${safeName}_$stamp.mp4"
        val resolver = applicationContext.contentResolver

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$GALLERY_FOLDER")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                // API 26-28 have no RELATIVE_PATH: write into the public Movies folder directly.
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), GALLERY_FOLDER)
                dir.mkdirs()
                put(MediaStore.Video.Media.DATA, File(dir, displayName).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create MediaStore entry")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open output stream")
            if (Build.VERSION.SDK_INT >= 29) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_HEIGHT = "height" // quality = shorter output edge in px
        const val KEY_ASPECT = "aspect" // ordinal of ExportAspect
        const val KEY_PROGRESS = "progress"
        const val KEY_OUTPUT_URI = "output_uri"
        const val KEY_ERROR = "error"
        const val GALLERY_FOLDER = "DjVideoEditor"
        private const val PROGRESS_POLL_MS = 300L
    }
}
