package com.vgallery.app.data.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

typealias DownloadProgressCallback = (
    bytesDownloaded: Long,
    totalBytes: Long,
    speedBytesPerSec: Long,
) -> Unit

/**
 * HTTP downloads via [HttpURLConnection] (same transport as [com.vgallery.app.data.update.UpdateInstaller]):
 * optional parallel segments when the host supports ranges, otherwise a single stream.
 */
@Singleton
class ParallelDownloadEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val jobs = ConcurrentHashMap<String, Job>()
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()

    fun jobFor(id: String): Job? = jobs[id]

    suspend fun pause(id: String) {
        pauseFlags[id] = true
        jobs[id]?.cancel()
    }

    suspend fun cancel(id: String) {
        pauseFlags.remove(id)
        jobs[id]?.cancel()
        deleteWorkDir(id)
    }

    /**
     * Runs until the file is published, paused, failed, or cancelled.
     * [existingBytesDownloaded] and work files under [workDir] allow ranged resume.
     */
    suspend fun download(
        item: DownloadItem,
        request: DownloadRequest,
        existingBytesDownloaded: Long = item.bytesDownloaded,
        onProgress: DownloadProgressCallback,
        registerJob: (Job) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val id = item.id
        pauseFlags.remove(id)
        val workDir = workDir(id)
        workDir.mkdirs()

        try {
            val probe = probeUrl(request)
            val totalBytes = when {
                probe.contentLength > 0L -> probe.contentLength
                item.totalBytes > 0L -> item.totalBytes
                else -> -1L
            }

            val tempFile = File(workDir, TEMP_FILE_NAME)
            val useRanges = probe.acceptsRanges && totalBytes > 0L

            if (useRanges) {
                prepareFile(tempFile, totalBytes)
                downloadRanged(
                    id = id,
                    request = request,
                    tempFile = tempFile,
                    totalBytes = totalBytes,
                    workDir = workDir,
                    segmentCount = min(MAX_SEGMENTS, 4),
                    onProgress = onProgress,
                    registerJob = registerJob,
                )
            } else {
                downloadSingleStream(
                    id = id,
                    request = request,
                    tempFile = tempFile,
                    totalBytes = totalBytes,
                    append = existingBytesDownloaded > 0L && tempFile.isFile,
                    onProgress = onProgress,
                    registerJob = registerJob,
                )
            }

            val mime = request.mimeType?.takeIf { it.isNotBlank() }
                ?: probe.mimeType
                ?: guessMimeType(item.fileName)
            publishDownload(tempFile, item.fileName, mime)
        } catch (e: CancellationException) {
            if (pauseFlags.remove(id) == true) throw PauseRequestedException()
            throw e
        } finally {
            jobs.remove(id)
        }
    }

    fun workDir(id: String): File = File(context.cacheDir, "$CACHE_DIR_NAME/$id")

    fun deleteWorkDir(id: String) {
        workDir(id).deleteRecursively()
    }

    private data class UrlProbe(
        val contentLength: Long,
        val acceptsRanges: Boolean,
        val mimeType: String?,
    )

    private suspend fun downloadSingleStream(
        id: String,
        request: DownloadRequest,
        tempFile: File,
        totalBytes: Long,
        append: Boolean,
        onProgress: DownloadProgressCallback,
        registerJob: (Job) -> Unit,
    ) = coroutineScope {
        val job = coroutineContext[Job]!!
        jobs[id] = job
        registerJob(job)

        val existing = if (append && tempFile.isFile) tempFile.length() else 0L
        val connection = openConnection(request.url, request, "GET") {
            if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = connection.responseCode
            if (code !in ACCEPTED_CODES) {
                throw IOException("Download failed (HTTP $code).")
            }
            val stream = connection.inputStream
            stream.use { input ->
                java.io.FileOutputStream(tempFile, append).use { output ->
                    copyStream(
                        input = input,
                        output = output,
                        startBytes = existing,
                        totalBytes = totalBytes,
                        onProgress = onProgress,
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadRanged(
        id: String,
        request: DownloadRequest,
        tempFile: File,
        totalBytes: Long,
        workDir: File,
        segmentCount: Int,
        onProgress: DownloadProgressCallback,
        registerJob: (Job) -> Unit,
    ) = coroutineScope {
        val parentJob = coroutineContext[Job]!!
        jobs[id] = parentJob
        registerJob(parentJob)

        val segments = buildSegments(totalBytes, segmentCount)
        val segmentLengths = segments.map { it.endInclusive - it.start + 1 }
        val completed = loadSegmentProgress(workDir, segments.size)
            .let { saved ->
                if (saved.size == segments.size) saved else LongArray(segments.size)
            }
        val downloaded = AtomicLong(completed.indices.sumOf { i -> completed[i].toLong() })

        val progressJob = launch(Dispatchers.IO) {
            var lastBytes = downloaded.get()
            var lastTime = System.nanoTime()
            while (isActive) {
                delay(250)
                val bytes = downloaded.get()
                val now = System.nanoTime()
                val elapsedSec = (now - lastTime) / 1_000_000_000.0
                val speed = if (elapsedSec > 0.0) {
                    ((bytes - lastBytes) / elapsedSec).toLong().coerceAtLeast(0L)
                } else {
                    0L
                }
                onProgress(bytes, totalBytes, speed)
                lastBytes = bytes
                lastTime = now
                persistSegmentProgress(workDir, completed)
            }
        }

        try {
            val segmentJobs = segments.mapIndexed { index, segment ->
                launch(Dispatchers.IO) {
                    val already = completed[index]
                    val span = segmentLengths[index]
                    if (already >= span) return@launch
                    val resumeStart = segment.start + already
                    val resumeEnd = segment.endInclusive
                    downloadSegment(
                        request = request,
                        tempFile = tempFile,
                        rangeStart = resumeStart,
                        rangeEndInclusive = resumeEnd,
                        onBytes = { delta ->
                            completed[index] += delta
                            downloaded.addAndGet(delta)
                        },
                    )
                }
            }
            segmentJobs.forEach { it.join() }
            persistSegmentProgress(workDir, completed)
            onProgress(downloaded.get(), totalBytes, 0L)
        } finally {
            progressJob.cancel()
        }
    }

    private data class ByteSegment(val start: Long, val endInclusive: Long)

    private suspend fun downloadSegment(
        request: DownloadRequest,
        tempFile: File,
        rangeStart: Long,
        rangeEndInclusive: Long,
        onBytes: (Long) -> Unit,
    ) {
        val connection = openConnection(request.url, request, "GET") {
            setRequestProperty("Range", "bytes=$rangeStart-$rangeEndInclusive")
        }
        try {
            val code = connection.responseCode
            if (code !in ACCEPTED_CODES) {
                throw IOException("Segment download failed (HTTP $code).")
            }
            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.seek(rangeStart)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var position = rangeStart
                    while (position <= rangeEndInclusive) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        val remaining = rangeEndInclusive - position + 1
                        val toWrite = min(read.toLong(), remaining).toInt()
                        raf.write(buffer, 0, toWrite)
                        position += toWrite
                        onBytes(toWrite.toLong())
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun persistSegmentProgress(workDir: File, completed: LongArray) {
        val file = File(workDir, SEGMENT_PROGRESS_FILE)
        runCatching {
            val array = JSONArray()
            completed.forEach { array.put(it) }
            file.writeText(array.toString())
        }
    }

    private fun loadSegmentProgress(workDir: File, expected: Int): LongArray {
        val file = File(workDir, SEGMENT_PROGRESS_FILE)
        if (!file.isFile) return LongArray(expected)
        return runCatching {
            val array = JSONArray(file.readText())
            LongArray(expected) { index ->
                if (index < array.length()) array.optLong(index, 0L) else 0L
            }
        }.getOrElse { LongArray(expected) }
    }

    private suspend fun copyStream(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        startBytes: Long,
        totalBytes: Long,
        onProgress: DownloadProgressCallback,
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        var received = startBytes
        var lastReportBytes = received
        var lastReportTime = System.nanoTime()
        while (coroutineContext.isActive) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            received += read
            val now = System.nanoTime()
            val elapsedSec = (now - lastReportTime) / 1_000_000_000.0
            if (elapsedSec >= 0.25 || received == totalBytes) {
                val speed = if (elapsedSec > 0.0) {
                    ((received - lastReportBytes) / elapsedSec).toLong().coerceAtLeast(0L)
                } else {
                    0L
                }
                onProgress(received, totalBytes, speed)
                lastReportBytes = received
                lastReportTime = now
            }
        }
        onProgress(received, totalBytes, 0L)
    }

    private fun buildSegments(totalBytes: Long, segmentCount: Int): List<ByteSegment> {
        val count = max(1, min(segmentCount, MAX_SEGMENTS))
        val segmentSize = (totalBytes + count - 1) / count
        return buildList {
            var start = 0L
            while (start < totalBytes) {
                val end = min(totalBytes - 1, start + segmentSize - 1)
                add(ByteSegment(start, end))
                start = end + 1
            }
        }
    }

    private fun prepareFile(file: File, totalBytes: Long) {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            if (totalBytes > 0L) raf.setLength(totalBytes)
        }
    }

    private fun probeUrl(request: DownloadRequest): UrlProbe {
        val head = runCatching { probeWithMethod(request, "HEAD") }.getOrNull()
        if (head != null) return head
        return probeWithMethod(request, "GET") {
            setRequestProperty("Range", "bytes=0-0")
        } ?: UrlProbe(contentLength = -1L, acceptsRanges = false, mimeType = request.mimeType)
    }

    private fun probeWithMethod(
        request: DownloadRequest,
        method: String,
        extra: (HttpURLConnection.() -> Unit)? = null,
    ): UrlProbe? {
        val connection = openConnection(request.url, request, method, extra)
        return try {
            val code = connection.responseCode
            if (code !in PROBE_CODES) return null
            val contentRange = connection.getHeaderField("Content-Range")
            val totalFromRange = parseContentRangeTotal(contentRange)
            val length = when {
                totalFromRange > 0L -> totalFromRange
                connection.contentLengthLong >= 0L -> connection.contentLengthLong
                else -> -1L
            }
            val acceptRanges = connection.getHeaderField("Accept-Ranges")
                ?.equals("bytes", ignoreCase = true) == true ||
                contentRange?.startsWith("bytes", ignoreCase = true) == true
            val mime = connection.contentType?.substringBefore(';')?.trim()
            UrlProbe(
                contentLength = length,
                acceptsRanges = acceptRanges,
                mimeType = mime,
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(
        url: String,
        request: DownloadRequest,
        method: String,
        extra: (HttpURLConnection.() -> Unit)? = null,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = method
            setRequestProperty("Accept", "*/*")
            setRequestProperty("User-Agent", request.userAgent?.takeIf { it.isNotBlank() } ?: USER_AGENT)
            request.cookies?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
            extra?.invoke(this)
        }

    private fun publishDownload(source: File, displayName: String, mimeType: String): String {
        if (!source.isFile || source.length() <= 0L) {
            throw IOException("Downloaded file was empty.")
        }
        val safeName = safeFileName(displayName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishViaMediaStore(source, safeName, mimeType)
        } else {
            publishViaPublicDir(source, safeName, mimeType)
        }
    }

    private fun publishViaMediaStore(source: File, displayName: String, mimeType: String): String {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_SUBDIR"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, uniqueDisplayName(displayName))
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Could not create a Downloads entry.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            } ?: throw IOException("Could not open the destination.")
            val clearPending = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, clearPending, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        scanPublishedFile(uri, mimeType)
        return uri.toString()
    }

    private fun publishViaPublicDir(source: File, displayName: String, mimeType: String): String {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            PUBLIC_SUBDIR,
        )
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Could not create the VGallery download folder.")
        }
        val dest = uniqueFileIn(dir, displayName)
        source.inputStream().use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        scanPublishedFile(Uri.fromFile(dest), mimeType, dest.absolutePath)
        return Uri.fromFile(dest).toString()
    }

    private fun scanPublishedFile(uri: Uri, mimeType: String, path: String? = null) {
        val scanPath = path ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = arrayOf(MediaStore.Downloads.DATA)
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val col = cursor.getColumnIndex(MediaStore.Downloads.DATA)
                        if (col >= 0) cursor.getString(col) else null
                    } else {
                        null
                    }
                }
            } else {
                uri.path
            }
        }.getOrNull()

        if (!scanPath.isNullOrBlank()) {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(scanPath),
                arrayOf(mimeType),
                null,
            )
        }
    }

    private fun uniqueDisplayName(base: String): String = base

    private fun uniqueFileIn(dir: File, baseName: String): File {
        var candidate = File(dir, baseName)
        if (!candidate.exists()) return candidate
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        val ext = if (dot > 0) baseName.substring(dot) else ""
        var n = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($n)$ext")
            n++
        }
        return candidate
    }

    private fun safeFileName(name: String): String {
        val trimmed = name.trim().ifEmpty { "download" }
        return trimmed.replace(Regex("""[\\/:*?"<>|]"""), "_")
    }

    private fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.length - 1) return -1L
        val total = header.substring(slash + 1)
        if (total == "*") return -1L
        return total.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    private fun guessMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    class PauseRequestedException : CancellationException("Download paused.")

    companion object {
        const val TEMP_FILE_NAME = "data.part"
        const val CACHE_DIR_NAME = "vgallery_dl"
        const val SEGMENT_PROGRESS_FILE = "segments.progress"
        const val PUBLIC_SUBDIR = "VGallery"
        const val TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_SIZE = 64 * 1024
        const val USER_AGENT = "VGallery-Android"
        const val MAX_SEGMENTS = 4
        val ACCEPTED_CODES = 200..299
        val PROBE_CODES = 200..299
    }
}