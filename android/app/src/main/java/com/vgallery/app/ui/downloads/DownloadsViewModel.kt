package com.vgallery.app.ui.downloads

import android.content.Context
import android.webkit.WebSettings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadRepository
import com.vgallery.app.data.download.DownloadRequest
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.DownloadSummary
import com.vgallery.app.data.download.GalleryAlbumCrawler
import com.vgallery.app.data.download.summarize
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val preferences: AppPreferences,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val uiPrefs = context.getSharedPreferences("downloads_ui", Context.MODE_PRIVATE)

    private val _tab = MutableStateFlow(DownloadsTab.ALL)
    internal val tab: StateFlow<DownloadsTab> = _tab.asStateFlow()

    /** Null while the search field is closed. */
    private val _query = MutableStateFlow<String?>(null)
    internal val query: StateFlow<String?> = _query.asStateFlow()

    private val _sort = MutableStateFlow(
        DownloadsSort.entries.firstOrNull { it.name == uiPrefs.getString(KEY_SORT, null) }
            ?: DownloadsSort.NEWEST,
    )
    internal val sort: StateFlow<DownloadsSort> = _sort.asStateFlow()

    /** The list at most four times a second, however many downloads report progress. */
    private val ticks = repository.items.transform {
        emit(it)
        delay(250L)
    }

    /** Read by the rows one at a time, so a tick redraws only the rows it changed. */
    internal val itemsById: StateFlow<Map<String, DownloadItem>> = ticks
        .map { list -> list.associateBy { it.id } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _kind = MutableStateFlow<DownloadsKind?>(null)
    internal val kind: StateFlow<DownloadsKind?> = _kind.asStateFlow()

    /** The folder of the album whose files are listed. */
    private val _album = MutableStateFlow<String?>(null)

    internal val list: StateFlow<DownloadsListState> =
        combine(
            ticks,
            _tab,
            combine(_query, _kind) { query, kind -> query.orEmpty() to kind },
            _sort,
            _album,
        ) { items, tab, (query, kind), sort, album ->
            buildDownloadsList(items, tab, query, sort, kind, album)
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsListState())

    /** Null when nothing is running. */
    internal val summary: StateFlow<DownloadSummary?> = ticks
        .map { items -> summarize(items).takeIf { it.active > 0 } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Finished downloads whose file has since been deleted or moved. */
    private val _missing = MutableStateFlow<Set<String>>(emptySet())
    val missing: StateFlow<Set<String>> = _missing.asStateFlow()
    private val checkedFiles = ConcurrentHashMap.newKeySet<String>()

    val toast = repository.toast

    val wifiOnly: StateFlow<Boolean> = preferences.downloadWifiOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val speedLimitKbps: StateFlow<Int> = preferences.downloadSpeedLimitKbps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _galleryJobs = MutableStateFlow<List<GalleryJobProgress>>(emptyList())
    val galleryJobs: StateFlow<List<GalleryJobProgress>> = _galleryJobs.asStateFlow()

    /** Read by the album rows one at a time, like [itemsById]. */
    internal val albums: StateFlow<Map<String, DownloadAlbum>> =
        combine(ticks, _missing, _galleryJobs) { items, missing, jobs ->
            buildAlbums(items, missing, jobs.filter { it.error == null }.associate { it.title to it.grabTotal })
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        viewModelScope.launch(Dispatchers.Default) { ticks.collect(::checkFiles) }
    }

    fun pause(id: String) = repository.pause(id)
    fun resume(id: String) = repository.resume(id)
    fun start(id: String) = repository.start(id)
    fun cancel(id: String) = repository.cancel(id)
    fun retry(id: String) {
        checkedFiles.remove(id)
        _missing.update { it - id }
        repository.retry(id)
    }

    fun pauseMany(ids: Set<String>) = repository.pauseMany(ids)
    fun resumeMany(ids: Set<String>) = repository.resumeMany(ids)
    fun retryMany(ids: Set<String>) = repository.retryMany(ids)

    fun pauseAll() = repository.pauseAllRunning()
    fun resumeAll() = repository.resumeAll()
    fun retryFailed() = repository.retryFailed()

    internal fun selectTab(tab: DownloadsTab) {
        _tab.value = tab
    }

    internal fun showKind(kind: DownloadsKind?) {
        _kind.value = kind
    }

    /** Lists the files of the album saved in [folder]; null goes back to the whole list. */
    fun openAlbum(folder: String?) {
        _album.value = folder
    }

    fun search(query: String?) {
        _query.value = query
    }

    internal fun sortBy(sort: DownloadsSort) {
        _sort.value = sort
        uiPrefs.edit().putString(KEY_SORT, sort.name).apply()
    }

    fun finishedIds(): Set<String> = repository.items.value
        .filter { it.status == DownloadStatus.COMPLETED && (_album.value == null || it.subfolder == _album.value) }
        .mapTo(HashSet()) { it.id }

    /** Files can be deleted while the app is in the background, so look at them all again. */
    fun recheckFiles() {
        checkedFiles.clear()
        viewModelScope.launch(Dispatchers.Default) { checkFiles(repository.items.value) }
    }

    private suspend fun checkFiles(items: List<DownloadItem>) {
        items.forEach { item ->
            if (item.status == DownloadStatus.COMPLETED && checkedFiles.add(item.id)) isMissing(item)
        }
    }

    /** Looks at the disk now, and remembers the answer for the row. */
    suspend fun isMissing(item: DownloadItem): Boolean {
        val gone = repository.isFileMissing(item)
        _missing.update { if (gone) it + item.id else it - item.id }
        return gone
    }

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
            upsertJob(GalleryJobProgress(id = jobId, title = "Gallery album"))
            try {
                val pageUrl = GalleryAlbumCrawler.normalizeGalleryUrl(url) ?: url
                val cookies = GalleryAlbumCrawler.mergeCookiesFor(url, pageUrl)
                var folder = folderName?.takeIf { it.isNotBlank() }.orEmpty()
                var queued = 0
                // A site's browser check (Cloudflare) ties its cookie to the browser that passed it.
                val userAgent = withContext(Dispatchers.Default) {
                    runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
                }
                GalleryAlbumCrawler.crawl(
                    galleryUrl = url,
                    cookies = cookies,
                    userAgent = userAgent,
                    onProgress = { phase, done, total ->
                        upsertJob(
                            GalleryJobProgress(
                                id = jobId,
                                title = folder.ifBlank { "Gallery album" },
                                grabDone = done.coerceAtLeast(0),
                                grabTotal = total.coerceAtLeast(0),
                                message = phase,
                            ),
                        )
                    },
                    onMeta = { title, _ -> if (folder.isBlank()) folder = title },
                    onFile = { file ->
                        if (!GalleryAlbumCrawler.isArchiveUrlOrName(file.mediaUrl) &&
                            !GalleryAlbumCrawler.isArchiveUrlOrName(file.fileName)
                        ) {
                            enqueueAlbumFile(
                                file = file,
                                pageUrl = pageUrl,
                                folder = folder.ifBlank { "gallery" },
                                referer = referer,
                                userAgent = userAgent,
                            )
                            queued++
                        }
                    },
                )
                if (queued == 0) throw IOException("No media found on this post")
                // From here on the album's own card tells the rest.
                dismissGalleryJob(jobId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val job = _galleryJobs.value.firstOrNull { it.id == jobId }
                    ?: GalleryJobProgress(id = jobId, title = "Gallery album")
                upsertJob(job.copy(error = e.message?.ifBlank { null } ?: "The post could not be read."))
            }
        }
    }

    private fun enqueueAlbumFile(
        file: GalleryAlbumCrawler.AlbumFile,
        pageUrl: String,
        folder: String,
        referer: String?,
        userAgent: String?,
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
                userAgent = userAgent,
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

    private fun upsertJob(job: GalleryJobProgress) {
        _galleryJobs.update { list ->
            val without = list.filterNot { it.id == job.id }
            listOf(job) + without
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

    private companion object {
        const val KEY_SORT = "sort"
    }
}
