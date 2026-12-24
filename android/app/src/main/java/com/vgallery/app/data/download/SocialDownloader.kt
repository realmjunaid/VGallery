package com.vgallery.app.data.download

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.read

/** Whether yt-dlp's [message] means the site wants a signed-in visitor. */
internal fun asksForSignIn(message: String?): Boolean {
    val text = message.orEmpty().lowercase()
    return listOf("sign in", "log in", "login", "cookies").any { it in text }
}

/** A short line for the user from yt-dlp's long error output. */
fun socialErrorText(message: String?): String = when {
    // It says "sign in" too, but it passes by itself.
    "not a bot" in message.orEmpty() ->
        "The site is limiting requests right now. Wait a minute, then try again."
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

private const val YTDLP_RELEASE = "https://github.com/yt-dlp/yt-dlp/releases/latest/download"

/** The published SHA-256 of [name] in a `SHA2-256SUMS` file. */
internal fun publishedSha256(sums: String, name: String): String? =
    sums.lineSequence()
        .map { it.trim().split(Regex("\\s+"), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*") == name }
        ?.first()?.lowercase()
        ?.takeIf { sum -> sum.length == 64 && sum.all { it in '0'..'9' || it in 'a'..'f' } }

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Saves the latest yt-dlp to [into], checked against its published sum. Null when [current] is it. */
internal fun fetchNewerYtDlp(
    current: File,
    into: File,
    connect: (String) -> HttpURLConnection = { URL("$YTDLP_RELEASE/$it").openConnection() as HttpURLConnection },
): File? {
    fun <T> open(name: String, use: (InputStream) -> T): T {
        val connection = connect(name)
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            check(connection.responseCode == 200) { "yt-dlp release answered ${connection.responseCode}" }
            return connection.inputStream.use(use)
        } finally {
            connection.disconnect()
        }
    }
    val wanted = checkNotNull(publishedSha256(open("SHA2-256SUMS") { it.reader().readText() }, "yt-dlp")) {
        "no published sum for yt-dlp"
    }
    if (current.isFile && sha256(current) == wanted) return null
    open("yt-dlp") { input -> into.outputStream().use { input.copyTo(it) } }
    if (sha256(into) != wanted) {
        into.delete()
        error("yt-dlp did not match its published sum")
    }
    return into
}

private const val TITLES_FILE = "titles.txt"

/**
 * What to run for a download: from the saved reading [info] when there is one, else from the page.
 * yt-dlp must not get both. Either way it chooses the streams itself, by the same rules.
 */
internal fun socialDownloadRequest(
    url: String,
    format: String,
    dir: File,
    cacheDir: String,
    info: File?,
): YoutubeDLRequest {
    val request = (if (info == null) YoutubeDLRequest(url) else YoutubeDLRequest(emptyList<String>()))
        .addOption("--no-playlist")
        .addOption("--no-mtime")
        .addOption("--cache-dir", cacheDir)
        // A name the app can also work out itself; the title goes into a file beside it.
        .addOption("-o", "${dir.absolutePath}/$MEDIA_PREFIX%(id)s.%(ext)s")
        .addCommands(listOf("--print-to-file", "%(id)s\t%(title).60B", "${dir.absolutePath}/$TITLES_FILE"))
    info?.let { request.addOption("--load-info-json", it.absolutePath) }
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
    return request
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

    @Volatile
    private var ready = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updating = AtomicBoolean(false)

    /** Held for reading while yt-dlp runs; its file is only replaced when nothing does. */
    private val tools = ReentrantReadWriteLock()

    private class Reading(val id: String, val at: Long = System.currentTimeMillis()) {
        lateinit var video: Deferred<SocialVideo>

        /** The user asked for this one, so another video must not end it. */
        var wanted = false

        @Volatile
        var stopped = false

        @Volatile
        var file: File? = null
    }

    /** Video details read in the last while, or being read now, by [readingKey]. Its own lock. */
    private val readings = HashMap<String, Reading>()

    /** One download, so that a pause reaches it whatever it is doing. */
    private class Run {
        val stopped = CompletableDeferred<Unit>()
        val fetch = DirectFetch()

        @Volatile
        var ffmpeg: Process? = null
    }

    private val runs = ConcurrentHashMap<String, Run>()

    private val saved by lazy { SavedReadings(File(context.cacheDir, "social-readings")) }

    /** Files of an earlier run of the app have no reading that knows them. */
    private val cleaned = scope.launch { saved.clear() }

    private val prefs get() = context.getSharedPreferences("social_downloader", Context.MODE_PRIVATE)

    /** Without this the library runs yt-dlp with --no-cache-dir and it re-solves the site every time. */
    private val cacheDir get() = File(context.cacheDir, "yt-dlp").absolutePath

    private suspend fun ensureReady() {
        if (ready) return
        setup.withLock {
            if (ready) return
            cleaned.join()
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context)
                FFmpeg.getInstance().init(context)
                installUpdate()
                // Only the very first run waits for an update: the bundled yt-dlp can be too old.
                // On a bad connection it goes on with that one and the update lands later.
                if (prefs.getLong("updated", 0L) == 0L) {
                    withTimeoutOrNull(FIRST_UPDATE_WAIT_MS) { startUpdate()?.join() }
                }
            }
            ready = true
        }
    }

    private val updateFile get() = File(context.noBackupFilesDir, "yt-dlp-update")
    private val nextYtDlp get() = File(context.noBackupFilesDir, "yt-dlp-next")

    /**
     * Fetches a newer yt-dlp next to the one in use; [installUpdate] swaps it in. The library's own
     * updater asks GitHub's API, which answers 403 on shared connections, and then never updates.
     */
    private fun startUpdate(): Job? {
        if (!updating.compareAndSet(false, true)) return null
        return scope.launch {
            try {
                // Offline or rate limited: the bundled or last downloaded yt-dlp still runs.
                runCatching {
                    fetchNewerYtDlp(ytDlpIn(context.noBackupFilesDir), updateFile)?.let {
                        check(it.renameTo(nextYtDlp)) { "yt-dlp was not saved" }
                    }
                }.onSuccess { prefs.edit().putLong("updated", System.currentTimeMillis()).apply() }
                updateFile.delete()
                installUpdate()
            } finally {
                updating.set(false)
            }
        }
    }

    private fun ytDlpIn(base: File) = File(base, "${YoutubeDL.baseName}/${YoutubeDL.ytdlpDirName}/${YoutubeDL.ytdlpBin}")

    /** Puts a fetched yt-dlp in place, unless one is running: then the end of that run does it. */
    private fun installUpdate() {
        if (!nextYtDlp.isFile || !tools.writeLock().tryLock()) return
        try {
            nextYtDlp.renameTo(ytDlpIn(context.noBackupFilesDir))
        } finally {
            tools.writeLock().unlock()
        }
    }

    /** Runs yt-dlp. Blocks, so only on an IO thread. */
    private fun execute(
        request: YoutubeDLRequest,
        processId: String,
        onLine: ((Float, Long, String) -> Unit)? = null,
    ): YoutubeDLResponse =
        try {
            tools.read { YoutubeDL.getInstance().execute(request, processId, onLine) }
        } finally {
            installUpdate()
        }

    /** The daily update, after an answer is out so nobody waits for it. */
    private fun updateLaterIfStale() {
        if (System.currentTimeMillis() - prefs.getLong("updated", 0L) > UPDATE_EVERY_MS) startUpdate()
    }

    /** Unpacks the tools early, on a social site. */
    fun warmUp() {
        scope.launch { runCatching { ensureReady() } }
    }

    /**
     * Reads a video page before the user asks, one at a time: the page before this one is
     * dropped. It never uses the browser's cookies: those are only sent after the user presses
     * the button.
     */
    fun prefetch(url: String) {
        synchronized(readings) {
            if (known(url) != null) return
            stopReadAheads()
            start(url, signIn = false)
        }
    }

    /** Call with [readings] locked. */
    private fun known(url: String): Reading? {
        readings.values.removeAll { it.video.isCompleted && System.currentTimeMillis() - it.at > SavedReadings.KEEP_MS }
        return readings[readingKey(url)]
    }

    /** Ends reads nobody asked for, which would slow down the one that is. Call with [readings] locked. */
    private fun stopReadAheads() {
        val idle = readings.filterValues { !it.wanted && !it.video.isCompleted }
        idle.forEach { (key, reading) -> drop(key, reading) }
    }

    /** Call with [readings] locked. */
    private fun drop(key: String, reading: Reading) {
        reading.stopped = true
        readings.remove(key, reading)
        scope.launch { if (ready) YoutubeDL.getInstance().destroyProcessById(reading.id) }
    }

    /** Call with [readings] locked. */
    private fun start(url: String, signIn: Boolean, cookiesFirst: Boolean = false): Reading {
        val reading = Reading("read-${UUID.randomUUID()}")
        reading.wanted = signIn
        reading.video = scope.async { read(url, reading, signIn, cookiesFirst) }
        readings[readingKey(url)] = reading
        return reading
    }

    /** The reading of [url], if there is one, now kept for the user. */
    private fun claim(url: String): Reading? = synchronized(readings) {
        val reading = known(url)?.also { it.wanted = true }
        stopReadAheads()
        reading
    }

    /** What can be downloaded from the video at [url]. */
    suspend fun inspect(url: String): SocialVideo {
        var cookiesFirst = false
        claim(url)?.let { known ->
            try {
                return known.video.await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                // A read-ahead that failed gets a real attempt below.
                synchronized(readings) { readings.remove(readingKey(url), known) }
                cookiesFirst = asksForSignIn(e.message)
            }
        }
        val reading = synchronized(readings) { known(url) ?: start(url, signIn = true, cookiesFirst) }
        return try {
            reading.video.await()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            synchronized(readings) { readings.remove(readingKey(url), reading) }
            throw e
        }
    }

    private suspend fun read(url: String, reading: Reading, signIn: Boolean, cookiesFirst: Boolean): SocialVideo {
        ensureReady()
        return withContext(Dispatchers.IO) {
            var signedIn = false
            val fetch = { cookies: File? ->
                if (reading.stopped) throw YoutubeDL.CanceledException()
                val request = YoutubeDLRequest(url)
                    .addOption("--no-playlist")
                    .addOption("--dump-json")
                    .addOption("--cache-dir", cacheDir)
                cookies?.let { request.addOption("--cookies", it.absolutePath) }
                signedIn = cookies != null
                execute(request, reading.id).out
            }
            val output = try {
                if (signIn) withSignIn(url, cookiesFirst, fetch) else fetch(null)
            } finally {
                // Also after a failure: an old yt-dlp is a common reason for one.
                updateLaterIfStale()
            }
            // The first line is the video; a post with several gives one line each.
            val video = parseYtDlpInfo(output.trim().substringBefore('\n'), Uri.parse(url).host.orEmpty())
            reading.file = saved.save(reading.id, output, signedIn)
            if (reading.file != null) {
                scope.launch {
                    delay(if (signedIn) SavedReadings.SIGNED_IN_KEEP_MS + 1000 else SavedReadings.KEEP_MS + 1000)
                    saved.prune()
                }
            }
            video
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
        val run = Run()
        runs[processId] = run
        try {
            return download(run, processId, url, format, dir, onProgress)
        } finally {
            runs.remove(processId, run)
        }
    }

    private suspend fun download(
        run: Run,
        processId: String,
        url: String,
        format: String,
        dir: File,
        onProgress: (bytes: Long, total: Long, speed: Long) -> Unit,
    ): File {
        // What the quality list was made from already holds the links, so the page is not read twice.
        val reading = claim(url)
        var cookiesFirst = false
        try {
            if (reading != null) {
                val answered = withTimeoutOrNull(READING_WAIT_MS) {
                    select<Unit> {
                        run.stopped.onAwait { throw YoutubeDL.CanceledException() }
                        reading.video.onAwait { }
                    }
                }
                if (answered == null) synchronized(readings) { drop(readingKey(url), reading) }
            }
        } catch (stopped: YoutubeDL.CanceledException) {
            throw stopped
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            cookiesFirst = asksForSignIn(e.message)
        }
        return withContext(Dispatchers.IO) {
            val source = reading?.file
            // It was read with cookies, so its links want them too.
            if (source != null && saved.isSignedIn(source)) cookiesFirst = true
            val held = source?.let { saved.hold(it, processId) }
            try {
                // The bytes start here, without waiting for Python to start. Whatever goes wrong,
                // yt-dlp takes over from the same part files.
                val plan = held?.let { directPlan(it.readText(), format) }
                val fetched = plan != null && run.fetch.fetch(plan.streams, dir, onProgress)
                if (run.stopped.isCompleted) throw YoutubeDL.CanceledException()
                ensureReady()
                if (plan != null && fetched) {
                    finish(run, plan, dir)?.let { media ->
                        val id = media.nameWithoutExtension.removePrefix(MEDIA_PREFIX)
                        return@withContext named(media, finishedName(id, plan.title, media.extension), onProgress)
                    }
                    if (run.stopped.isCompleted) throw YoutubeDL.CanceledException()
                }
                runYtDlp(run, processId, url, format, dir, held, cookiesFirst, if (fetched) null else onProgress)
            } finally {
                held?.delete()
                source?.takeIf(saved::isSignedIn)?.delete()
            }
            val media = dir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(MEDIA_PREFIX) && ".temp." !in it.name }
                ?.filter { it.extension !in setOf("part", "ytdl", "temp") }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("The site did not give a file.")
            val titles = File(dir, TITLES_FILE).takeIf { it.isFile }?.readText().orEmpty()
            named(media, finishedName(media, titles), onProgress)
        }
    }

    private fun named(media: File, name: String, onProgress: (bytes: Long, total: Long, speed: Long) -> Unit): File {
        val file = File(media.parentFile, name).takeIf { media.renameTo(it) } ?: media
        // The list shows the size of what was saved, not of the last stream fetched.
        onProgress(file.length(), file.length(), 0L)
        return file
    }

    /** Joins or converts the fetched streams with the bundled ffmpeg; null leaves that to yt-dlp. */
    private fun finish(run: Run, plan: DirectPlan, dir: File): File? {
        val media = File(dir, plan.fileName)
        if (plan.finish?.isEmpty() == true) return media.takeIf { it.isFile }
        val output = File(dir, "${media.nameWithoutExtension}.temp.${media.extension}")
        val arguments = plan.ffmpegArguments(dir, output) ?: return null
        // Where the library unpacks what its ffmpeg is linked against.
        val packages = File(context.noBackupFilesDir, "${YoutubeDL.baseName}/packages")
        val done = runCatching {
            val process = ProcessBuilder(listOf(File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so").path) + arguments)
                .redirectErrorStream(true)
                .apply { environment()["LD_LIBRARY_PATH"] = "$packages/python/usr/lib:$packages/ffmpeg/usr/lib" }
                .start()
            run.ffmpeg = process
            if (run.stopped.isCompleted) process.destroy()
            process.outputStream.close()
            process.inputStream.use { it.readBytes() }
            process.waitFor() == 0
        }.getOrDefault(false)
        run.ffmpeg = null
        // Copied streams keep their size, give or take the container.
        val least = if (media.extension == "mp3") 1L else plan.streams.sumOf { it.size } * 9 / 10
        if (!done || output.length() < least || !output.renameTo(media)) {
            output.delete()
            return null
        }
        plan.streams.map { File(dir, it.fileName) }.filter { it != media }.forEach { it.delete() }
        return media
    }

    /** Fetches what is still missing in [dir], then joins or converts it. */
    private fun runYtDlp(
        run: Run,
        processId: String,
        url: String,
        format: String,
        dir: File,
        saved: File?,
        cookiesFirst: Boolean,
        onProgress: ((bytes: Long, total: Long, speed: Long) -> Unit)?,
    ) {
        val fetch = { from: File?, cookies: File? ->
            if (run.stopped.isCompleted) throw YoutubeDL.CanceledException()
            val request = socialDownloadRequest(url, format, dir, cacheDir, from)
            cookies?.let { request.addOption("--cookies", it.absolutePath) }
            // Video and audio arrive one after the other; report them as one download.
            var finished = 0L
            var current = 0L
            var fetching = false
            execute(request, processId) { percent, _, line ->
                if (line.startsWith("[download] Destination:")) {
                    finished += current
                    current = 0L
                    fetching = true
                }
                val total = sizeIn(TOTAL, line)
                // Before the first destination it only names what is already there.
                if (fetching && total > 0 && percent >= 0) {
                    current = total
                    val done = finished + (total * (percent / 100f)).toLong()
                    onProgress?.invoke(done, finished + total, sizeIn(SPEED, line))
                }
            }
        }
        var info = saved
        withSignIn(url, cookiesFirst) { cookies ->
            val from = info
            info = null
            try {
                fetch(from, cookies)
            } catch (e: YoutubeDLException) {
                // The saved links ran out: read the page, with cookies if that is what it wants.
                if (from == null || (cookies == null && asksForSignIn(e.message))) throw e
                fetch(null, cookies)
            }
        }
    }

    /**
     * Runs [run] without cookies, and once more with the in-app browser's cookies for this site
     * only if the site asks for a sign in or a "not a bot" check. With [cookiesFirst] the site
     * has already asked, so the attempt without them is skipped.
     */
    private fun <T> withSignIn(url: String, cookiesFirst: Boolean, run: (cookies: File?) -> T): T {
        fun signedIn(): T? {
            val cookies = cookieFile(url) ?: return null
            return try {
                run(cookies)
            } finally {
                cookies.delete()
            }
        }
        if (cookiesFirst) signedIn()?.let { return it }
        return try {
            run(null)
        } catch (e: YoutubeDLException) {
            if (cookiesFirst || !asksForSignIn(e.message)) throw e
            signedIn() ?: throw e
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
        runs[processId]?.let {
            it.stopped.complete(Unit)
            it.fetch.stop()
            it.ffmpeg?.destroy()
        }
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
        const val READING_WAIT_MS = 3 * 60 * 1000L
        const val FIRST_UPDATE_WAIT_MS = 30_000L
        val TOTAL = Regex("""of\s+~?\s*([\d.]+)(KiB|MiB|GiB|B)""")
        val SPEED = Regex("""at\s+([\d.]+)(KiB|MiB|GiB|B)/s""")
    }
}
