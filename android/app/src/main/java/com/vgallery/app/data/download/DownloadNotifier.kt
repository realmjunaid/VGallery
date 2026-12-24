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

    // Running downloads share the foreground service's one notification: a notification each,
    // redrawn on every tick, ran into Android's rate limit and could lose the "complete" one.

    fun notifyPaused(item: DownloadItem) {
        val builder = baseBuilder(item.fileName)
            .setContentText(item.progressText())
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openDownloadsPending(item.id.hashCode()))
            .addAction(0, "Resume", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
            .addAction(0, "Cancel", actionPending(item.id, DownloadActionReceiver.ACTION_CANCEL))
        item.progressFraction?.let { builder.setProgress(100, (it * 100).toInt(), false) }
        notifySafe(item.id.hashCode(), builder.build())
    }

    fun notifyFailed(item: DownloadItem) {
        val text = item.errorMessage ?: "The download failed."
        val builder = baseBuilder(item.fileName)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openDownloadsPending(item.id.hashCode()))
            .addAction(0, "Retry", actionPending(item.id, DownloadActionReceiver.ACTION_RESUME))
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

    internal fun actionPending(id: String, action: String): PendingIntent {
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
    }
}
