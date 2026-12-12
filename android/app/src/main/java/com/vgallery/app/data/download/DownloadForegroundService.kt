package com.vgallery.app.data.download

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.vgallery.app.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps in-flight downloads alive while the app is minimized (Home / switch apps).
 * [android:stopWithTask]="true" tears this down when the user swipes the app away,
 * so [onTaskRemoved] can pause running work and persist partials for a later resume.
 *
 * The ongoing notification shows live aggregate progress + speed; tapping it opens
 * the in-app Downloads page.
 */
@AndroidEntryPoint
class DownloadForegroundService : Service() {

    @Inject lateinit var repository: DownloadRepository
    @Inject lateinit var notifier: DownloadNotifier

    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Touch notifier so the Downloads channel exists before startForeground.
        notifier.hashCode()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopObserve()
                stopForegroundQuietly()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ALL -> {
                repository.pauseAllRunning()
                stopObserve()
                stopForegroundQuietly()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val notification = buildOngoingNotification(repository.items.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
        startObserving()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Full close from recents → pause and keep partial files for resume.
        repository.pauseAllRunning()
        stopObserve()
        stopForegroundQuietly()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopObserve()
        scope.cancel()
        stopForegroundQuietly()
        super.onDestroy()
    }

    private fun startObserving() {
        if (observeJob?.isActive == true) return
        observeJob = scope.launch {
            repository.items.collectLatest { items ->
                val running = items.filter { it.status == DownloadStatus.RUNNING }
                if (running.isEmpty() &&
                    items.none { it.status == DownloadStatus.QUEUED }
                ) {
                    return@collectLatest
                }
                val notification = buildOngoingNotification(items)
                runCatching {
                    NotificationManagerCompat.from(this@DownloadForegroundService)
                        .notify(NOTIFICATION_ID, notification)
                }
            }
        }
    }

    private fun stopObserve() {
        observeJob?.cancel()
        observeJob = null
    }

    private fun stopForegroundQuietly() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun buildOngoingNotification(items: List<DownloadItem>): Notification {
        val open = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra(DownloadNotifier.EXTRA_OPEN_DOWNLOADS, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val running = items.filter { it.status == DownloadStatus.RUNNING }
        val queued = items.count { it.status == DownloadStatus.QUEUED }
        val title: String
        val text: String
        val progressMax: Int
        val progress: Int
        val indeterminate: Boolean
        when {
            running.isEmpty() && queued > 0 -> {
                title = "Downloads waiting"
                text = "$queued queued · tap to open"
                progressMax = 100
                progress = 0
                indeterminate = true
            }
            running.size == 1 -> {
                val item = running.first()
                title = item.fileName
                text = notifier.progressLine(item)
                val known = item.totalBytes > 0L
                progressMax = 100
                progress = if (known) {
                    ((item.bytesDownloaded * 100) / item.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                indeterminate = !known
            }
            running.isNotEmpty() -> {
                val totalSpeed = running.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
                val known = running.filter { it.totalBytes > 0L }
                val sumDone = known.sumOf { it.bytesDownloaded }
                val sumTotal = known.sumOf { it.totalBytes }
                title = "${running.size} downloading"
                text = buildString {
                    if (totalSpeed > 0L) {
                        append(DownloadNotifier.formatSpeed(totalSpeed))
                        append(" · ")
                    }
                    if (sumTotal > 0L) {
                        val pct = ((sumDone * 100) / sumTotal).toInt().coerceIn(0, 100)
                        append("$pct%")
                        append(" · ")
                        append(DownloadNotifier.formatBytes(sumDone))
                        append(" / ")
                        append(DownloadNotifier.formatBytes(sumTotal))
                    } else {
                        append(DownloadNotifier.formatBytes(running.sumOf { it.bytesDownloaded }))
                    }
                    if (queued > 0) append(" · $queued queued")
                }
                progressMax = 100
                progress = if (sumTotal > 0L) {
                    ((sumDone * 100) / sumTotal).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                indeterminate = sumTotal <= 0L
            }
            else -> {
                title = "Downloading"
                text = "Tap to open Downloads"
                progressMax = 100
                progress = 0
                indeterminate = true
            }
        }
        return NotificationCompat.Builder(this, DownloadNotifier.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setProgress(progressMax, progress, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(
                0,
                "Pause all",
                PendingIntent.getService(
                    this,
                    NOTIFICATION_ID + 1,
                    Intent(this, DownloadForegroundService::class.java).apply {
                        action = ACTION_PAUSE_ALL
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 0x5647444C // "VGDL"
        const val ACTION_STOP = "com.vgallery.app.download.FGS_STOP"
        const val ACTION_PAUSE_ALL = "com.vgallery.app.download.FGS_PAUSE_ALL"

        fun ensureStarted(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java)
            runCatching {
                ContextCompatStart.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
            runCatching { context.stopService(Intent(context, DownloadForegroundService::class.java)) }
        }
    }
}

/** Tiny shim so we do not need androidx.core in the companion call site twice. */
private object ContextCompatStart {
    fun startForegroundService(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            @Suppress("DEPRECATION")
            context.startService(intent)
        }
    }
}
