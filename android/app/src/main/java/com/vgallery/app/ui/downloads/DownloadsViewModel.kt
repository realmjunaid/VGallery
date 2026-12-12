package com.vgallery.app.ui.downloads

import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadRepository
import com.vgallery.app.data.download.DownloadRequest
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.GalleryAlbumCrawler
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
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

    private val _galleryJobs = MutableStateFlow<List<GalleryJobProgress>>(emptyList())
    val galleryJobs: StateFlow<List<GalleryJobProgress>> = _galleryJobs.asStateFlow()

    private val _galleryBusy = MutableStateFlow(false)
    val galleryBusy: StateFlow<Boolean> = _galleryBusy.asStateFlow()

    private val _galleryStatus = MutableStateFlow<String?>(null)
    /** Single-line status for the add dialog / top banner. */
    val galleryStatus: StateFlow<String?> = _galleryStatus.asStateFlow()

    init {
        viewModelScope.launch {
            repository.items.collect { list -> syncGalleryJobsFromItems(list) }
        }
        viewModelScope.launch {
            _galleryJobs.collect { jobs ->
                _galleryBusy.value = jobs.any { it.phase == GalleryJobProgress.Phase.SCANNING }
                val active = jobs.firstOrNull {
                    it.phase == GalleryJobProgress.Phase.SCANNING ||
                        it.phase == GalleryJobProgress.Phase.DOWNLOADING
                }
                _galleryStatus.value = active?.statusLine ?: jobs.firstOrNull()?.statusLine
            }
        }
    }

    fun pause(id: String) = repository.pause(id)
    fun resume(id: String) = repository.resume(id)
    fun start(id: String) = repository.start(id)
    fun cancel(id: String) = repository.cancel(id)
    fun retry(id: String) = repository.retry(id)

    /** Manual add from the FAB dialog: HTTP(S) download links only. */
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
        repository.enqueue(
            DownloadRequest(
                url = url,
                fileName = fileName?.takeIf { it.isNotBlank() },
                referer = referer?.takeIf { it.isNotBlank() },
            ),
        )
    }

    /**
     * Paste a gallery/post page (e.g. e-hentai `/g/.../`).
     * Shows grab + download progress in the download list.
     */
    fun addGalleryAlbum(
        rawUrl: String,
        referer: String? = null,
        wifiOnlyThis: Boolean? = null,
        folderName: String? = null,
    ) {
        val url = rawUrl.trim()
        if (url.isEmpty()) return
        // Allow multiple album jobs at once (different links).
        if (wifiOnlyThis == true) {
            repository.setWifiOnly(true)
        }
        val jobId = UUID.randomUUID().toString()
        viewModelScope.launch {
            upsertJob(
                GalleryJobProgress(
                    id = jobId,
                    title = "Gallery album",
                    galleryUrl = url,
                    phase = GalleryJobProgress.Phase.SCANNING,
                    message = "Scanning post…",
                ),
            )
            try {
                val pageUrl = GalleryAlbumCrawler.normalizeGalleryUrl(url) ?: url
                val cookies = GalleryAlbumCrawler.mergeCookiesFor(url, pageUrl)
                var folder = folderName?.takeIf { it.isNotBlank() }.orEmpty()
                var queued = 0
                val album = GalleryAlbumCrawler.crawl(
                    galleryUrl = url,
                    cookies = cookies,
                    userAgent = null,
                    onProgress = { phase, done, total ->
                        val current = _galleryJobs.value.firstOrNull { it.id == jobId }
                        upsertJob(
                            GalleryJobProgress(
                                id = jobId,
                                title = folder.ifBlank {
                                    current?.title ?: "Gallery album"
                                },
                                galleryUrl = url,
                                phase = if (queued > 0) {
                                    GalleryJobProgress.Phase.DOWNLOADING
                                } else {
                                    GalleryJobProgress.Phase.SCANNING
                                },
                                grabDone = done.coerceAtLeast(0),
                                grabTotal = total.coerceAtLeast(0),
                                downloadTotal = maxOf(queued, current?.downloadTotal ?: 0),
                                downloadQueued = queued,
                                message = phase,
                            ),
                        )
                    },
                    onMeta = { title, _ ->
                        if (folder.isBlank()) folder = title
                        upsertJob(
                            GalleryJobProgress(
                                id = jobId,
                                title = folder,
                                galleryUrl = url,
                                phase = GalleryJobProgress.Phase.SCANNING,
                                message = "Grabbing…",
                            ),
                        )
                    },
                    onFile = { file ->
                        if (!GalleryAlbumCrawler.isArchiveUrlOrName(file.mediaUrl) &&
                            !GalleryAlbumCrawler.isArchiveUrlOrName(file.fileName)
                        ) {
                            enqueueAlbumFile(
                                file = file,
                                pageUrl = pageUrl,
                                folder = folder.ifBlank { "gallery" },
                                referer = referer,
                            )
                            queued++
                        }
                    },
                )
                if (folder.isBlank()) folder = album.title
                upsertJob(
                    GalleryJobProgress(
                        id = jobId,
                        title = folder,
                        galleryUrl = album.galleryUrl,
                        phase = GalleryJobProgress.Phase.DOWNLOADING,
                        grabDone = album.files.size,
                        grabTotal = album.files.size,
                        downloadTotal = queued.coerceAtLeast(album.files.size),
                        downloadQueued = queued,
                        message = "Downloading $queued files…",
                    ),
                )
                syncGalleryJobsFromItems(repository.items.value)
            } catch (e: Exception) {
                upsertJob(
                    GalleryJobProgress(
                        id = jobId,
                        title = _galleryJobs.value.firstOrNull { it.id == jobId }?.title
                            ?: "Gallery album",
                        galleryUrl = url,
                        phase = GalleryJobProgress.Phase.FAILED,
                        message = "Gallery failed",
                        error = e.message ?: "error",
                    ),
                )
            }
        }
    }

    private fun enqueueAlbumFile(
        file: GalleryAlbumCrawler.AlbumFile,
        pageUrl: String,
        folder: String,
        referer: String?,
    ) {
        val ext = file.fileName.substringAfterLast('.', "")
        val fileCookies = GalleryAlbumCrawler.mergeCookiesFor(
            pageUrl,
            file.mediaUrl,
            file.pageUrl,
        )
        repository.enqueue(
            DownloadRequest(
                url = file.mediaUrl,
                fileName = file.fileName,
                mimeType = file.mimeType.ifBlank {
                    GalleryAlbumCrawler.mimeForExt(ext)
                },
                cookies = fileCookies,
                referer = referer?.takeIf { it.isNotBlank() } ?: file.pageUrl,
                category = GalleryAlbumCrawler.categoryForExt(ext),
                subfolder = folder,
            ),
            allowDuplicate = false,
        )
    }

    fun dismissGalleryJob(id: String) {
        _galleryJobs.update { list -> list.filterNot { it.id == id } }
    }

    fun clearGalleryStatus() {
        // Keep jobs; only clear finished banners if needed — no-op for list UI.
    }

    private fun upsertJob(job: GalleryJobProgress) {
        _galleryJobs.update { list ->
            val without = list.filterNot { it.id == job.id }
            listOf(job) + without
        }
    }

    private fun syncGalleryJobsFromItems(list: List<DownloadItem>) {
        _galleryJobs.update { jobs ->
            jobs.map { job ->
                if (job.phase == GalleryJobProgress.Phase.SCANNING ||
                    job.phase == GalleryJobProgress.Phase.FAILED
                ) {
                    return@map job
                }
                val folder = job.title
                val group = list.filter { it.subfolder == folder }
                if (group.isEmpty() && job.downloadTotal <= 0) return@map job
                val completed = group.count { it.status == DownloadStatus.COMPLETED }
                val running = group.count { it.status == DownloadStatus.RUNNING }
                val queued = group.count {
                    it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED
                }
                val failed = group.count {
                    it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
                }
                val total = maxOf(job.downloadTotal, group.size)
                val phase = when {
                    total > 0 && completed + failed >= total && running == 0 && queued == 0 ->
                        if (failed > 0 && completed == 0) GalleryJobProgress.Phase.FAILED
                        else GalleryJobProgress.Phase.DONE
                    else -> GalleryJobProgress.Phase.DOWNLOADING
                }
                job.copy(
                    phase = phase,
                    downloadCompleted = completed,
                    downloadRunning = running,
                    downloadQueued = queued,
                    downloadFailed = failed,
                    downloadTotal = total,
                    grabDone = maxOf(job.grabDone, total),
                    grabTotal = maxOf(job.grabTotal, total),
                    error = if (phase == GalleryJobProgress.Phase.FAILED) {
                        group.firstOrNull { it.errorMessage != null }?.errorMessage
                    } else {
                        null
                    },
                )
            }
        }
    }

    fun addLinksFromText(text: String) {
        text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.startsWith("http://", true) || line.startsWith("https://", true)
            }
            .forEach { line ->
                if (GalleryAlbumCrawler.isGalleryAlbumUrl(line)) {
                    addGalleryAlbum(line)
                } else {
                    addLink(line)
                }
            }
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
