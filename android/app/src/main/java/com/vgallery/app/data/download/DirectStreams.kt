package com.vgallery.app.data.download

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A stream whose link is known, and the name yt-dlp would save it under. */
internal data class DirectStream(
    val url: String,
    val headers: Map<String, String>,
    val fileName: String,
    val size: Long,
    /** The site refuses the link before this time. */
    val availableAtMs: Long,
)

/** Everything to download a video without yt-dlp. */
internal class DirectPlan(
    val streams: List<DirectStream>,
    /** The finished file before it gets its title. */
    val fileName: String,
    val title: String,
    /** ffmpeg's options between the inputs and the output; empty when the stream is the file. */
    val finish: List<String>?,
) {
    /**
     * ffmpeg's arguments for finishing in [dir], writing to [output]. They are the ones yt-dlp
     * uses, so the result is the same. Null when only yt-dlp can finish this one.
     */
    fun ffmpegArguments(dir: File, output: File): List<String>? = finish?.let { options ->
        listOf("-y", "-loglevel", "error") +
            streams.flatMap { listOf("-i", "file:${File(dir, it.fileName).path}") } +
            options + listOf("-movflags", "+faststart", "file:${output.path}")
    }
}

private val SAFE_NAME = Regex("[A-Za-z0-9_-]{1,80}")
private val SAFE_EXTENSION = Regex("[a-z0-9]{2,5}")

/**
 * What yt-dlp would do for [format] with a saved reading, or null when only yt-dlp can tell or
 * fetch it: playlists, unclear choices, or links that need cookies.
 */
internal fun directPlan(json: String, format: String): DirectPlan? {
    val info = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val id = info.optString("id")
    if (!SAFE_NAME.matches(id)) return null
    val list = info.optJSONArray("formats") ?: return null
    val picked = pickStreams(ytDlpFormats(info), format) ?: return null
    val streams = picked.map { stream ->
        val f = list.optJSONObject(stream.index) ?: return null
        val url = f.optString("url")
        val formatId = f.optString("format_id")
        val extension = f.optString("ext")
        val size = if (f.isNull("filesize")) 0L else f.optLong("filesize", 0L)
        if (f.optString("protocol") != "https" || !url.startsWith("https://")) return null
        if (!f.isNull("fragments") || !f.isNull("cookies") || size <= 0L) return null
        if (!SAFE_NAME.matches(formatId) || !SAFE_EXTENSION.matches(extension)) return null
        val headers = f.optJSONObject("http_headers")
        DirectStream(
            url = url,
            headers = headers?.keys()?.asSequence()?.associateWith { headers.optString(it) }.orEmpty(),
            // One stream is the finished file; two are merged by yt-dlp under these names.
            fileName = if (picked.size == 1) "$MEDIA_PREFIX$id.$extension" else "$MEDIA_PREFIX$id.f$formatId.$extension",
            size = size,
            availableAtMs = if (f.isNull("available_at")) 0L else f.optLong("available_at", 0L) * 1000,
        )
    }
    val first = list.optJSONObject(picked[0].index) ?: return null
    val stretched = !info.isNull("stretched_ratio") && info.optString("stretched_ratio").toDoubleOrNull() != 1.0
    val finish = when {
        // yt-dlp corrects the shape of these.
        stretched -> null
        format == "a:mp3" -> listOf("-vn", "-acodec", "libmp3lame", "-q:a", "5.0")
        // Other sound in an m4a file is converted first.
        format.startsWith("a:") -> when {
            format != "a:m4a" || !picked[0].codec.startsWith("mp4a") -> null
            first.optString("container") == "m4a_dash" ->
                listOf("-map", "0", "-dn", "-ignore_unknown", "-c", "copy", "-f", "mp4")
            else -> emptyList()
        }
        picked.size == 2 -> listOf("-c", "copy", "-map", "0:v:0", "-map", "1:a:0")
        else -> emptyList()
    }
    val extension = when {
        format == "a:mp3" -> "mp3"
        picked.size == 2 -> "mp4"
        else -> first.optString("ext")
    }
    return DirectPlan(
        streams = streams,
        fileName = "$MEDIA_PREFIX$id.$extension",
        title = if (info.isNull("title")) "" else shortTitle(info.optString("title")),
        finish = finish,
    )
}

/** The start of [title] in at most 60 bytes, as yt-dlp's "%(title).60B" gives it. */
internal fun shortTitle(title: String): String {
    var bytes = 0
    return title.codePoints().toArray().map { String(Character.toChars(it)) }
        .takeWhile {
            bytes += it.toByteArray().size
            bytes <= 60
        }
        .joinToString("")
}

internal const val MEDIA_PREFIX = "media-"

/**
 * Fetches streams with plain requests, so the first bytes arrive without starting yt-dlp. It
 * writes yt-dlp's own part files: whatever is missing afterwards, yt-dlp continues.
 */
