package com.vgallery.app.data.download

import com.vgallery.app.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class DownloadRepository @Inject constructor(
    private val store: DownloadStore,
    private val engine: ParallelDownloadEngine,
    @ApplicationScope private val scope: CoroutineScope,
) {

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val requestExtras = ConcurrentHashMap<String, DownloadRequest>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val lastPersistAt = ConcurrentHashMap<String, AtomicLong>()
    private val scheduleMutex = Mutex()
    private var runningCount = 0

    init {
        scope.launch {
            val raw = store.load()
            val loaded = normalizeAfterLoad(raw)
            _items.value = loaded
            if (loaded != raw) store.save(loaded)
            pumpQueue()
        }
    }

    fun enqueue(request: DownloadRequest) {
        scope.launch {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val fileName = request.fileName?.takeIf { it.isNotBlank() }
                ?: fileNameFromUrl(request.url)
            val item = DownloadItem(
                id = id,
                url = request.url,
                fileName = fileName,
                mimeType = request.mimeType,
                status = DownloadStatus.QUEUED,
                bytesDownloaded = 0L,
                totalBytes = -1L,
                speedBytesPerSec = 0L,
                errorMessage = null,
                localUri = null,
                createdAt = now,
                updatedAt = now,
            )
            requestExtras[id] = request
            _items.value = store.append(item)
            pumpQueue()
        }
    }

    fun pause(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            if (current.status != DownloadStatus.RUNNING && current.status != DownloadStatus.QUEUED) return@launch
            if (current.status == DownloadStatus.QUEUED) {
                patch(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
                return@launch
            }
            engine.pause(id)
        }
    }

    fun resume(id: String) {
        scope.launch {
            val current = _items.value.firstOrNull { it.id == id } ?: return@launch
            if (current.status != DownloadStatus.PAUSED && current.status != DownloadStatus.FAILED) return@launch
            patch(id) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    errorMessage = null,
                    speedBytesPerSec = 0L,
                )
            }
            pumpQueue()
        }
    }

    fun cancel(id: String) {
        scope.launch {
            activeJobs.remove(id)?.cancel()
            engine.cancel(id)
            requestExtras.remove(id)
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
            engine.deleteWorkDir(id)
            patch(id) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    bytesDownloaded = 0L,
                    totalBytes = -1L,
                    speedBytesPerSec = 0L,
                    errorMessage = null,
                    localUri = null,
                )
            }
            pumpQueue()
        }
    }

    fun delete(id: String) {
        scope.launch {
            activeJobs.remove(id)?.cancel()
            engine.cancel(id)
            requestExtras.remove(id)
            _items.value = store.remove(id)
            pumpQueue()
        }
    }

    fun clearCompleted() {
        scope.launch {
            _items.value = store.removeAll { it.status == DownloadStatus.COMPLETED }
        }
    }

    fun workDirFor(id: String) = engine.workDir(id)

    private suspend fun pumpQueue() {
        val toStart = scheduleMutex.withLock {
            buildList {
                while (runningCount + size < MAX_CONCURRENT) {
                    val index = _items.value.indexOfFirst { it.status == DownloadStatus.QUEUED }
                    if (index < 0) break
                    val next = _items.value[index]
                    val now = System.currentTimeMillis()
                    val list = _items.value.toMutableList()
                    list[index] = next.copy(status = DownloadStatus.RUNNING, updatedAt = now)
                    _items.value = list
                    add(next)
                }
            }.also { batch ->
                if (batch.isNotEmpty()) runningCount += batch.size
            }
        }
        if (toStart.isEmpty()) return
        store.save(_items.value)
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
                )
                activeJobs[item.id] = coroutineContext[Job]!!
                runDownload(item.id, request)
            } finally {
                activeJobs.remove(item.id)
                scheduleMutex.withLock {
                    runningCount = (runningCount - 1).coerceAtLeast(0)
                }
                pumpQueue()
            }
        }
    }

    private suspend fun runDownload(id: String, request: DownloadRequest) {
        val snapshot = _items.value.firstOrNull { it.id == id } ?: return
        try {
            val localUri = engine.download(
                item = snapshot,
                request = request,
                onProgress = { bytes, total, speed ->
                    // Memory-first progress; throttle disk writes so large downloads stay light.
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
                    val last = lastPersistAt.getOrPut(id) { AtomicLong(0L) }
                    if (now - last.get() >= PERSIST_THROTTLE_MS) {
                        last.set(now)
                        scope.launch {
                            val snap = _items.value.firstOrNull { it.id == id } ?: return@launch
                            store.replace(id, snap)
                        }
                    }
                },
            )
            lastPersistAt.remove(id)
            engine.deleteWorkDir(id)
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
        } catch (e: CancellationException) {
            val latest = _items.value.firstOrNull { it.id == id }
            if (latest?.status == DownloadStatus.CANCELLED) return
            val bytes = partialBytes(id, snapshot)
            patch(id) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    bytesDownloaded = bytes,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        } catch (e: IOException) {
            patch(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = e.message?.takeIf { msg -> msg.isNotBlank() }
                        ?: "The download failed.",
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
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
            when (item.status) {
                DownloadStatus.RUNNING -> item.copy(
                    status = DownloadStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    updatedAt = now,
                )
                DownloadStatus.QUEUED -> item
                else -> item
            }
        }
    }

    private fun fileNameFromUrl(url: String): String {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        val name = path.substringAfterLast('/').takeIf { it.isNotBlank() }
        return name ?: "download"
    }

    private companion object {
        const val MAX_CONCURRENT = 3
        const val PERSIST_THROTTLE_MS = 500L
    }
}