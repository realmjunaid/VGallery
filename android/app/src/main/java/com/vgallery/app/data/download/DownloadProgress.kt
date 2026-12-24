package com.vgallery.app.data.download

/**
 * Turns an engine's raw progress callbacks into a few steady updates per second: too-frequent
 * calls are dropped, and the speed is smoothed so the number and the time left do not jump.
 */
internal class ProgressMeter(private val intervalMs: Long = 500L) {
    private var lastAt = -1L
    private var lastBytes = 0L
    private var speed = 0.0

    /** The speed to show with this update, or null when it comes too soon after the last one. */
    @Synchronized
    fun tick(bytes: Long, total: Long, reportedSpeed: Long, nowMs: Long): Long? {
        val finished = total > 0L && bytes >= total
        if (lastAt >= 0L && nowMs - lastAt < intervalMs && !finished) return null
        // Some sources (MEGA) report no speed of their own; measure it from the bytes.
        val sample = when {
            reportedSpeed > 0L -> reportedSpeed.toDouble()
            lastAt < 0L || nowMs <= lastAt -> 0.0
            else -> ((bytes - lastBytes) * 1000.0 / (nowMs - lastAt)).coerceAtLeast(0.0)
        }
        speed = if (speed <= 0.0) sample else speed * 0.6 + sample * 0.4
        lastAt = nowMs
        lastBytes = bytes
        return if (finished) 0L else speed.toLong()
    }
}

/** Running, but no byte has arrived yet: a bar at 0% and "0 B/s" would look stuck. */
val DownloadItem.isStarting: Boolean
    get() = status == DownloadStatus.RUNNING && bytesDownloaded <= 0L