internal class DirectFetch(private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) {
    @Volatile
    private var stopped = false

    @Volatile
    private var connection: HttpURLConnection? = null

    fun stop() {
        stopped = true
        connection?.disconnect()
    }

    /** True when every stream is complete. False when stopped or when yt-dlp has to take over. */
    fun fetch(streams: List<DirectStream>, dir: File, onProgress: (bytes: Long, total: Long, speed: Long) -> Unit): Boolean {
        dir.mkdirs()
        val total = streams.sumOf { it.size }
        val meter = Meter(total, onProgress)
        return streams.all { stream ->
            val file = File(dir, stream.fileName)
            if (file.length() == stream.size) {
                meter.add(stream.size)
                true
            } else {
                fetchOne(stream, file, meter)
            }
        }
    }

    private fun fetchOne(stream: DirectStream, file: File, meter: Meter): Boolean {
        val part = File(file.path + ".part")
        if (part.length() > stream.size) part.delete()
        meter.add(part.length())
        var failures = 0
        while (part.length() < stream.size) {
            if (!waitUntil(stream.availableAtMs)) return false
            val before = part.length()
            try {
                fetchChunk(stream, part, meter)
            } catch (refused: RefusedException) {
                return false
            } catch (e: IOException) {
                if (stopped) return false
                // A dropped connection goes on where it was; one that gives nothing is left to yt-dlp.
                if (part.length() > before) failures = 0 else if (++failures == 2) return false
            }
        }
        return !stopped && part.renameTo(file)
    }

    private fun waitUntil(time: Long): Boolean {
        while (!stopped && System.currentTimeMillis() < time) Thread.sleep(100)
        return !stopped
    }

    private fun fetchChunk(stream: DirectStream, part: File, meter: Meter) {
        val from = part.length()
        // YouTube slows down a request for the whole file; yt-dlp asks in pieces of this size too.
        val to = minOf(from + CHUNK, stream.size) - 1
        val http = open(URL(stream.url))
        connection = http
        var complete = false
        try {
            http.connectTimeout = 10_000
            http.readTimeout = 20_000
            stream.headers.forEach { (name, value) -> http.setRequestProperty(name, value) }
            http.setRequestProperty("Accept-Encoding", "identity")
            http.setRequestProperty("Range", "bytes=$from-$to")
            if (stopped) return
            // Anything but the asked bytes of the expected file would spoil the part file.
            val range = "bytes $from-$to/${stream.size}"
            if (http.responseCode != HttpURLConnection.HTTP_PARTIAL || http.getHeaderField("Content-Range") != range) {
                throw RefusedException()
            }
            http.inputStream.use { input ->
                FileOutputStream(part, true).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var left = to - from + 1
                    while (left > 0 && !stopped) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                        if (read < 0) throw IOException("The connection ended early.")
                        output.write(buffer, 0, read)
                        left -= read
                        meter.add(read.toLong(), fetched = true)
                    }
                    complete = left == 0L
                }
            }
        } finally {
            connection = null
            // A finished piece leaves the connection open for the next one.
            if (!complete) http.disconnect()
        }
        if (stopped) throw RefusedException()
    }

    private class RefusedException : IOException()

    /** Adds up the streams and reports four times a second. */
    private class Meter(private val total: Long, private val report: (Long, Long, Long) -> Unit) {
        private var bytes = 0L
        private var fetched = 0L
        private var since = System.nanoTime()
        private var speed = 0L
        private var reported = false

        fun add(count: Long, fetched: Boolean = false) {
            bytes += count
            if (!fetched) return
            this.fetched += count
            val nanos = System.nanoTime() - since
            // The very first bytes are shown at once.
            if (reported && nanos < 250_000_000L) return
            speed = if (nanos > 0) (this.fetched * 1e9 / nanos).toLong() else speed
            if (reported || nanos >= 250_000_000L) {
                this.fetched = 0L
                since = System.nanoTime()
            }
            reported = true
            report(bytes, total, speed)
        }
    }

    private companion object {
        const val CHUNK = 10L * 1024 * 1024
    }
}

/** The name to show for yt-dlp's finished [media] file, from the "id, tab, title" lines it wrote. */
internal fun finishedName(media: File, titles: String): String {
    val id = media.nameWithoutExtension.removePrefix(MEDIA_PREFIX)
    val title = titles.lineSequence().firstOrNull { it.startsWith("$id\t") }?.substringAfter('\t').orEmpty()
    return finishedName(id, title, media.extension)
}

internal fun finishedName(id: String, rawTitle: String, extension: String): String {
    val title = rawTitle.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }.joinToString("").trim().trimStart('.')
    return "${title.ifEmpty { "video" }} [$id].$extension"
}
