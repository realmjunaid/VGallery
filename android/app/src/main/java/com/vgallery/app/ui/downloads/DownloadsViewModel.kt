package com.vgallery.app.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadFileNames
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadRepository
import com.vgallery.app.data.download.DownloadRequest
import com.vgallery.app.data.download.isMagnetUrl
import com.vgallery.app.data.download.isTorrentFileUrl
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val preferences: AppPreferences,
) : ViewModel() {

    val items: StateFlow<List<DownloadItem>> = repository.items
    val toast = repository.toast

    val wifiOnly: StateFlow<Boolean> = preferences.downloadWifiOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val speedLimitKbps: StateFlow<Int> = preferences.downloadSpeedLimitKbps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun pause(id: String) = repository.pause(id)
    fun resume(id: String) = repository.resume(id)
    fun start(id: String) = repository.start(id)
    fun cancel(id: String) = repository.cancel(id)
    fun retry(id: String) = repository.retry(id)

    /**
     * Manual add from the 1DM-style dialog: HTTP, magnet, `.torrent` URL, or local torrent path.
     */
    fun addLink(
        rawUrl: String,
        fileName: String? = null,
        referer: String? = null,
        wifiOnlyThis: Boolean? = null,
    ) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        if (wifiOnlyThis == true) {
            repository.setWifiOnly(true)
        }
        val torrent = isMagnetUrl(url) || isTorrentFileUrl(url, null, fileName)
        val resolvedName = fileName?.takeIf { it.isNotBlank() }
            ?: if (isMagnetUrl(url)) DownloadFileNames.magnetDisplayName(url) else null
        repository.enqueue(
            DownloadRequest(
                url = url,
                fileName = resolvedName,
                mimeType = if (torrent) "application/x-bittorrent" else null,
                referer = referer?.takeIf { it.isNotBlank() },
                category = if (torrent) DownloadCategory.TORRENT else null,
            ),
        )
    }

    fun addLinksFromText(text: String) {
        text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.startsWith("http://", true) ||
                    line.startsWith("https://", true) ||
                    line.startsWith("magnet:", true) ||
                    line.endsWith(".torrent", true)
            }
            .forEach { addLink(it) }
    }

    fun delete(id: String, deleteFromStorage: Boolean = false) {
        repository.delete(id, deleteFromStorage)
    }

    fun deleteMany(ids: Collection<String>, deleteFromStorage: Boolean = false) {
        repository.deleteMany(ids, deleteFromStorage)
    }

    fun clearCompleted(deleteFromStorage: Boolean = false) {
        repository.clearCompleted(deleteFromStorage)
    }

    fun markExtracted(id: String, extracted: Boolean = true) {
        repository.markExtracted(id, extracted)
    }

    fun rename(id: String, name: String) = repository.rename(id, name)

    fun setCategory(id: String, category: DownloadCategory) = repository.setCategory(id, category)

    fun scheduleInHours(id: String, hours: Int) {
        val at = System.currentTimeMillis() + hours.coerceAtLeast(0) * 3_600_000L
        repository.schedule(id, if (hours <= 0) 0L else at)
    }

    fun setWifiOnly(enabled: Boolean) = repository.setWifiOnly(enabled)

    fun setSpeedLimitKbps(kbps: Int) = repository.setSpeedLimitKbps(kbps)

    fun verifyChecksum(id: String) = repository.verifyChecksum(id)

    fun storageBytesUsed(): Long = repository.storageBytesUsed()
}
