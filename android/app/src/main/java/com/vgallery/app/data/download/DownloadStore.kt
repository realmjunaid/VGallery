package com.vgallery.app.data.download

import android.content.Context
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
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
        val atomic = AtomicFile(queueFile)
        val bytes = try {
            atomic.readFully()
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        val text = bytes.toString(Charsets.UTF_8)
        if (text.isBlank()) return emptyList()
        return runCatching { decodeItems(JSONArray(text)) }.getOrElse {
            // The next write replaces the queue, so keep what could not be read.
            File(context.filesDir, "$QUEUE_FILE_NAME.corrupt").writeBytes(bytes)
            emptyList()
        }
    }

    /** Written beside the queue and renamed over it, so a killed process leaves the old list. */
    private fun writeQueueFile(items: List<DownloadItem>) {
        queueFile.parentFile?.mkdirs()
        val json = JSONArray()
        items.forEach { json.put(encodeItem(it)) }
        val atomic = AtomicFile(queueFile)
        val stream = atomic.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (e: IOException) {
            atomic.failWrite(stream)
            throw e
        }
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
            put("extracted", item.extracted)
            put("category", item.category.name)
            put("scheduledAtMs", item.scheduledAtMs)
            put("checksumSha256", item.checksumSha256)
            put("userAgent", item.userAgent)
            put("cookies", item.cookies)
            put("referer", item.referer)
            put("subfolder", item.subfolder)
            put("format", item.format)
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
                extracted = obj.optBoolean("extracted", false),
                category = runCatching {
                    val raw = obj.optString("category", DownloadCategory.OTHER.name)
                    // Legacy "TORRENT" entries (engine removed) map to OTHER.
                    if (raw.equals("TORRENT", ignoreCase = true)) DownloadCategory.OTHER
                    else DownloadCategory.valueOf(raw)
                }.getOrDefault(DownloadCategory.OTHER).let { stored ->
                    if (stored == DownloadCategory.OTHER) {
                        guessCategory(obj.getString("fileName"), obj.optString("mimeType").takeIf { it.isNotBlank() })
                    } else stored
                },
                scheduledAtMs = obj.optLong("scheduledAtMs", 0L),
                checksumSha256 = obj.optString("checksumSha256").takeIf { it.isNotBlank() },
                userAgent = obj.optString("userAgent").takeIf { it.isNotBlank() },
                cookies = obj.optString("cookies").takeIf { it.isNotBlank() },
                referer = obj.optString("referer").takeIf { it.isNotBlank() },
                subfolder = obj.optString("subfolder").takeIf { it.isNotBlank() },
                format = obj.optString("format").takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }
}