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
import kotlin.math.roundToInt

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
                description = "Download progress, speed, and actions"
                setShowBadge(false)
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
            .setContentText(progressLine(item, progress, indeterminate))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(progressDetail(item, progress, indeterminate)),
            )
            .setProgress(100, progress, indeterminate && item.status == DownloadStatus.RUNNING)
            .setOngoing(item.status == DownloadStatus.RUNNING)
            .setOnlyAlertOnce(true)
            .setContentIntent(openDownloadsPending(item.id.hashCode()))
            .setAutoCancel(item.status != DownloadStatus.RUNNING)

        when (item.status) {
            DownloadStatus.RUNNING ->
                builder.addAction(0, "Pause", actionPending(item.id, DownloadActionReceiver.ACTION_PAUSE))
            DownloadStatus.PAUSED ->
                builder.addAction(0, "Resume", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
            DownloadStatus.QUEUED ->
                builder.addAction(0, "Start", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
            else -> Unit
        }
        builder.addAction(0, "Cancel", actionPending(item.id, DownloadActionReceiver.ACTION_CANCEL))

        // Live speed/progress icon while running; otherwise the default download glyph.
        if (item.status == DownloadStatus.RUNNING) {
            builder.setSmallIcon(android.R.drawable.stat_sys_download)
        } else {
            builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
        }

        notifySafe(item.id.hashCode(), builder.build())
    }

    fun notifyCompleted(item: DownloadItem) {
        val builder = baseBuilder(item.fileName)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentText("Download complete · ${formatBytes(item.bytesDownloaded.coerceAtLeast(item.totalBytes))}")
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(openDownloadsPending(item.id.hashCode()))
        notifySafe(item.id.hashCode(), builder.build())
    }

    fun cancel(id: String) {
        NotificationManagerCompat.from(context).cancel(id.hashCode())
    }

    /** Compact status line for the shade: `45% · 1.2 MB/s · 120 MB / 268 MB`. */
    fun progressLine(item: DownloadItem, progress: Int = -1, indeterminate: Boolean? = null): String {
        val pct = if (progress >= 0) {
            progress
        } else if (item.totalBytes > 0L) {
            ((item.bytesDownloaded * 100) / item.totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val unknownSize = indeterminate ?: (item.totalBytes <= 0L)
        return when (item.status) {
            DownloadStatus.RUNNING -> buildString {
                if (!unknownSize) append("$pct%") else append("Downloading…")
                if (item.speedBytesPerSec > 0L) {
                    append(" · ")
                    append(formatSpeed(item.speedBytesPerSec))
                }
                append(" · ")
                append(sizeProgress(item, unknownSize))
            }
            DownloadStatus.PAUSED -> buildString {
                append("Paused")
                if (!unknownSize) append(" · $pct%")
                append(" · ")
                append(sizeProgress(item, unknownSize))
            }
            DownloadStatus.QUEUED -> "Waiting…"
            else -> item.status.name
        }
    }

    private fun progressDetail(item: DownloadItem, progress: Int, indeterminate: Boolean): String =
        buildString {
            append(progressLine(item, progress, indeterminate))
            if (item.status == DownloadStatus.RUNNING && item.speedBytesPerSec > 0L && item.totalBytes > 0L) {
                val left = (item.totalBytes - item.bytesDownloaded).coerceAtLeast(0L)
                val etaSec = left / item.speedBytesPerSec
                append("\nETA ")
                append(formatEta(etaSec))
            }
        }

    private fun sizeProgress(item: DownloadItem, unknownSize: Boolean): String =
        if (unknownSize) {
            formatBytes(item.bytesDownloaded)
        } else {
            "${formatBytes(item.bytesDownloaded)} / ${formatBytes(item.totalBytes)}"
        }

    private fun baseBuilder(title: String) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    private fun openDownloadsPending(requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_OPEN_DOWNLOADS, true)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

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

        /** Bumped when a completion / progress notification asks the app to open Downloads. */
        val openDownloadsSignal = kotlinx.coroutines.flow.MutableStateFlow(0)

        fun offerOpenDownloads(intent: android.content.Intent?) {
            if (intent?.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false) != true) return
            intent.removeExtra(EXTRA_OPEN_DOWNLOADS)
            openDownloadsSignal.value = openDownloadsSignal.value + 1
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return "${kb.roundToInt()} KB"
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format("%.1f MB", mb)
            return String.format("%.2f GB", mb / 1024.0)
        }

        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec <= 0L) return "0 B/s"
            return "${formatBytes(bytesPerSec)}/s"
        }

        fun formatEta(seconds: Long): String {
            val s = seconds.coerceAtLeast(0L)
            val h = s / 3600
            val m = (s % 3600) / 60
            val sec = s % 60
            return when {
                h > 0 -> String.format("%d:%02d:%02d", h, m, sec)
                else -> String.format("%d:%02d", m, sec)
            }
        }
    }
}