/** 0..1, or null when the size is unknown or nothing has arrived yet. */
val DownloadItem.progressFraction: Float?
    get() = when {
        status == DownloadStatus.COMPLETED -> 1f
        isStarting || totalBytes <= 0L -> null
        else -> (bytesDownloaded.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat()
    }

/** The status line shared by the list and the notifications: `45% · 1.2 MB/s · 2m left · 268 MB`. */
fun DownloadItem.progressText(): String {
    val percent = progressFraction?.let { "${(it * 100).toInt()}%" }
    val size = when {
        totalBytes > 0L -> DownloadNotifier.formatBytes(totalBytes)
        bytesDownloaded > 0L -> DownloadNotifier.formatBytes(bytesDownloaded)
        else -> null
    }
    return when {
        // A social page is read by yt-dlp first, which takes a while.
        isStarting -> if (format != null) "Preparing…" else "Connecting…"
        // Every byte is here; joining the streams or copying to Downloads is still going on.
        status == DownloadStatus.RUNNING && totalBytes > 0L && bytesDownloaded >= totalBytes -> "Finishing…"
        status == DownloadStatus.RUNNING -> listOfNotNull(
            percent,
            speedBytesPerSec.takeIf { it > 0L }?.let(DownloadNotifier::formatSpeed),
            secondsLeft(totalBytes - bytesDownloaded, speedBytesPerSec)?.let(::formatTimeLeft),
            size,
        ).joinToString(" · ")
        status == DownloadStatus.PAUSED ->
            listOfNotNull("Paused", percent.takeIf { bytesDownloaded > 0L }, size).joinToString(" · ")
        else -> size.orEmpty()
    }
}

private fun secondsLeft(bytesLeft: Long, speed: Long): Long? =
    if (speed <= 0L || bytesLeft <= 0L) null else (bytesLeft + speed - 1) / speed

fun formatTimeLeft(seconds: Long): String = when {
    seconds < 60L -> "${seconds}s left"
    seconds < 3600L -> "${(seconds + 59) / 60}m left"
    seconds < 86_400L -> "${seconds / 3600}h ${seconds % 3600 / 60}m left"
    else -> "over a day left"
}

/** Everything in flight, added up for the line above the list and the ongoing notification. */
data class DownloadSummary(
    val active: Int,
    val queued: Int,
    val speed: Long,
    /** 0..1 over the running downloads whose size is known; null when none is. */
    val fraction: Float?,
    /** Null unless every running download has a known size and data is arriving. */
    val secondsLeft: Long?,
) {
    /** `3 active · 4.2 MB/s · 2m left` */
    val text: String
        get() = listOfNotNull(
            "$active active",
            speed.takeIf { it > 0L }?.let(DownloadNotifier::formatSpeed),
            secondsLeft?.let(::formatTimeLeft),
        ).joinToString(" · ")
}

fun summarize(items: List<DownloadItem>): DownloadSummary {
    val running = items.filter { it.status == DownloadStatus.RUNNING }
    val known = running.filter { it.totalBytes > 0L }
    val total = known.sumOf { it.totalBytes }
    val done = known.sumOf { it.bytesDownloaded.coerceIn(0L, it.totalBytes) }
    val speed = running.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
    return DownloadSummary(
        active = running.size,
        queued = items.count { it.status == DownloadStatus.QUEUED },
        speed = speed,
        fraction = if (total > 0L && done > 0L) (done.toDouble() / total).toFloat() else null,
        secondsLeft = if (known.size == running.size) secondsLeft(total - done, speed) else null,
    )
}

/** What went wrong with a download, and whether trying again at once could help. */
data class DownloadFailure(val text: String, val retryNow: Boolean)

/** Turns the engine's exceptions into one line that says what the user can do. */
fun describeFailure(error: Throwable): DownloadFailure {
    val message = error.message.orEmpty()
    val http = Regex("""HTTP (\d{3})""").find(message)?.groupValues?.get(1)?.toInt()
    fun has(vararg words: String) = words.any { message.contains(it, ignoreCase = true) }
    return when {
        has("ENOSPC", "No space") ->
            DownloadFailure("Storage is full. Free up space, then retry.", false)
        http == 401 || http == 403 || has("Forbidden") ->
            DownloadFailure("The site refused this download (${http ?: 403}). Open its page in the browser, then retry.", false)
        http == 404 || http == 410 ->
            DownloadFailure("The file is no longer at this link ($http).", false)
        http == 429 ->
            DownloadFailure("Too many downloads from this site (429). Wait a few minutes, then retry.", false)
        http != null && http >= 500 ->
            DownloadFailure("The site has a problem right now ($http). Retry later.", true)
        http != null ->
            DownloadFailure("The site answered with an error ($http).", true)
        error is java.net.UnknownHostException || error is java.net.ConnectException ||
            error is java.net.NoRouteToHostException ->
            DownloadFailure("Could not reach the site. Check your connection, then retry.", true)
        error is java.net.SocketTimeoutException ->
            DownloadFailure("The site stopped responding. Retry to continue.", true)
        error is javax.net.ssl.SSLException || error is java.net.SocketException ||
            error is java.io.EOFException || has("incomplete", "unexpected end of stream") ->
            DownloadFailure("The connection dropped. Retry to continue.", true)
        has("file was empty") ->
            DownloadFailure("The site sent an empty file.", true)
        // The rest already read well: the social downloader words its own errors.
        else -> DownloadFailure(message.ifBlank { "The download failed." }, error is java.io.IOException)
    }
}

/**
 * Hands queued downloads whose time has come to the free slots, in list order.
 * Returns the new list and what was started.
 */
internal fun claimQueued(
    items: List<DownloadItem>,
    freeSlots: Int,
    nowMs: Long,
): Pair<List<DownloadItem>, List<DownloadItem>> {
    val started = items.asSequence()
        .filter { it.status == DownloadStatus.QUEUED && it.scheduledAtMs <= nowMs }
        .take(freeSlots.coerceAtLeast(0))
        .map { it.copy(status = DownloadStatus.RUNNING, errorMessage = null, updatedAt = nowMs) }
        .toList()
    if (started.isEmpty()) return items to started
    val byId = started.associateBy { it.id }
    return items.map { byId[it.id] ?: it } to started
}
