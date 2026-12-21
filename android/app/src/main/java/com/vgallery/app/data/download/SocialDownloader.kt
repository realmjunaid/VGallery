package com.vgallery.app.data.download

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Whether yt-dlp's [message] means the site wants a signed-in visitor. */
internal fun asksForSignIn(message: String?): Boolean {
    val text = message.orEmpty().lowercase()
    return listOf("sign in", "log in", "login", "cookies").any { it in text }
}

/** A short line for the user from yt-dlp's long error output. */
fun socialErrorText(message: String?): String = when {
    asksForSignIn(message) ->
        "This site asks you to sign in. Sign in to it in this browser, then try again."
    else -> message?.lineSequence()?.firstOrNull { it.startsWith("ERROR:") }
        ?.removePrefix("ERROR:")?.trim()?.take(160)
        ?: "Could not read this page. Open the video on its own page and try again."
}

/** One choice in the social download sheet. [format] is stored with the download. */
data class SocialOption(val label: String, val format: String, val isAudio: Boolean, val sizeBytes: Long)

data class SocialVideo(
    val title: String,
    val options: List<SocialOption>,
    val thumbnail: String? = null,
    val uploader: String? = null,
    /** Seconds; 0 when the site does not say. */
    val duration: Int = 0,
)

private val SOCIAL_HOSTS = listOf(
    "youtube.com", "youtu.be", "facebook.com", "fb.watch",
    "tiktok.com", "instagram.com", "twitter.com", "x.com",
)

/** True for a page on a site whose videos need yt-dlp rather than a plain file download. */
fun isSocialVideoUrl(url: String): Boolean {
    val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase() ?: return false
    return SOCIAL_HOSTS.any { host == it || host.endsWith(".$it") }
}

/** True for the page of one video, worth reading before the user asks for it. */
fun isSocialVideoPage(url: String): Boolean {
    if (!isSocialVideoUrl(url)) return false
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
    val host = uri.host.lowercase()
    val path = uri.path.orEmpty()
    fun on(site: String) = host == site || host.endsWith(".$site")
    return when {
        on("youtube.com") -> path == "/watch" || path.startsWith("/shorts/")
        on("youtu.be") || on("fb.watch") -> path.length > 1
        on("facebook.com") -> path.startsWith("/watch") || path.startsWith("/reel/") || "/videos/" in path
        on("tiktok.com") -> "/video/" in path
        on("instagram.com") -> path.startsWith("/reel") || path.startsWith("/p/") || path.startsWith("/tv/")
        else -> "/status/" in path
    }
}

/**
 * Video and audio from social sites, through the bundled yt-dlp and ffmpeg. The first use
 * unpacks them, and yt-dlp itself is updated once a day because these sites change often.
 */
