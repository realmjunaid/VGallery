package com.vgallery.app.data.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class DownloadActionReceiver : BroadcastReceiver() {

    @Inject lateinit var repository: DownloadRepository

    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getStringExtra(DownloadNotifier.EXTRA_DOWNLOAD_ID) ?: return
        when (intent.action) {
            ACTION_PAUSE -> repository.pause(id)
            // start() handles PAUSED / FAILED / QUEUED; resume() alone ignores QUEUED.
            ACTION_RESUME -> repository.start(id)
            ACTION_CANCEL -> repository.cancel(id)
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.vgallery.app.download.PAUSE"
        const val ACTION_RESUME = "com.vgallery.app.download.RESUME"
        const val ACTION_CANCEL = "com.vgallery.app.download.CANCEL"
    }
}
