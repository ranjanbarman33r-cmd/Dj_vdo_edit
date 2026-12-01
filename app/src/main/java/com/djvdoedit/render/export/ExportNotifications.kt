package com.djvdoedit.render.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import java.util.UUID

/** Notifications for the export job: an ongoing progress notification (foreground) and a "done" one. */
object ExportNotifications {
    private const val CHANNEL_ID = "export"
    private const val ONGOING_ID = 1001
    private const val DONE_ID = 1002

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Video export", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress of video exports"
                },
            )
        }
    }

    fun progress(context: Context, workId: UUID, projectName: String, percent: Int): Notification {
        ensureChannel(context)
        val cancel = WorkManager.getInstance(context).createCancelPendingIntent(workId)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Exporting $projectName")
            .setContentText("$percent%")
            .setProgress(100, percent, percent <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
            .build()
    }

    fun foregroundInfo(context: Context, workId: UUID, projectName: String, percent: Int): ForegroundInfo {
        val notification = progress(context, workId, projectName, percent)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(ONGOING_ID, notification)
        }
    }

    fun updateProgress(context: Context, workId: UUID, projectName: String, percent: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.notify(ONGOING_ID, progress(context, workId, projectName, percent))
    }

    fun notifyDone(context: Context, projectName: String, videoUri: Uri) {
        ensureChannel(context)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(videoUri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(context, 0, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Export complete")
            .setContentText("$projectName saved to Movies/DjVideoEditor")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(DONE_ID, notification)
    }
}