@Singleton
class SocialDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val setup = Mutex()
    private var ready = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updating = AtomicBoolean(false)

    private class Reading(val video: Deferred<SocialVideo>, val at: Long = System.currentTimeMillis())

    /** Video details read in the last few minutes, or being read now, by page address. */
    private val readings = ConcurrentHashMap<String, Reading>()

    private val prefs get() = context.getSharedPreferences("social_downloader", Context.MODE_PRIVATE)

    /** Without this the library runs yt-dlp with --no-cache-dir and it re-solves the site every time. */
    private val cacheDir get() = File(context.cacheDir, "yt-dlp").absolutePath

    private suspend fun ensureReady() = setup.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            // Only the very first run waits for an update: the bundled yt-dlp can be too old.
            if (prefs.getLong("updated", 0L) == 0L) update()
        }
        ready = true
    }

    private fun update() {
        // Offline or rate limited: the bundled or last downloaded yt-dlp still runs.
        runCatching { YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE) }
            .onSuccess { prefs.edit().putLong("updated", System.currentTimeMillis()).apply() }
    }

    /** The daily update, after an answer is out so nobody waits for it. */
    private fun updateLaterIfStale() {
        if (System.currentTimeMillis() - prefs.getLong("updated", 0L) <= UPDATE_EVERY_MS) return
        if (!updating.compareAndSet(false, true)) return
        scope.launch {
            try {
                update()
            } finally {
                updating.set(false)
            }
        }
    }

    /** Unpacks the tools early, on a social site. */
    fun warmUp() {
        scope.launch { runCatching { ensureReady() } }
    }

    /**
     * Reads a video page before the user asks, one at a time. It never uses the browser's
     * cookies: those are only sent after the user presses the button.
     */
    fun prefetch(url: String) {
        if (fresh(url) != null || readings.values.any { !it.video.isCompleted }) return
        readings[url] = Reading(scope.async { read(url, signIn = false) })
    }

    private fun fresh(url: String): Reading? {
        readings.values.removeAll { System.currentTimeMillis() - it.at > KEEP_MS }
        return readings[url]
    }

    /** What can be downloaded from the video at [url]. */
    suspend fun inspect(url: String): SocialVideo {
        fresh(url)?.let { known ->
            try {
                return known.video.await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                // A read-ahead that failed gets a real attempt below.
                readings.remove(url, known)
            }
        }
        val reading = Reading(scope.async { read(url, signIn = true) })
        readings[url] = reading
        return try {
            reading.video.await()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            readings.remove(url, reading)
            throw e
        }
    }

    private suspend fun read(url: String, signIn: Boolean): SocialVideo {
        ensureReady()
        return withContext(Dispatchers.IO) {
            val fetch = { cookies: File? ->
                val request = YoutubeDLRequest(url)
                    .addOption("--no-playlist")
                    .addOption("--cache-dir", cacheDir)
                cookies?.let { request.addOption("--cookies", it.absolutePath) }
                YoutubeDL.getInstance().getInfo(request)
            }
            val info = if (signIn) withSignIn(url, fetch) else fetch(null)
            updateLaterIfStale()
            val formats = info.formats.orEmpty()
            // Estimates follow what download() picks: the highest frame rate, then bitrate.
            fun sizeOf(f: VideoFormat) = maxOf(f.fileSize, f.fileSizeApproximate)
            val audio = formats.filter { it.vcodec == "none" && it.acodec != "none" }.maxOfOrNull(::sizeOf) ?: 0L
            // yt-dlp's "res" is the shorter side, so vertical videos get the usual labels too.
            val video = formats.filter { it.vcodec != "none" && it.width > 0 && it.height > 0 }
                .groupBy { minOf(it.width, it.height) }
                .filterKeys { it >= 144 }
                .toSortedMap(reverseOrder())
                .map { (res, same) ->
                    val best = same.filter { sizeOf(it) > 0 }
                        .maxWithOrNull(compareBy<VideoFormat> { it.fps }.thenBy { it.tbr })
                    val size = best?.let { sizeOf(it) + if (it.acodec == "none") audio else 0L } ?: 0L
                    SocialOption("${res}p · MP4", "v:$res", false, size)
                }
                .ifEmpty { listOf(SocialOption("Best quality", "v:best", false, 0L)) }
            SocialVideo(
                title = info.title?.takeIf { it.isNotBlank() } ?: Uri.parse(url).host.orEmpty(),
                options = video + listOf(
                    SocialOption("Audio · M4A", "a:m4a", true, audio),
                    SocialOption("Audio · MP3", "a:mp3", true, 0L),
                ),
                thumbnail = info.thumbnail,
                uploader = info.uploader,
                duration = info.duration,
            )
        }
    }

    /** Downloads into [dir] and returns the finished file. [onProgress] gets done and total bytes. */
    suspend fun download(
        processId: String,
        url: String,
        format: String,
        dir: File,
        onProgress: (bytes: Long, total: Long, speed: Long) -> Unit,
    ): File {
        ensureReady()
        return withContext(Dispatchers.IO) {
            val request = YoutubeDLRequest(url)
                .addOption("--no-playlist")
                .addOption("--no-mtime")
                .addOption("--cache-dir", cacheDir)
                .addOption("-o", "${dir.absolutePath}/%(title).60B [%(id)s].%(ext)s")
            val choice = format.substringAfter(':')
            if (format.startsWith("a:")) {
                request.addOption("-f", "ba[ext=m4a]/ba/b")
                    .addOption("-x")
                    .addOption("--audio-format", choice)
            } else {
                // The original streams at the chosen size, highest bitrate first; nothing is re-encoded.
                val res = if (choice == "best") "res" else "res:$choice"
                request.addOption("-f", "bv*+ba/b")
                    .addOption("-S", "lang,$res,fps,proto,vbr,abr")
                    .addOption("--merge-output-format", "mp4")
            }
            // Video and audio arrive one after the other; report them as one download.
            var finished = 0L
            var current = 0L
            withSignIn(url) { cookies ->
                cookies?.let { request.addOption("--cookies", it.absolutePath) }
                YoutubeDL.getInstance().execute(request, processId) { percent, _, line ->
                    if (line.startsWith("[download] Destination:")) {
                        finished += current
                        current = 0L
                    }
                    val total = sizeIn(TOTAL, line)
                    if (total > 0 && percent >= 0) {
                        current = total
                        val done = finished + (total * (percent / 100f)).toLong()
                        onProgress(done, finished + total, sizeIn(SPEED, line))
                    }
                }
            }
            val file = dir.listFiles()
                ?.filter { it.isFile && it.extension !in setOf("part", "ytdl", "temp") }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("The site did not give a file.")
            // The list shows the size of what was saved, not of the last stream fetched.
            onProgress(file.length(), file.length(), 0L)
            file
        }
    }

    /**
     * Runs [run] without cookies, and once more with the in-app browser's cookies for this site
     * only if the site asks for a sign in or a "not a bot" check.
     */
    private fun <T> withSignIn(url: String, run: (cookies: File?) -> T): T =
        try {
            run(null)
        } catch (e: YoutubeDLException) {
            if (!asksForSignIn(e.message)) throw e
            val cookies = cookieFile(url) ?: throw e
            try {
                run(cookies)
            } finally {
                cookies.delete()
            }
        }

    /** The browser's cookies for [url] in the Netscape format yt-dlp reads. */
    private fun cookieFile(url: String): File? {
        val header = CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() } ?: return null
        val host = java.net.URI(url).host ?: return null
        val domain = "." + host.split('.').takeLast(2).joinToString(".")
        val lines = header.split(';').mapNotNull { pair ->
            val name = pair.substringBefore('=').trim()
            if (name.isEmpty() || '=' !in pair) null
            else "$domain\tTRUE\t/\tTRUE\t2147483647\t$name\t${pair.substringAfter('=').trim()}"
        }
        return File.createTempFile("cookies", ".txt", context.cacheDir).apply {
            writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
        }
    }

    /** Ends a running download; its partial files stay for a resume. */
    fun stop(processId: String) {
        if (ready) YoutubeDL.getInstance().destroyProcessById(processId)
    }

    private fun sizeIn(pattern: Regex, line: String): Long {
        val match = pattern.find(line) ?: return 0L
        val unit = when (match.groupValues[2]) {
            "KiB" -> 1024.0
            "MiB" -> 1024.0 * 1024
            "GiB" -> 1024.0 * 1024 * 1024
            else -> 1.0
        }
        return ((match.groupValues[1].toDoubleOrNull() ?: 0.0) * unit).toLong()
    }

    private companion object {
        const val UPDATE_EVERY_MS = 24 * 60 * 60 * 1000L
        const val KEEP_MS = 10 * 60 * 1000L
        val TOTAL = Regex("""of\s+~?\s*([\d.]+)(KiB|MiB|GiB|B)""")
        val SPEED = Regex("""at\s+([\d.]+)(KiB|MiB|GiB|B)/s""")
    }
}
