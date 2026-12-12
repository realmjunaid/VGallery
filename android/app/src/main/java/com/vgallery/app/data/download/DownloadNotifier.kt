package com.vgallery.app.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.vgallery.app.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Download progress and actions"
            }
            context.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(channel)
        }
    }

    fun notifyProgress(item: DownloadItem) {
        val progress = if (item.totalBytes > 0L) {
            ((item.bytesDownloaded * 100) / item.totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val indeterminate = item.totalBytes <= 0L
        val builder = baseBuilder(item.fileName)
            .setContentText(
                when (item.status) {
                    DownloadStatus.RUNNING -> if (indeterminate) "Downloading…" else "$progress%"
                    DownloadStatus.PAUSED -> "Paused"
                    DownloadStatus.QUEUED -> "Waiting…"
                    else -> item.status.name
                },
            )
            .setProgress(100, progress, indeterminate && item.status == DownloadStatus.RUNNING)
            .setOngoing(item.status == DownloadStatus.RUNNING)
            .setOnlyAlertOnce(true)

        if (item.status == DownloadStatus.RUNNING) {
            builder.addAction(0, "Pause", actionPending(item.id, DownloadActionReceiver.ACTION_PAUSE))
        } else if (item.status == DownloadStatus.PAUSED) {
            builder.addAction(0, "Resume", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
        } else if (item.status == DownloadStatus.QUEUED) {
            builder.addAction(0, "Start", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
        }
        builder.addAction(0, "Cancel", actionPending(item.id, DownloadActionReceiver.ACTION_CANCEL))

        notifySafe(item.id.hashCode(), builder.build())
    }

    fun notifyCompleted(item: DownloadItem) {
        val open = PendingIntent.getActivity(
            context,
            item.id.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_DOWNLOADS, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = baseBuilder(item.fileName)
            .setContentText("Download complete")
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(open)
        notifySafe(item.id.hashCode(), builder.build())
    }

    fun cancel(id: String) {
        NotificationManagerCompat.from(context).cancel(id.hashCode())
    }

    private fun baseBuilder(title: String) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setPriority(NotificationCompat.PRIORITY_LOW)

    private fun actionPending(id: String, action: String): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_DOWNLOAD_ID, id)
        }
        val requestCode = (id + action).hashCode()
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notifySafe(id: Int, notification: android.app.Notification) {
        runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "vgallery_downloads"
        const val EXTRA_DOWNLOAD_ID = "download_id"
        const val EXTRA_OPEN_DOWNLOADS = "open_downloads"

        /** Bumped when a completion notification asks the app to open Downloads. */
        val openDownloadsSignal = kotlinx.coroutines.flow.MutableStateFlow(0)

        fun offerOpenDownloads(intent: android.content.Intent?) {
            if (intent?.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false) != true) return
            intent.removeExtra(EXTRA_OPEN_DOWNLOADS)
            openDownloadsSignal.value = openDownloadsSignal.value + 1
        }
    }
}
