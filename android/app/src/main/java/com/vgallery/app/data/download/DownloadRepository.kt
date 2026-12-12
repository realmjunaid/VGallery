package com.vgallery.app.data.download

import android.content.Context
import android.net.Uri
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DownloadStore,
    private val engine: ParallelDownloadEngine,
    private val torrentEngine: TorrentEngine,
    private val network: DownloadNetwork,
    private val notifier: DownloadNotifier,
    private val preferences: AppPreferences,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private val requestExtras = ConcurrentHashMap<String, DownloadRequest>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val lastPersistAt = ConcurrentHashMap<String, AtomicLong>()
    /** Ids that already received one automatic retry after a transient HTTP failure. */
    private val autoRetried = ConcurrentHashMap.newKeySet<String>()
    private val scheduleMutex = Mutex()
    private var runningCount = 0
    @Volatile private var wifiOnly = false

    init {
        scope.launch {
            val raw = store.load()
            val loaded = normalizeAfterLoad(raw)
            _items.value = loaded
            if (loaded != raw) store.save(loaded)
            pumpQueue()
        }
        scope.launch {
            preferences.downloadWifiOnly.collect { wifiOnly = it }
        }
        scope.launch {
            preferences.downloadSpeedLimitKbps.collect { engine.setSpeedLimitKbps(it) }
        }
        scope.launch {
            while (isActive) {
                delay(30_000L)
                pumpQueue()
            }
        }
    }

    fun enqueue(request: DownloadRequest, allowDuplicate: Boolean = false) {
        scope.launch {
            val torrent = isTorrentFileUrl(request.url, request.mimeType, request.fileName) ||
                request.category == DownloadCategory.TORRENT
            val mime = when {
                torrent && request.mimeType.isNullOrBlank() -> "application/x-bittorrent"
                else -> request.mimeType
            }
            val fileName = request.fileName?.takeIf { it.isNotBlank() }
                ?: when {
                    isMagnetUrl(request.url) ->
                        DownloadFileNames.magnetDisplayName(request.url) ?: "Torrent download"
                    else -> DownloadFileNames.resolve(
                        url = request.url,
                        contentDisposition = null,
                        mimeType = mime,
                    )
                }
            if (!allowDuplicate) {
                val activeDup = _items.value.firstOrNull { existing ->
                    existing.url == request.url &&
                        existing.status in setOf(
                            DownloadStatus.QUEUED,
                            DownloadStatus.RUNNING,
                            DownloadStatus.PAUSED,
                        )
                }
                if (activeDup != null) {
                    _toast.tryEmit("Already downloading: ${activeDup.fileName}")
                    return@launch
                }
                val completedDup = _items.value.firstOrNull {
                    it.url == request.url && it.status == DownloadStatus.COMPLETED
                }
                if (completedDup != null) {
                    _toast.tryEmit("Already downloaded: ${completedDup.fileName}")
                    return@launch
                }
            }
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val category = when {
                torrent -> DownloadCategory.TORRENT
                else -> request.category ?: guessCategory(fileName, mime)
            }
            val item = DownloadItem(
                id = id,
                url = request.url,
                fileName = fileName,
                mimeType = mime,
                status = DownloadStatus.QUEUED,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBytesPerSec = 0L,
                errorMessage = null,
                localUri = null,
                createdAt = now,
                updatedAt = now,
                category = category,
                scheduledAtMs = request.scheduledAtMs,
                userAgent = request.userAgent,
                cookies = request.cookies,
                referer = request.referer,
            )
            requestExtras[id] = request.copy(
                fileName = fileName,
                mimeType = mime,
                category = category,
            )
            _items.value = store.append(item)
            notifier.notifyProgress(item)
            _toast.tryEmit(
                if (torrent) "Torrent added: $fileName" else "Download added: $fileName",
            )
            pumpQueue()
        }
    }

    fun pause(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            if (current.status != DownloadStatus.RUNNING && current.status != DownloadStatus.QUEUED) return@launch
            // Optimistic UI: flip to PAUSED immediately; engine keeps partials for resume.
            val bytes = if (current.status == DownloadStatus.RUNNING) {
                partialBytes(id, current)
            } else {
                current.bytesDownloaded
            }
            patch(id) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    bytesDownloaded = bytes,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            if (current.status == DownloadStatus.RUNNING) {
                if (current.isTorrentDownload()) torrentEngine.pause(id) else engine.pause(id)
            }
            syncForegroundService()
        }
    }

    /**
     * Used when the user fully closes the app (recents swipe / task removed).
     * Partials stay on disk so Resume continues from the saved offset.
     */
    fun pauseAllRunning() {
        scope.launch {
            val running = _items.value.filter {
                it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED
            }
            running.forEach { item ->
                val bytes = partialBytes(item.id, item)
                patch(item.id) {
                    it.copy(
                        status = DownloadStatus.PAUSED,
                        bytesDownloaded = bytes,
                        speedBytesPerSec = 0L,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
                if (item.status == DownloadStatus.RUNNING) {
                    if (item.isTorrentDownload()) torrentEngine.pause(item.id) else engine.pause(item.id)
                }
            }
            store.save(_items.value)
            syncForegroundService()
        }
    }

    /** Resume a paused/failed download from the last saved byte offset (Range when supported). */
    fun resume(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            if (current.status != DownloadStatus.PAUSED && current.status != DownloadStatus.FAILED) return@launch
            // Keep request extras warm so cookies/UA survive pause → resume in-process.
            requestExtras.getOrPut(id) {
                DownloadRequest(
                    url = current.url,
                    fileName = current.fileName,
                    mimeType = current.mimeType,
                    userAgent = current.userAgent,
                    cookies = current.cookies,
                    referer = current.referer,
                )
            }
            patch(id) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    errorMessage = null,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            pumpQueue()
        }
    }

    /**
     * Start / prioritize a download:
     * - PAUSED / FAILED → resume from saved offset
     * - QUEUED → bump to front of the queue and pump
     */
    fun start(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            when (current.status) {
                DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                    // Same as resume(): restore cookies/UA from the persisted item so
                    // sites that need them do not 403 after cold-start / process death.
                    requestExtras.getOrPut(id) {
                        DownloadRequest(
                            url = current.url,
                            fileName = current.fileName,
                            mimeType = current.mimeType,
                            userAgent = current.userAgent,
                            cookies = current.cookies,
                            referer = current.referer,
                        )
                    }
                    patch(id) {
                        it.copy(
                            status = DownloadStatus.QUEUED,
                            errorMessage = null,
                            speedBytesPerSec = 0L,
                            updatedAt = System.currentTimeMillis(),
                        )
                    }
                    // Prefer this id next.
                    prioritizeQueued(id)
                    pumpQueue()
                }
                DownloadStatus.QUEUED -> {
                    prioritizeQueued(id)
                    store.save(_items.value)
                    pumpQueue()
                }
                else -> Unit
            }
        }
    }

    private fun prioritizeQueued(id: String) {
        val list = _items.value.toMutableList()
        val index = list.indexOfFirst { it.id == id && it.status == DownloadStatus.QUEUED }
        if (index <= 0) return
        val item = list.removeAt(index)
        list.add(0, item)
        _items.value = list
    }

    fun cancel(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id }
            activeJobs.remove(id)?.cancel()
            if (current?.isTorrentDownload() == true) torrentEngine.cancel(id) else engine.cancel(id)
            requestExtras.remove(id)
            notifier.cancel(id)
            patch(id) {
                it.copy(
                    status = DownloadStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        }
    }

    fun retry(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            if (current.status != DownloadStatus.FAILED && current.status != DownloadStatus.CANCELLED) return@launch
            // Smart 403 retry: refresh cookies from CookieManager when available.
            val extras = requestExtras[id]
            val freshCookies = runCatching {
                android.webkit.CookieManager.getInstance().getCookie(current.url)
            }.getOrNull()
            if (extras != null && !freshCookies.isNullOrBlank()) {
                requestExtras[id] = extras.copy(cookies = freshCookies)
            } else if (extras == null) {
                requestExtras[id] = DownloadRequest(
                    url = current.url,
                    fileName = current.fileName,
                    mimeType = current.mimeType,
                    userAgent = current.userAgent,
                    cookies = freshCookies,
                    referer = current.referer,
                )
            }
            // Resume from partial when possible — never wipe a good .part and restart at 0%.
            val partial = partialBytes(id, current)
            val canResume = partial > 0L
            if (!canResume) {
                engine.deleteWorkDir(id)
            }
            patch(id) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    bytesDownloaded = if (canResume) partial else 0L,
                    totalBytes = if (canResume && it.totalBytes > 0L) it.totalBytes else -1L,
                    speedBytesPerSec = 0L,
                    errorMessage = null,
                    localUri = null,
                    scheduledAtMs = 0L,
                )
            }
            pumpQueue()
        }
    }

    fun delete(id: String, deleteFromStorage: Boolean = false) {
        deleteMany(listOf(id), deleteFromStorage)
    }

    fun deleteMany(ids: Collection<String>, deleteFromStorage: Boolean = false) {
        if (ids.isEmpty()) return
        scope.launch {
            val idSet = ids.toSet()
            val targets = _items.value.filter { it.id in idSet }
            targets.forEach { item ->
                activeJobs.remove(item.id)?.cancel()
                if (item.isTorrentDownload()) torrentEngine.cancel(item.id) else engine.cancel(item.id)
                requestExtras.remove(item.id)
                notifier.cancel(item.id)
                if (deleteFromStorage) {
                    engine.deletePublishedFile(item.localUri)
                }
            }
            _items.value = store.removeAll { it.id in idSet }
            pumpQueue()
        }
    }

    fun clearCompleted(deleteFromStorage: Boolean = false) {
        scope.launch {
            val completed = _items.value.filter { it.status == DownloadStatus.COMPLETED }
            if (deleteFromStorage) {
                completed.forEach { engine.deletePublishedFile(it.localUri) }
            }
            completed.forEach {
                requestExtras.remove(it.id)
                engine.deleteWorkDir(it.id)
            }
            _items.value = store.removeAll { it.status == DownloadStatus.COMPLETED }
        }
    }

    /** Marks a completed archive as extracted (after the user used the system file manager). */
    fun markExtracted(id: String, extracted: Boolean = true) {
        scope.launch {
            patch(id) {
                it.copy(
                    extracted = extracted,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        }
    }

    fun workDirFor(id: String) = engine.workDir(id)

    fun rename(id: String, newName: String) {
        scope.launch {
            val trimmed = newName.trim()
            if (trimmed.isBlank()) return@launch
            patch(id) { it.copy(fileName = trimmed, category = guessCategory(trimmed, it.mimeType)) }
        }
    }

    fun setCategory(id: String, category: DownloadCategory) {
        scope.launch { patch(id) { it.copy(category = category) } }
    }

    fun schedule(id: String, atMs: Long) {
        scope.launch {
            patch(id) {
                it.copy(
                    scheduledAtMs = atMs.coerceAtLeast(0L),
                    status = if (it.status == DownloadStatus.RUNNING) it.status else DownloadStatus.QUEUED,
                    errorMessage = if (atMs > System.currentTimeMillis()) "Scheduled" else it.errorMessage,
                )
            }
            pumpQueue()
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        scope.launch {
            preferences.setDownloadWifiOnly(enabled)
            wifiOnly = enabled
            // Turning Wi‑Fi-only on must stop cellular in-flight work, not only block new starts.
            if (enabled && !network.isUnmetered()) {
                _items.value
                    .filter { it.status == DownloadStatus.RUNNING }
                    .forEach { pause(it.id) }
            }
            pumpQueue()
        }
    }

    fun setSpeedLimitKbps(kbps: Int) {
        scope.launch {
            preferences.setDownloadSpeedLimitKbps(kbps)
            engine.setSpeedLimitKbps(kbps)
        }
    }

    suspend fun wifiOnlyEnabled(): Boolean = preferences.downloadWifiOnly.first()

    suspend fun speedLimitKbps(): Int = preferences.downloadSpeedLimitKbps.first()

    fun storageBytesUsed(): Long = _items.value
        .filter { it.status == DownloadStatus.COMPLETED }
        .sumOf { item ->
            when {
                item.totalBytes > 0L -> item.totalBytes
                item.bytesDownloaded > 0L -> item.bytesDownloaded
                else -> 0L
            }
        }

    fun verifyChecksum(id: String) {
        scope.launch {
            val item = _items.value.firstOrNull { it.id == id } ?: return@launch
            val uriString = item.localUri ?: run {
                _toast.tryEmit("No file to verify")
                return@launch
            }
            val digest = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = Uri.parse(uriString)
                    val md = MessageDigest.getInstance("SHA-256")
                    val stream = when (uri.scheme?.lowercase()) {
                        "content" -> engine.openInputStream(uri)
                        "file" -> uri.path?.let { java.io.File(it).inputStream() }
                        else -> null
                    } ?: return@runCatching null
                    stream.use { input ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            md.update(buf, 0, n)
                        }
                    }
                    md.digest().joinToString("") { b -> "%02x".format(b) }
                }.getOrNull()
            }
            if (digest == null) {
                _toast.tryEmit("Could not verify file")
                return@launch
            }
            patch(id) { it.copy(checksumSha256 = digest) }
            _toast.tryEmit("SHA-256 ready")
        }
    }

    private suspend fun pumpQueue() {
        if (wifiOnly && !network.isUnmetered()) {
            return
        }
        if (!network.hasNetwork()) return
        val now = System.currentTimeMillis()
        val toStart = scheduleMutex.withLock {
            buildList {
                while (runningCount + size < MAX_CONCURRENT) {
                    val index = _items.value.indexOfFirst { item ->
                        item.status == DownloadStatus.QUEUED && item.scheduledAtMs <= now
                    }
                    if (index < 0) break
                    val next = _items.value[index]
                    val list = _items.value.toMutableList()
                    list[index] = next.copy(
                        status = DownloadStatus.RUNNING,
                        errorMessage = null,
                        updatedAt = now,
                    )
                    _items.value = list
                    add(next)
                }
            }.also { batch ->
                if (batch.isNotEmpty()) runningCount += batch.size
            }
        }
        if (toStart.isEmpty()) return
        store.save(_items.value)
        syncForegroundService()
        toStart.forEach { item -> launchDownload(item) }
    }

    private fun launchDownload(item: DownloadItem) {
        scope.launch {
            try {
                val latest = _items.value.firstOrNull { it.id == item.id } ?: return@launch
                if (latest.status != DownloadStatus.RUNNING) return@launch
                val request = requestExtras[item.id] ?: DownloadRequest(
                    url = latest.url,
                    fileName = latest.fileName,
                    mimeType = latest.mimeType,
                    userAgent = latest.userAgent,
                    cookies = latest.cookies,
                    referer = latest.referer,
                ).also { requestExtras[item.id] = it }
                activeJobs[item.id] = coroutineContext[Job]!!
                syncForegroundService()
                runDownload(item.id, request)
            } finally {
                activeJobs.remove(item.id)
                scheduleMutex.withLock {
                    runningCount = (runningCount - 1).coerceAtLeast(0)
                }
                syncForegroundService()
                pumpQueue()
            }
        }
    }

    private fun syncForegroundService() {
        val keepAlive = _items.value.any {
            it.status == DownloadStatus.RUNNING
        } || runningCount > 0
        if (keepAlive) {
            DownloadForegroundService.ensureStarted(context)
        } else {
            DownloadForegroundService.stop(context)
        }
    }

    private suspend fun runDownload(id: String, request: DownloadRequest) {
        val snapshot = _items.value.firstOrNull { it.id == id } ?: return
        val torrent = snapshot.isTorrentDownload() ||
            isTorrentFileUrl(request.url, request.mimeType, request.fileName)
        try {
            val onProgress: DownloadProgressCallback = { bytes, total, speed ->
                val now = System.currentTimeMillis()
                val updated = _items.value.map { item ->
                    if (item.id != id) item
                    else item.copy(
                        bytesDownloaded = bytes,
                        totalBytes = if (total > 0L) total else item.totalBytes,
                        speedBytesPerSec = speed,
                        updatedAt = now,
                    )
                }
                _items.value = updated
                updated.firstOrNull { it.id == id }?.let { notifier.notifyProgress(it) }
                val last = lastPersistAt.getOrPut(id) { AtomicLong(0L) }
                if (now - last.get() >= PERSIST_THROTTLE_MS) {
                    last.set(now)
                    scope.launch {
                        val snap = _items.value.firstOrNull { it.id == id } ?: return@launch
                        store.replace(id, snap)
                    }
                }
            }
            val onMeta: (String, String?) -> Unit = { name, mime ->
                scope.launch {
                    patch(id) {
                        it.copy(
                            fileName = name,
                            mimeType = mime ?: it.mimeType,
                            category = if (torrent) {
                                DownloadCategory.TORRENT
                            } else {
                                guessCategory(name, mime ?: it.mimeType)
                            },
                        )
                    }
                }
            }
            val localUri = if (torrent) {
                val path = torrentEngine.download(
                    id = id,
                    sourceUrl = request.url,
                    suggestedName = request.fileName ?: snapshot.fileName,
                    onProgress = onProgress,
                    onMetaResolved = onMeta,
                )
                // Prefer file:// so open/share works without MediaStore for torrent payloads.
                Uri.fromFile(java.io.File(path)).toString()
            } else {
                engine.download(
                    item = snapshot,
                    request = request,
                    onProgress = onProgress,
                    onMetaResolved = onMeta,
                )
            }
            lastPersistAt.remove(id)
            if (!torrent) engine.deleteWorkDir(id)
            requestExtras.remove(id)
            patch(id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    localUri = localUri,
                    bytesDownloaded = if (it.totalBytes > 0L) it.totalBytes else it.bytesDownloaded,
                    speedBytesPerSec = 0L,
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            _items.value.firstOrNull { it.id == id }?.let { notifier.notifyCompleted(it) }
        } catch (e: ParallelDownloadEngine.PauseRequestedException) {
            val bytes = partialBytes(id, snapshot)
            patch(id) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    bytesDownloaded = bytes,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            _items.value.firstOrNull { it.id == id }?.let { notifier.notifyProgress(it) }
        } catch (e: CancellationException) {
            val latest = _items.value.firstOrNull { it.id == id }
            if (latest?.status == DownloadStatus.CANCELLED) {
                notifier.cancel(id)
                return
            }
            val bytes = partialBytes(id, snapshot)
            patch(id) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    bytesDownloaded = bytes,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            _items.value.firstOrNull { it.id == id }?.let { notifier.notifyProgress(it) }
        } catch (e: IOException) {
            val msg = e.message.orEmpty()
            val soft403 = msg.contains("403") || msg.contains("Forbidden", ignoreCase = true)
            val diskFull = msg.contains("ENOSPC", ignoreCase = true) ||
                msg.contains("No space", ignoreCase = true)
            patch(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = when {
                        soft403 -> "Blocked (403). Retry refreshes cookies from the browser."
                        diskFull -> "Storage full. Free space and retry."
                        else -> e.message?.takeIf { m -> m.isNotBlank() } ?: "The download failed."
                    },
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            notifier.cancel(id)
            // One soft auto-retry for transient HTTP failures (not torrents / 403 / disk).
            if (!torrent && !soft403 && !diskFull && autoRetried.add(id)) {
                scope.launch {
                    delay(2_000L)
                    val latest = _items.value.firstOrNull { it.id == id } ?: return@launch
                    if (latest.status == DownloadStatus.FAILED) retry(id)
                }
            }
        } catch (e: Exception) {
            patch(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = e.message?.takeIf { msg -> msg.isNotBlank() }
                        ?: "The download failed.",
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            notifier.cancel(id)
        } catch (e: Throwable) {
            // Native torrent / JNI failures are often LinkageError, not Exception.
            patch(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = e.message?.takeIf { msg -> msg.isNotBlank() }
                        ?: "Torrent engine failed on this device.",
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
            notifier.cancel(id)
        }
    }

    private fun partialBytes(id: String, item: DownloadItem): Long {
        val temp = java.io.File(engine.workDir(id), ParallelDownloadEngine.TEMP_FILE_NAME)
        return when {
            temp.isFile -> temp.length()
            else -> item.bytesDownloaded
        }
    }

    private suspend fun patch(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.value = store.update(id) { current ->
            val next = transform(current)
            if (next.updatedAt == current.updatedAt) {
                next.copy(updatedAt = System.currentTimeMillis())
            } else {
                next
            }
        }
    }

    private fun normalizeAfterLoad(items: List<DownloadItem>): List<DownloadItem> {
        val now = System.currentTimeMillis()
        return items.map { item ->
            // Warm in-memory extras from disk so resume keeps original CDN session headers.
            if (item.status != DownloadStatus.COMPLETED && item.status != DownloadStatus.CANCELLED) {
                requestExtras[item.id] = DownloadRequest(
                    url = item.url,
                    fileName = item.fileName,
                    mimeType = item.mimeType,
                    userAgent = item.userAgent,
                    cookies = item.cookies,
                    referer = item.referer,
                    scheduledAtMs = item.scheduledAtMs,
                    category = item.category,
                )
            }
            when (item.status) {
                // Process death / cold start: treat in-flight work as paused at the on-disk offset.
                DownloadStatus.RUNNING -> {
                    val bytes = partialBytes(item.id, item)
                    item.copy(
                        status = DownloadStatus.PAUSED,
                        bytesDownloaded = bytes,
                        speedBytesPerSec = 0L,
                        updatedAt = now,
                    )
                }
                DownloadStatus.QUEUED -> item
                else -> item
            }
        }
    }


    private companion object {
        const val MAX_CONCURRENT = 4
        const val PERSIST_THROTTLE_MS = 500L
    }
}