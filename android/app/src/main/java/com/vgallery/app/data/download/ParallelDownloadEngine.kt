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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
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
import com.yausername.youtubedl_android.YoutubeDL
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
    private val social: SocialDownloader,
    @ApplicationContext private val context: Context,
) {

    private val jobs = ConcurrentHashMap<String, Job>()
    private val pauseFlags = ConcurrentHashMap<String, Boolean>()
    private val speedLimitKbps = AtomicLong(0L)
    private val throttleWindowStartNs = AtomicLong(System.nanoTime())
    private val throttleWindowBytes = AtomicLong(0L)

    fun jobFor(id: String): Job? = jobs[id]

    /** Soft global download throttle. 0 = unlimited. */
    fun setSpeedLimitKbps(kbps: Int) {
        speedLimitKbps.set(kbps.coerceAtLeast(0).toLong())
    }

    suspend fun pause(id: String) {
        pauseFlags[id] = true
        jobs[id]?.cancel()
        social.stop(id)
    }

    suspend fun cancel(id: String) {
        pauseFlags.remove(id)
        jobs[id]?.cancel()
        social.stop(id)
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
        onMetaResolved: (fileName: String, mimeType: String?) -> Unit = { _, _ -> },
        registerJob: (Job) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val id = item.id
        pauseFlags.remove(id)
        val workDir = workDir(id)
        workDir.mkdirs()

        try {
            item.format?.let { format ->
                return@withContext downloadSocial(item, format, workDir, onProgress, onMetaResolved)
            }
            if (!request.megaKeyB64.isNullOrBlank()) {
                return@withContext downloadMegaEncrypted(
                    id = id,
                    item = item,
                    request = request,
                    workDir = workDir,
                    onProgress = onProgress,
                    onMetaResolved = onMetaResolved,
                    registerJob = registerJob,
                )
            }
            val probe = probeUrl(request)
            // Nothing was registered to cancel while the link was being checked.
            if (pauseFlags[id] == true) throw PauseRequestedException()
            val resolvedName = DownloadFileNames.resolve(
                url = request.url,
                contentDisposition = probe.contentDisposition,
                mimeType = probe.mimeType ?: request.mimeType,
                suggested = request.fileName ?: item.fileName,
            )
            val resolvedMime = request.mimeType?.takeIf { it.isNotBlank() } ?: probe.mimeType
            if (resolvedName != item.fileName || resolvedMime != item.mimeType) {
                onMetaResolved(resolvedName, resolvedMime)
            }
            val totalBytes = when {
                probe.contentLength > 0L -> probe.contentLength
                item.totalBytes > 0L -> item.totalBytes
                else -> -1L
            }

            val tempFile = File(workDir, TEMP_FILE_NAME)
            val useRanges = probe.acceptsRanges && totalBytes > 0L

            if (useRanges) {
                // Saved segment offsets only fit the part file they were written with.
                if (tempFile.length() != totalBytes) File(workDir, SEGMENT_PROGRESS_FILE).delete()
                prepareFile(tempFile, totalBytes)
                try {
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
                } catch (e: IOException) {
                    // CDNs often forbid multi-range / unusual clients with 403 — fall back to one stream.
                    val tooMany = limitsConnections(e.message)
                    if (!isForbidden(e) && !tooMany && e !is RangeIgnoredException) throw e
                    // The refused connections still count for a moment.
                    if (tooMany) delay(LIMIT_PAUSE_MS)
                    // The part file is full length with holes in it, so one stream cannot append to it.
                    tempFile.delete()
                    File(workDir, SEGMENT_PROGRESS_FILE).delete()
                    downloadSingleStream(
                        id = id,
                        request = request,
                        tempFile = tempFile,
                        totalBytes = totalBytes,
                        append = false,
                        onProgress = onProgress,
                        registerJob = registerJob,
                    )
                }
            } else {
                // Segments write into a full-length file; only a plain stream's file can be appended to.
                val segments = File(workDir, SEGMENT_PROGRESS_FILE)
                val append = existingBytesDownloaded > 0L && tempFile.isFile && !segments.exists()
                segments.delete()
                downloadSingleStream(
                    id = id,
                    request = request,
                    tempFile = tempFile,
                    totalBytes = totalBytes,
                    append = append,
                    onProgress = onProgress,
                    registerJob = registerJob,
                )
            }

            // Bit-exact publish: raw copy only — never decode/re-encode images or video.
            // Refuse undersized files when the server advertised a length (oversized is rare CDN quirk).
            if (totalBytes > 0L && tempFile.length() < totalBytes) {
                throw IOException(
                    "Download incomplete (${tempFile.length()} of $totalBytes bytes) — not publishing a partial file.",
                )
            }
            val mime = resolvedMime?.takeIf { it.isNotBlank() }
                ?: guessMimeType(resolvedName)
            publishDownload(tempFile, resolvedName, mime, request.subfolder)
        } catch (e: CancellationException) {
            if (pauseFlags.remove(id) == true) throw PauseRequestedException()
            throw e
        } finally {
            jobs.remove(id)
        }
    }

    /** A video or audio from a social page, fetched by yt-dlp and published like any file. */
    private suspend fun downloadSocial(
        item: DownloadItem,
        format: String,
        workDir: File,
        onProgress: DownloadProgressCallback,
        onMetaResolved: (fileName: String, mimeType: String?) -> Unit,
    ): String {
        val file = try {
            social.download(item.id, item.url, format, workDir) { bytes, total, speed ->
                // A pause while yt-dlp was still being set up found no process to stop.
                if (pauseFlags[item.id] == true) social.stop(item.id)
                onProgress(bytes, total, speed)
            }
        } catch (e: Exception) {
            if (pauseFlags.remove(item.id) == true) throw PauseRequestedException()
            if (e is YoutubeDL.CanceledException) throw CancellationException("Download cancelled.")
            // Not an IOException: yt-dlp has already retried, and its message says why.
            throw IllegalStateException(socialErrorText(e.message))
        }
        val mime = when (file.extension.lowercase()) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            else -> guessMimeType(file.name)
        }
        onMetaResolved(file.name, mime)
        return publishDownload(file, file.name, mime, item.subfolder)
    }

    /**
     * Partials live under [Context.getFilesDir] (not cache) so a process death / minimize
     * does not lose bytes the system might purge from cacheDir.
     */
    fun workDir(id: String): File {
        val modern = File(context.filesDir, "$CACHE_DIR_NAME/$id")
        if (modern.isDirectory) return modern
        // One-time migrate pre-1.2.6 partials out of cacheDir.
        val legacy = File(context.cacheDir, "$CACHE_DIR_NAME/$id")
        if (legacy.isDirectory) {
            modern.parentFile?.mkdirs()
            if (legacy.renameTo(modern)) return modern
            runCatching {
                legacy.copyRecursively(modern, overwrite = false)
                legacy.deleteRecursively()
            }
            if (modern.isDirectory) return modern
        }
        return modern
    }

    /**
     * Bytes really on disk for [id], or null when only the caller knows (yt-dlp's own part
     * files). The part file of a segmented download has its full length from the start, so
     * its size says nothing.
     */
    fun savedBytes(id: String): Long? {
        val dir = workDir(id)
        val segments = File(dir, SEGMENT_PROGRESS_FILE)
        val temp = File(dir, TEMP_FILE_NAME)
        return when {
            segments.isFile -> loadSegmentProgress(dir, MAX_SEGMENTS).sum()
            temp.isFile -> temp.length()
            dir.list().isNullOrEmpty() -> 0L
            else -> null
        }
    }

    /** True when a finished download's file has been deleted or moved away. */
    fun isFileMissing(uriString: String): Boolean = try {
        val uri = Uri.parse(uriString)
        if (uri.scheme.equals("file", ignoreCase = true)) {
            !File(uri.path.orEmpty()).exists()
        } else {
            context.contentResolver.openFileDescriptor(uri, "r").use { it == null }
        }
    } catch (_: java.io.FileNotFoundException) {
        true
    } catch (_: Exception) {
        // No permission or a busy provider is not proof that the file is gone.
        false
    }

    fun deleteWorkDir(id: String) {
        workDir(id).deleteRecursively()
    }

    fun openInputStream(uri: Uri): java.io.InputStream? =
        context.contentResolver.openInputStream(uri)

    /** Deletes a published download from MediaStore / public Downloads when possible. */
    fun deletePublishedFile(uriString: String?) {
        if (uriString.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme?.lowercase()) {
                "file" -> uri.path?.let { path -> File(path).takeIf { it.isFile }?.delete() }
                "content" -> context.contentResolver.delete(uri, null, null)
                else -> {
                    // Best-effort: try content delete, then file path.
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    uri.path?.let { path -> File(path).takeIf { it.isFile }?.delete() }
                }
            }
        }
    }

    private data class UrlProbe(
        val contentLength: Long,
        val acceptsRanges: Boolean,
        val mimeType: String?,
        val contentDisposition: String? = null,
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

        var existing = if (append && tempFile.isFile) tempFile.length() else 0L
        val connection = openConnection(request.url, request, "GET") {
            if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = connection.responseCode
            if (code !in ACCEPTED_CODES) {
                throw IOException("Download failed (HTTP $code).")
            }
            // Server ignored Range and sent the full body — restart from byte 0 (still raw, no quality loss).
            val useAppend = when {
                existing <= 0L -> false
                code == HttpURLConnection.HTTP_PARTIAL -> true
                code == HttpURLConnection.HTTP_OK && existing > 0L -> {
                    existing = 0L
                    tempFile.delete()
                    false
                }
                else -> existing > 0L
            }
            val stream = connection.inputStream
            stream.use { input ->
                java.io.FileOutputStream(tempFile, useAppend).use { output ->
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
        val downloaded = AtomicLong(completed.sum())
        // Written before the first byte: this file marks the part file as segmented.
        persistSegmentProgress(workDir, completed)

        val progressJob = launch(Dispatchers.IO) {
            var lastBytes = downloaded.get()
            var lastTime = System.nanoTime()
            var ticks = 0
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
                // Once a second is enough for a killed process; a pause saves the rest below.
                if (++ticks % 4 == 0) persistSegmentProgress(workDir, completed)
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
            onProgress(downloaded.get(), totalBytes, 0L)
        } finally {
            withContext(NonCancellable) {
                progressJob.cancelAndJoin()
                persistSegmentProgress(workDir, completed)
            }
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
            // The whole file instead of the asked range would be written at the wrong offset.
            if (code != HttpURLConnection.HTTP_PARTIAL) throw RangeIgnoredException()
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
                        throttleAfterWrite(toWrite)
                    }
                    // The part file is already full length, so a short segment must fail here.
                    if (position <= rangeEndInclusive) throw IOException("Download incomplete.")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun throttleAfterWrite(written: Int) {
        val limitKbps = speedLimitKbps.get()
        if (limitKbps <= 0L || written <= 0) return
        val bytes = throttleWindowBytes.addAndGet(written.toLong())
        val start = throttleWindowStartNs.get()
        val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        val allowed = limitKbps * 1024L * elapsedMs / 1000L
        if (bytes > allowed) {
            val needMs = (bytes * 1000L) / (limitKbps * 1024L) - elapsedMs
            if (needMs > 0L) delay(needMs.coerceAtMost(2_000L))
        }
        if (elapsedMs >= 1_000L) {
            throttleWindowStartNs.set(System.nanoTime())
            throttleWindowBytes.set(0L)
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
            throttleAfterWrite(read)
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
            val disposition = connection.getHeaderField("Content-Disposition")
            UrlProbe(
                contentLength = length,
                acceptsRanges = acceptRanges,
                mimeType = mime,
                contentDisposition = disposition,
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
            // Look like a normal Chrome download — custom UA strings get HTTP 403 on many hosts.
            setRequestProperty(
                "User-Agent",
                request.userAgent?.takeIf { it.isNotBlank() } ?: CHROME_MOBILE_UA,
            )
            // Ask for the original binary — never prefer WebP/AVIF "optimized" variants.
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            // identity = raw bytes only; no gzip/br that we would have to (or fail to) inflate.
            setRequestProperty("Accept-Encoding", "identity")
            // Hint CDNs not to serve resized / quality-reduced variants for "Save as".
            setRequestProperty("Sec-Fetch-Dest", "document")
            setRequestProperty("Sec-Fetch-Mode", "navigate")
            setRequestProperty("Sec-Fetch-Site", "cross-site")
            setRequestProperty("Connection", "keep-alive")
            request.referer?.takeIf { it.isNotBlank() }?.let {
                setRequestProperty("Referer", it)
                runCatching {
                    val origin = URL(it)
                    setRequestProperty("Origin", "${origin.protocol}://${origin.host}")
                }
            }
            request.cookies?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
            extra?.invoke(this)
        }

    /** Some servers allow only one or two connections at a time; one stream still works there. */
    private fun limitsConnections(message: String?): Boolean =
        listOf("HTTP 429", "HTTP 503").any { it in message.orEmpty() }

    private fun isForbidden(error: IOException): Boolean {
        val msg = error.message.orEmpty()
        return msg.contains("403") || msg.contains("Forbidden", ignoreCase = true)
    }

    /**
     * MEGA CDN returns AES-CTR ciphertext. Decrypt to the original raw bytes, then publish
     * with a plain copy (never recompress / re-encode).
     */
    private suspend fun downloadMegaEncrypted(
        id: String,
        item: DownloadItem,
        request: DownloadRequest,
        workDir: File,
        onProgress: DownloadProgressCallback,
        onMetaResolved: (fileName: String, mimeType: String?) -> Unit,
        registerJob: (Job) -> Unit,
    ): String {
        val fileKey = MegaNzPublic.fileKeyFromB64(request.megaKeyB64.orEmpty())
            ?: throw IOException("Invalid MEGA file key")
        val resolvedName = request.fileName?.takeIf { it.isNotBlank() }
            ?: item.fileName.takeIf { it.isNotBlank() }
            ?: "mega-file"
        val resolvedMime = request.mimeType?.takeIf { it.isNotBlank() }
            ?: MegaNzPublic.guessMime(resolvedName)
        onMetaResolved(resolvedName, resolvedMime)
        val totalBytes = item.totalBytes.takeIf { it > 0L } ?: -1L
        val tempFile = File(workDir, TEMP_FILE_NAME)
        if (tempFile.exists()) tempFile.delete()
        coroutineScope {
            val job = coroutineContext[Job]
            if (job != null) {
                jobs[id] = job
                registerJob(job)
            }
            val connection = openConnection(request.url, request, "GET")
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("MEGA CDN HTTP $code")
                }
                val advertised = connection.contentLengthLong.takeIf { it > 0L } ?: totalBytes
                connection.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        MegaNzPublic.decryptCtrTo(
                            encrypted = input,
                            out = output,
                            fileKey = fileKey,
                            totalBytes = advertised,
                        ) { done, total ->
                            ensureActive()
                            if (pauseFlags[id] == true) throw PauseRequestedException()
                            onProgress(done, total, 0L)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        // Node size is plaintext length; CDN Content-Length is ciphertext (may be larger).
        if (totalBytes > 0L && tempFile.length() + 16 < totalBytes) {
            throw IOException(
                "MEGA download incomplete (${tempFile.length()} of $totalBytes bytes).",
            )
        }
        if (totalBytes > 0L && tempFile.length() > totalBytes) {
            // Trim MAC / padding so published file matches original raw size.
            RandomAccessFile(tempFile, "rw").use { it.setLength(totalBytes) }
        }
        onProgress(tempFile.length(), tempFile.length().coerceAtLeast(totalBytes), 0L)
        return publishDownload(tempFile, resolvedName, resolvedMime, request.subfolder)
    }

    private fun publishDownload(
        source: File,
        displayName: String,
        mimeType: String,
        subfolder: String? = null,
    ): String {
        if (!source.isFile || source.length() <= 0L) {
            throw IOException("Downloaded file was empty.")
        }
        val safeName = safeFileName(displayName)
        val folder = sanitizeSubfolder(subfolder)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishViaMediaStore(source, safeName, mimeType, folder)
        } else {
            publishViaPublicDir(source, safeName, mimeType, folder)
        }
    }

    private fun sanitizeSubfolder(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(80)
        return cleaned.takeIf { it.isNotBlank() }
    }

    private fun publishViaMediaStore(
        source: File,
        displayName: String,
        mimeType: String,
        subfolder: String? = null,
    ): String {
        val resolver = context.contentResolver
        val relativePath = buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append('/')
            append(PUBLIC_SUBDIR)
            if (!subfolder.isNullOrBlank()) {
                append('/')
                append(subfolder)
            }
        }
        val expected = source.length()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, uniqueDisplayName(displayName))
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
            // Declared size helps some OEMs avoid re-processing media on scan.
            put(MediaStore.Downloads.SIZE, expected)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Could not create a Downloads entry.")
        try {
            // Raw byte copy into Downloads — not Images/Video collections (those may transcode).
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { input -> copyExact(input, out, expected) }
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

    private fun publishViaPublicDir(
        source: File,
        displayName: String,
        mimeType: String,
        subfolder: String? = null,
    ): String {
        val base = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            PUBLIC_SUBDIR,
        )
        val dir = if (subfolder.isNullOrBlank()) base else File(base, subfolder)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Could not create the VGallery download folder.")
        }
        val dest = uniqueFileIn(dir, displayName)
        val expected = source.length()
        source.inputStream().use { input ->
            dest.outputStream().use { output -> copyExact(input, output, expected) }
        }
        if (dest.length() != expected) {
            dest.delete()
            throw IOException("Published file size mismatch — refused to keep a corrupted copy.")
        }
        scanPublishedFile(Uri.fromFile(dest), mimeType, dest.absolutePath)
        return Uri.fromFile(dest).toString()
    }

    /** Byte-for-byte copy with no buffering transforms beyond a plain array. */
    private fun copyExact(input: java.io.InputStream, output: java.io.OutputStream, expected: Long) {
        val buffer = ByteArray(BUFFER_SIZE)
        var written = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            written += read
        }
        output.flush()
        if (expected > 0L && written != expected) {
            throw IOException("Byte copy mismatch ($written != $expected).")
        }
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

    private class RangeIgnoredException : IOException("The server ignored the requested range.")

    class PauseRequestedException : CancellationException("Download paused.")

    companion object {
        const val TEMP_FILE_NAME = "data.part"
        const val CACHE_DIR_NAME = "vgallery_dl"
        const val SEGMENT_PROGRESS_FILE = "segments.progress"
        const val PUBLIC_SUBDIR = "VGallery"
        const val TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_SIZE = 64 * 1024
        const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val MAX_SEGMENTS = 4
        const val LIMIT_PAUSE_MS = 2_000L
        val ACCEPTED_CODES = 200..299
        val PROBE_CODES = 200..299
    }
}