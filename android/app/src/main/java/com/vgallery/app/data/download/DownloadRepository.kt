package com.vgallery.app.data.download

import android.content.Context
import android.net.Uri
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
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
    /** Ids that already received one automatic retry after a transient failure. */
    private val autoRetried = ConcurrentHashMap.newKeySet<String>()

    /** Nothing may change the list before the saved one is in it, or saving would drop that. */
    private val loaded = CompletableDeferred<Unit>()

    /**
     * [_items] is the truth and the queue file follows it. Requests that arrive while a write
     * is running collapse into one, so queueing an album does not rewrite the file per picture.
     */
    private val saveRequests = Channel<Unit>(Channel.CONFLATED)
    private val lastProgressSaveAt = AtomicLong(0L)
    private val slotLock = Any()
    private var runningCount = 0
    @Volatile private var wifiOnly = false

    init {
        scope.launch {
            val raw = store.load()
            val restored = normalizeAfterLoad(raw)
            _items.value = restored
            if (restored != raw) saveRequests.trySend(Unit)
            loaded.complete(Unit)
            pumpQueue()
        }
        scope.launch {
            // A full disk must not crash the app; the next change writes the whole list again.
            for (request in saveRequests) runCatching { store.save(_items.value) }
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

    private fun act(block: suspend () -> Unit) {
        scope.launch {
            loaded.await()
            block()
        }
    }

    private fun find(id: String): DownloadItem? = _items.value.firstOrNull { it.id == id }

    fun enqueue(request: DownloadRequest, allowDuplicate: Boolean = false) {
        act {
            val url = request.url.trim()
            if (url.startsWith("magnet:", ignoreCase = true)) {
                _toast.tryEmit("Torrent / magnet links are not supported")
                return@act
            }
            val mime = request.mimeType
            val fileName = request.fileName?.takeIf { it.isNotBlank() }
                ?: DownloadFileNames.resolve(
                    url = url,
                    contentDisposition = null,
                    mimeType = mime,
                )
            if (!allowDuplicate) {
                val activeDup = _items.value.firstOrNull { existing ->
                    existing.url == url &&
                        existing.status in setOf(
                            DownloadStatus.QUEUED,
                            DownloadStatus.RUNNING,
                            DownloadStatus.PAUSED,
                        )
                }
                if (activeDup != null) {
                    _toast.tryEmit("Already downloading: ${activeDup.fileName}")
                    return@act
                }
                val completedDup = _items.value.firstOrNull {
                    it.url == url && it.status == DownloadStatus.COMPLETED
                }
                if (completedDup != null) {
                    _toast.tryEmit("Already downloaded: ${completedDup.fileName}")
                    return@act
                }
            }
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val category = request.category ?: guessCategory(fileName, mime)
            val item = DownloadItem(
                id = id,
                url = url,
                fileName = fileName,
                mimeType = mime,
                status = DownloadStatus.QUEUED,
                bytesDownloaded = 0L,
                totalBytes = request.contentLength.takeIf { it > 0L } ?: -1L,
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
                subfolder = request.subfolder?.takeIf { it.isNotBlank() },
                format = request.format,
            )
            requestExtras[id] = request.copy(
                url = url,
                fileName = fileName,
                mimeType = mime,
                category = category,
            )
            _items.update { it + item }
            saveRequests.trySend(Unit)
            _toast.tryEmit("Download added: $fileName")
            pumpQueue()
        }
    }

    fun pause(id: String) = act { pauseNow { it.id == id } }

    /** Also used when the app is swiped away. Partials stay on disk, so Resume continues. */
    fun pauseAllRunning() = act { pauseNow { true } }

    fun pauseMany(ids: Set<String>) = act { pauseNow { it.id in ids } }

    private suspend fun pauseNow(which: (DownloadItem) -> Boolean) {
        val targets = _items.value.filter {
            (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED) && which(it)
        }
        if (targets.isEmpty()) return
        val ids = targets.mapTo(HashSet()) { it.id }
        // The list shows PAUSED at once; the engine winds down behind it.
        patchAll {
            if (it.id !in ids || (it.status != DownloadStatus.RUNNING && it.status != DownloadStatus.QUEUED)) it
            else it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
        }
        targets.filter { it.status == DownloadStatus.RUNNING }.forEach { engine.pause(it.id) }
        syncForegroundService()
    }

    /** Resume a paused/failed download from the last saved byte offset (Range when supported). */
    fun resume(id: String) = act {
        requeue { it.id == id && (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) }
    }

    fun resumeMany(ids: Set<String>) = act { requeue { it.id in ids && it.status == DownloadStatus.PAUSED } }

    /** The failed and cancelled ones of [ids]. */
    fun retryMany(ids: Set<String>) = act {
        requeue {
            it.id in ids && (it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED)
        }
    }

    fun resumeAll() = act { requeue { it.status == DownloadStatus.PAUSED } }

    fun retryFailed() = act { requeue { it.status == DownloadStatus.FAILED } }

    /**
     * Start / prioritize a download:
     * - PAUSED / FAILED → resume from saved offset
     * - QUEUED → bump to front of the queue and pump
     */
    fun start(id: String) = act {
        _items.update { list ->
            val item = list.firstOrNull { it.id == id } ?: return@update list
            listOf(item) + (list - item)
        }
        requeue {
            it.id == id && (
                it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED ||
                    it.status == DownloadStatus.QUEUED
                )
        }
    }

    /** Try again after a failure or a cancel, or fetch a finished file once more. */
    fun retry(id: String) = act {
        requeue {
            it.id == id && (
                it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED ||
                    it.status == DownloadStatus.COMPLETED
                )
        }
    }

    /** Puts matching downloads back in the queue, keeping every byte that is already on disk. */
    private fun requeue(which: (DownloadItem) -> Boolean) {
        val targets = _items.value.filter(which)
        if (targets.isEmpty()) return
        val saved = targets.associate { item ->
            if (item.status != DownloadStatus.PAUSED && item.status != DownloadStatus.QUEUED) {
                // A refused download often works again with the browser's current cookies.
                val fresh = runCatching {
                    android.webkit.CookieManager.getInstance().getCookie(item.url)
                }.getOrNull()
                val request = requestFor(item)
                requestExtras[item.id] = request.copy(cookies = fresh?.ifBlank { null } ?: request.cookies)
            }
            val bytes = if (item.status == DownloadStatus.COMPLETED) 0L else partialBytes(item)
            if (bytes <= 0L) engine.deleteWorkDir(item.id)
            item.id to bytes
        }
        patchAll { item ->
            val bytes = saved[item.id]
            if (bytes == null || !which(item)) return@patchAll item
            item.copy(
                status = DownloadStatus.QUEUED,
                bytesDownloaded = bytes,
                // A size the page announced is still right; a finished file may have changed since.
                totalBytes = if (item.status == DownloadStatus.COMPLETED) -1L else item.totalBytes,
                speedBytesPerSec = 0L,
                errorMessage = null,
                localUri = null,
                scheduledAtMs = 0L,
                extracted = false,
                checksumSha256 = null,
            )
        }
        targets.forEach { notifier.cancel(it.id) }
        pumpQueue()
    }

    private fun requestFor(item: DownloadItem): DownloadRequest = requestExtras.getOrPut(item.id) {
        DownloadRequest(
            url = item.url,
            fileName = item.fileName,
            mimeType = item.mimeType,
            userAgent = item.userAgent,
            cookies = item.cookies,
            referer = item.referer,
            category = item.category,
            subfolder = item.subfolder,
            format = item.format,
        )
    }

    fun cancel(id: String) = act {
        // Status first, so the ending job knows it was cancelled and not paused.
        patch(id) { it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L) }
        activeJobs[id]?.cancel()
        engine.cancel(id)
        requestExtras.remove(id)
        notifier.cancel(id)
        syncForegroundService()
    }

    fun delete(id: String, deleteFromStorage: Boolean = false) {
        deleteMany(listOf(id), deleteFromStorage)
    }

    fun deleteMany(ids: Collection<String>, deleteFromStorage: Boolean = false) {
        if (ids.isEmpty()) return
        act {
            val idSet = ids.toSet()
            val targets = _items.value.filter { it.id in idSet }
            _items.update { list -> list.filterNot { it.id in idSet } }
            saveRequests.trySend(Unit)
            targets.forEach { item ->
                activeJobs[item.id]?.cancel()
                engine.cancel(item.id)
                requestExtras.remove(item.id)
                notifier.cancel(item.id)
                if (deleteFromStorage) {
                    engine.deletePublishedFile(item.localUri)
                }
            }
            pumpQueue()
        }
    }

    fun clearCompleted(deleteFromStorage: Boolean = false) {
        deleteMany(
            _items.value.filter { it.status == DownloadStatus.COMPLETED }.map { it.id },
            deleteFromStorage,
        )
    }

    /** Marks a completed archive as extracted (after the user used the system file manager). */
    fun markExtracted(id: String, extracted: Boolean = true) = act {
        patch(id) { it.copy(extracted = extracted) }
    }

    /** True when a finished download's file is no longer on the phone. */
    suspend fun isFileMissing(item: DownloadItem): Boolean = withContext(Dispatchers.IO) {
        item.status == DownloadStatus.COMPLETED && item.localUri?.let(engine::isFileMissing) != false
    }

    fun workDirFor(id: String) = engine.workDir(id)

    fun rename(id: String, newName: String) = act {
        val trimmed = newName.trim()
        if (trimmed.isNotBlank()) {
            patch(id) { it.copy(fileName = trimmed, category = guessCategory(trimmed, it.mimeType)) }
        }
    }

    fun setCategory(id: String, category: DownloadCategory) = act {
        patch(id) { it.copy(category = category) }
    }

    fun schedule(id: String, atMs: Long) = act {
        patch(id) {
            it.copy(
                scheduledAtMs = atMs.coerceAtLeast(0L),
                status = if (it.status == DownloadStatus.RUNNING) it.status else DownloadStatus.QUEUED,
            )
        }
        pumpQueue()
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

    private fun pumpQueue() {
        if (wifiOnly && !network.isUnmetered()) {
            return
        }
        if (!network.hasNetwork()) return
        val now = System.currentTimeMillis()
        val started = synchronized(slotLock) {
            var claimed = emptyList<DownloadItem>()
            _items.update { list ->
                val (next, batch) = claimQueued(list, MAX_CONCURRENT - runningCount, now)
                claimed = batch
                next
            }
            runningCount += claimed.size
            claimed
        }
        if (started.isEmpty()) return
        saveRequests.trySend(Unit)
        syncForegroundService()
        started.forEach(::launchDownload)
    }

    private fun launchDownload(item: DownloadItem) {
        scope.launch {
            val job = coroutineContext[Job]!!
            try {
                // A quick pause and resume: let the first run let go of the part file.
                activeJobs.put(item.id, job)?.join()
                if (find(item.id)?.status != DownloadStatus.RUNNING) return@launch
                notifier.cancel(item.id)
                runDownload(item.id)
            } finally {
                activeJobs.remove(item.id, job)
                synchronized(slotLock) { runningCount = (runningCount - 1).coerceAtLeast(0) }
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

    private suspend fun runDownload(id: String) {
        val snapshot = find(id) ?: return
        val request = requestFor(snapshot)
        val job = coroutineContext[Job]
        // Only the run that owns the download may say how it ended: a pause, cancel or newer
        // run has already set the status it wants.
        fun ended(transform: (DownloadItem) -> DownloadItem): DownloadItem? {
            if (activeJobs[id] !== job) return null
            patch(id) { if (it.status == DownloadStatus.RUNNING) transform(it) else it }
            return find(id)
        }
        fun paused() {
            val bytes = partialBytes(snapshot.copy(bytesDownloaded = find(id)?.bytesDownloaded ?: 0L))
            if (activeJobs[id] !== job) return
            patch(id) {
                when (it.status) {
                    DownloadStatus.RUNNING, DownloadStatus.PAUSED -> it.copy(
                        status = DownloadStatus.PAUSED,
                        bytesDownloaded = bytes,
                        speedBytesPerSec = 0L,
                    )
                    else -> it
                }
            }
            find(id)?.takeIf { it.status == DownloadStatus.PAUSED }?.let(notifier::notifyPaused)
        }
        fun failed(error: Exception) {
            val failure = describeFailure(error)
            val item = ended {
                it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = failure.text,
                    speedBytesPerSec = 0L,
                )
            }
            if (item?.status != DownloadStatus.FAILED) return
            if (failure.retryNow && autoRetried.add(id)) {
                act {
                    delay(2_000L)
                    requeue { it.id == id && it.status == DownloadStatus.FAILED }
                }
            } else {
                notifier.notifyFailed(item)
            }
        }
        try {
            // The key is only kept for the session; without it the saved file would be encrypted.
            if (request.megaKeyB64 == null && isMegaCdn(request.url)) {
                throw IllegalStateException("This MEGA link has expired. Add it again from its page.")
            }
            val meter = ProgressMeter()
            val onProgress: DownloadProgressCallback = { bytes, total, speed ->
                val now = System.currentTimeMillis()
                meter.tick(bytes, total, speed, now)?.let { shown ->
                    // No suspension here: the engine calls this from its worker threads.
                    _items.update { list ->
                        list.map { item ->
                            // A late tick must not put a speed back on a paused download.
                            if (item.id != id || item.status != DownloadStatus.RUNNING) {
                                item
                            } else {
                                item.copy(
                                    bytesDownloaded = bytes,
                                    totalBytes = if (total > 0L) total else item.totalBytes,
                                    speedBytesPerSec = shown,
                                    updatedAt = now,
                                )
                            }
                        }
                    }
                    // The part files hold the real offset; this only keeps the shown one fresh.
                    val last = lastProgressSaveAt.get()
                    if (now - last >= PROGRESS_SAVE_MS && lastProgressSaveAt.compareAndSet(last, now)) {
                        saveRequests.trySend(Unit)
                    }
                }
            }
            val localUri = engine.download(
                item = snapshot,
                request = request,
                onProgress = onProgress,
                onMetaResolved = { name, mime ->
                    patch(id) {
                        it.copy(
                            fileName = name,
                            mimeType = mime ?: it.mimeType,
                            category = guessCategory(name, mime ?: it.mimeType),
                        )
                    }
                },
            )
            engine.deleteWorkDir(id)
            requestExtras.remove(id)
            autoRetried.remove(id)
            patch(id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    localUri = localUri,
                    bytesDownloaded = if (it.totalBytes > 0L) it.totalBytes else it.bytesDownloaded,
                    speedBytesPerSec = 0L,
                    errorMessage = null,
                )
            }
            find(id)?.let(notifier::notifyCompleted)
        } catch (e: CancellationException) {
            // A pause, or the process stopping the work: the part files stay for a resume.
            paused()
        } catch (e: Exception) {
            failed(e)
        }
    }

    private fun isMegaCdn(url: String): Boolean = runCatching {
        URI(url).host.orEmpty().lowercase().endsWith(".userstorage.mega.co.nz")
    }.getOrDefault(false)

    private fun partialBytes(item: DownloadItem): Long = engine.savedBytes(item.id) ?: item.bytesDownloaded

    private fun patch(id: String, transform: (DownloadItem) -> DownloadItem) =
        patchAll { if (it.id == id) transform(it) else it }

    private fun patchAll(transform: (DownloadItem) -> DownloadItem) {
        val now = System.currentTimeMillis()
        _items.update { list ->
            list.map { item ->
                val next = transform(item)
                if (next == item) item else next.copy(updatedAt = now)
            }
        }
        saveRequests.trySend(Unit)
    }

    private fun normalizeAfterLoad(items: List<DownloadItem>): List<DownloadItem> {
        val now = System.currentTimeMillis()
        return items.map { item ->
            when (item.status) {
                // Process death / cold start: treat in-flight work as paused at the on-disk offset.
                DownloadStatus.RUNNING -> {
                    val bytes = partialBytes(item)
                    item.copy(
                        status = DownloadStatus.PAUSED,
                        bytesDownloaded = bytes,
                        speedBytesPerSec = 0L,
                        updatedAt = now,
                    )
                }
                else -> item
            }
        }
    }

    private companion object {
        const val MAX_CONCURRENT = 4
        const val PROGRESS_SAVE_MS = 5_000L
    }
}