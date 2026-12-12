package com.vgallery.app.data.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val mutex = Mutex()
    private val queueFile: File
        get() = File(context.filesDir, QUEUE_FILE_NAME)

    suspend fun load(): List<DownloadItem> = mutex.withLock {
        readQueueFile()
    }

    suspend fun save(items: List<DownloadItem>) = mutex.withLock {
        writeQueueFile(items)
    }

    suspend fun update(
        id: String,
        transform: (DownloadItem) -> DownloadItem,
    ): List<DownloadItem> = mutex.withLock {
        val updated = readQueueFile().map { if (it.id == id) transform(it) else it }
        writeQueueFile(updated)
        updated
    }

    suspend fun replace(id: String, item: DownloadItem): List<DownloadItem> = mutex.withLock {
        val updated = readQueueFile().map { if (it.id == id) item else it }
        writeQueueFile(updated)
        updated
    }

    suspend fun append(item: DownloadItem): List<DownloadItem> = mutex.withLock {
        val updated = readQueueFile() + item
        writeQueueFile(updated)
        updated
    }

    suspend fun remove(id: String): List<DownloadItem> = mutex.withLock {
        val updated = readQueueFile().filterNot { it.id == id }
        writeQueueFile(updated)
        updated
    }

    suspend fun removeAll(predicate: (DownloadItem) -> Boolean): List<DownloadItem> = mutex.withLock {
        val updated = readQueueFile().filterNot(predicate)
        writeQueueFile(updated)
        updated
    }

    private fun readQueueFile(): List<DownloadItem> {
        val file = queueFile
        if (!file.isFile) return emptyList()
        return runCatching {
            val text = file.readText()
            if (text.isBlank()) emptyList()
            else decodeItems(JSONArray(text))
        }.getOrElse { emptyList() }
    }

    private fun writeQueueFile(items: List<DownloadItem>) {
        queueFile.parentFile?.mkdirs()
        val json = JSONArray()
        items.forEach { json.put(encodeItem(it)) }
        queueFile.writeText(json.toString())
    }

    private companion object {
        const val QUEUE_FILE_NAME = "downloads_queue.json"

        fun encodeItem(item: DownloadItem): JSONObject = JSONObject().apply {
            put("id", item.id)
            put("url", item.url)
            put("fileName", item.fileName)
            put("mimeType", item.mimeType)
            put("status", item.status.name)
            put("bytesDownloaded", item.bytesDownloaded)
            put("totalBytes", item.totalBytes)
            put("speedBytesPerSec", item.speedBytesPerSec)
            put("errorMessage", item.errorMessage)
            put("localUri", item.localUri)
            put("createdAt", item.createdAt)
            put("updatedAt", item.updatedAt)
        }

        fun decodeItems(array: JSONArray): List<DownloadItem> = buildList {
            for (i in 0 until array.length()) {
                decodeItem(array.optJSONObject(i) ?: continue)?.let(::add)
            }
        }

        fun decodeItem(obj: JSONObject): DownloadItem? = runCatching {
            val status = runCatching {
                DownloadStatus.valueOf(obj.getString("status"))
            }.getOrNull() ?: return null
            DownloadItem(
                id = obj.getString("id"),
                url = obj.getString("url"),
                fileName = obj.getString("fileName"),
                mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() },
                status = status,
                bytesDownloaded = obj.optLong("bytesDownloaded", 0L),
                totalBytes = obj.optLong("totalBytes", -1L).let { if (it < 0L) -1L else it },
                speedBytesPerSec = obj.optLong("speedBytesPerSec", 0L),
                errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                localUri = obj.optString("localUri").takeIf { it.isNotBlank() },
                createdAt = obj.getLong("createdAt"),
                updatedAt = obj.getLong("updatedAt"),
            )
        }.getOrNull()
    }
}