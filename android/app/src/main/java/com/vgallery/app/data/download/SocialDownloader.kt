package com.vgallery.app.data.download

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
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

data class SocialVideo(val title: String, val options: List<SocialOption>)

private val SOCIAL_HOSTS = listOf(
    "youtube.com", "youtu.be", "facebook.com", "fb.watch",
    "tiktok.com", "instagram.com", "twitter.com", "x.com",
)

/** True for a page on a site whose videos need yt-dlp rather than a plain file download. */
fun isSocialVideoUrl(url: String): Boolean {
    val host = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase() ?: return false
    return SOCIAL_HOSTS.any { host == it || host.endsWith(".$it") }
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

    private suspend fun ensureReady() = setup.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            val prefs = context.getSharedPreferences("social_downloader", Context.MODE_PRIVATE)
            if (System.currentTimeMillis() - prefs.getLong("updated", 0L) > UPDATE_EVERY_MS) {
                // Offline or rate limited: the bundled or last downloaded yt-dlp still runs.
                runCatching { YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE) }
                    .onSuccess { prefs.edit().putLong("updated", System.currentTimeMillis()).apply() }
            }
        }
        ready = true
    }

    /** What can be downloaded from the video at [url]. */
    suspend fun inspect(url: String): SocialVideo {
        ensureReady()
        return withContext(Dispatchers.IO) {
            val info = withSignIn(url) { cookies ->
                val request = YoutubeDLRequest(url).addOption("--no-playlist")
                cookies?.let { request.addOption("--cookies", it.absolutePath) }
                YoutubeDL.getInstance().getInfo(request)
            }
            val formats = info.formats.orEmpty()
            val audio = formats.filter { it.vcodec == "none" && it.acodec != "none" }
                .maxOfOrNull { maxOf(it.fileSize, it.fileSizeApproximate) } ?: 0L
            // yt-dlp's "res" is the shorter side, so vertical videos get the usual labels too.
            val video = formats.filter { it.vcodec != "none" && it.width > 0 && it.height > 0 }
                .groupBy { minOf(it.width, it.height) }
                .filterKeys { it >= 144 }
                .toSortedMap(reverseOrder())
                .map { (res, same) ->
                    val size = same.maxOf { maxOf(it.fileSize, it.fileSizeApproximate) }
                    SocialOption("${res}p · MP4", "v:$res", false, if (size > 0) size + audio else 0L)
                }
                .ifEmpty { listOf(SocialOption("Best quality", "v:best", false, 0L)) }
            SocialVideo(
                title = info.title?.takeIf { it.isNotBlank() } ?: Uri.parse(url).host.orEmpty(),
                options = video + listOf(
                    SocialOption("Audio · M4A", "a:m4a", true, audio),
                    SocialOption("Audio · MP3", "a:mp3", true, 0L),
                ),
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
                .addOption("-o", "${dir.absolutePath}/%(title).60B [%(id)s].%(ext)s")
            val choice = format.substringAfter(':')
            if (format.startsWith("a:")) {
                request.addOption("-f", "ba[ext=m4a]/ba/b")
                    .addOption("-x")
                    .addOption("--audio-format", choice)
            } else {
                // H.264 + AAC where there is a choice: those play in every gallery.
                val res = if (choice == "best") "res" else "res:$choice"
                request.addOption("-f", "bv*+ba/b")
                    .addOption("-S", "$res,vcodec:h264,acodec:aac")
                    .addOption("--merge-output-format", "mp4")
            }
            withSignIn(url) { cookies ->
                cookies?.let { request.addOption("--cookies", it.absolutePath) }
                YoutubeDL.getInstance().execute(request, processId) { percent, _, line ->
                    val total = sizeIn(TOTAL, line)
                    if (total > 0 && percent >= 0) {
                        onProgress((total * (percent / 100f)).toLong(), total, sizeIn(SPEED, line))
                    }
                }
            }
            dir.listFiles()
                ?.filter { it.isFile && it.extension !in setOf("part", "ytdl", "temp") }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("The site did not give a file.")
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
        val TOTAL = Regex("""of\s+~?\s*([\d.]+)(KiB|MiB|GiB|B)""")
        val SPEED = Regex("""at\s+([\d.]+)(KiB|MiB|GiB|B)/s""")
    }
}
