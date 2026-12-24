package com.vgallery.app.data.download

import org.json.JSONObject
import java.io.File

/** One stream a site offers, with only what choosing it and its size needs. */
internal data class SocialFormat(
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double = 0.0,
    val videoRate: Double = -1.0,
    val audioRate: Double = -1.0,
    val totalRate: Double = -1.0,
    val size: Long = 0L,
    val isM4a: Boolean = false,
    val codec: String = "",
    val quality: Double = -1.0,
    val channels: Int = 0,
    /** yt-dlp's language_preference: the original audio track wins over dubbed ones. */
    val language: Int = -1,
    /** Plain https before http before streamed playlists. */
    val transport: Int = 3,
    /** What the site's reader thinks of it; damaged streams are far below the default. */
    val preference: Double = -1.0,
    /** Its place in the site's list. */
    val index: Int = -1,
)

/** The order [SocialDownloader.download] asks yt-dlp for: "lang,res,fps,proto,vbr,abr". */
private fun downloadOrder(res: Int?) = compareBy<SocialFormat> { it.preference }
    .thenBy { it.language }
    // The largest size up to the asked one, else the smallest above it.
    .thenBy { val side = minOf(it.width, it.height); if (res == null || side <= res) side else -side }
    .thenBy { it.fps }
    .thenBy { it.transport }
    .thenBy { it.videoRate }
    .thenBy { it.audioRate }
    .thenBy { it.totalRate }
    // YouTube lists a second version with even loudness at the same rate and a lower quality.
    .thenBy { it.quality }

/** yt-dlp's own order for YouTube, which the audio downloads use. */
private val AUDIO_ORDER = compareBy<SocialFormat> { it.preference }
    .thenBy { it.quality }
    .thenBy { it.channels }
    .thenBy { if (it.codec.startsWith("mp4a")) 2 else if (it.codec.startsWith("ec")) 1 else 0 }
    .thenBy { it.language }
    .thenBy { it.size }

/** The streams yt-dlp picks for a choice; not [sure] when two are equally good here. */
private class Choice(val streams: List<SocialFormat>, val sure: Boolean)

/** Shared by the sizes in the list and by the download itself, so both mean the same streams. */
private fun choose(formats: List<SocialFormat>, format: String): Choice? {
    fun best(from: List<SocialFormat>, order: Comparator<SocialFormat>): Choice? {
        val top = from.maxWithOrNull(order) ?: return null
        return Choice(listOf(top), from.count { order.compare(it, top) == 0 } == 1)
    }
    val audioOnly = formats.filter { it.hasAudio && !it.hasVideo }
    if (format.startsWith("a:")) return best(audioOnly.filter { it.isM4a }.ifEmpty { audioOnly }, AUDIO_ORDER)
    val video = best(formats.filter { it.hasVideo }, downloadOrder(format.substringAfter(':').toIntOrNull())) ?: return null
    if (video.streams[0].hasAudio) return video
    val audio = best(audioOnly, downloadOrder(null)) ?: return Choice(video.streams, sure = false)
    return Choice(video.streams + audio.streams, video.sure && audio.sure)
}

/**
 * The streams yt-dlp picks for [format] ("v:720", "v:best", "a:m4a"): one with sound, or a video
 * and an audio stream. Null when that is not certain, since yt-dlp then looks further.
 */
internal fun pickStreams(formats: List<SocialFormat>, format: String): List<SocialFormat>? =
    choose(formats, format)?.takeIf { it.sure }?.streams

/** The choices for [formats], each with the size of the streams the download will pick. */
internal fun socialOptions(formats: List<SocialFormat>): List<SocialOption> {
    // An unknown part would make the sum a wrong promise, so then no size is shown.
    fun size(format: String) = choose(formats, format)?.streams
        ?.takeIf { all -> all.all { it.size > 0 } }?.sumOf { it.size } ?: 0L
    // yt-dlp's "res" is the shorter side, so vertical videos get the usual labels too.
    val video = formats.filter { it.hasVideo && it.width > 0 && it.height > 0 }
        .map { minOf(it.width, it.height) }
        .filter { it >= 144 }
        .distinct()
        .sortedDescending()
        .map { SocialOption("${it}p · MP4", "v:$it", false, size("v:$it")) }
        .ifEmpty { listOf(SocialOption("Best quality", "v:best", false, 0L)) }
    return video + listOf(
        SocialOption("Audio · M4A", "a:m4a", true, size("a:m4a")),
        SocialOption("Audio · MP3", "a:mp3", true, 0L),
    )
}

private fun JSONObject.text(name: String, max: Int): String? =
    if (isNull(name)) null else optString(name).filterNot { it.isISOControl() }.trim().take(max).ifEmpty { null }

/** A number that may be written as text; null when it is missing or not in 0..[max]. */
private fun JSONObject.number(name: String, max: Double): Double? =
    if (isNull(name)) null else optString(name).toDoubleOrNull()?.takeIf { it in 0.0..max }

private const val MAX_BYTES = 1e13
private const val MAX_RATE = 1e9
private const val MAX_SIDE = 20_000.0

/** The streams in yt-dlp's reading of a video, without the protected ones it never picks. */
internal fun ytDlpFormats(info: JSONObject): List<SocialFormat> {
    val list = info.optJSONArray("formats") ?: return emptyList()
    return (0 until list.length()).mapNotNull { index -> list.optJSONObject(index)?.let { index to it } }
        .filterNot { (_, f) -> f.optBoolean("has_drm", false) }
        .map { (index, f) ->
            fun rate(name: String) = f.number(name, MAX_RATE) ?: -1.0
            SocialFormat(
                hasVideo = f.text("vcodec", 40) != "none",
                hasAudio = f.text("acodec", 40) != "none",
                width = f.number("width", MAX_SIDE)?.toInt() ?: 0,
                height = f.number("height", MAX_SIDE)?.toInt() ?: 0,
                fps = f.number("fps", 1000.0) ?: 0.0,
                videoRate = rate("vbr"),
                audioRate = rate("abr"),
                totalRate = rate("tbr"),
                size = (f.number("filesize", MAX_BYTES) ?: f.number("filesize_approx", MAX_BYTES))?.toLong() ?: 0L,
                isM4a = f.text("ext", 10) == "m4a",
                codec = f.text("acodec", 40).orEmpty(),
                quality = rate("quality"),
                channels = f.number("audio_channels", 64.0)?.toInt() ?: 0,
                language = f.optInt("language_preference", -1),
                transport = when (f.text("protocol", 40)) {
                    "https" -> 3
                    "http" -> 2
                    "m3u8", "m3u8_native" -> 1
                    else -> 0
                },
                preference = if (f.isNull("preference")) -1.0 else f.optString("preference").toDoubleOrNull() ?: -1.0,
                index = index,
            )
        }
}

/** Reads yt-dlp's --dump-json line. */
internal fun parseYtDlpInfo(json: String, fallbackTitle: String): SocialVideo {
    val info = JSONObject(json)
    val formats = ytDlpFormats(info)
    return SocialVideo(
        title = info.text("title", 300) ?: fallbackTitle,
        options = socialOptions(formats),
        thumbnail = info.text("thumbnail", 2000),
        uploader = info.text("uploader", 200),
        duration = info.number("duration", 1e8)?.toInt() ?: 0,
    )
}

/** The id of the YouTube video at [url], or null. */
fun youTubeVideoId(url: String): String? {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "https") return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
    val path = uri.path.orEmpty()
    val id = when {
        path == "/watch" -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.drop(2)
        path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
        else -> null
    }
    return id?.takeIf { YOUTUBE_ID.matches(it) }
}

/** The same for every address of one video: sites add tracking to it while the page is open. */
internal fun readingKey(url: String): String = youTubeVideoId(url) ?: url.trim().substringBefore('#')

private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")
private const val MAX_PAGE_JSON = 300_000
private const val MAX_PAGE_FORMATS = 300

/**
 * The qualities YouTube's own player lists for video [id], as read out of the page. The page can
 * say anything, so nothing here becomes more than text, numbers and the app's own format names.
 */
fun parseYouTubePage(raw: String?, id: String): SocialVideo? {
    if (raw == null || raw.length > MAX_PAGE_JSON || !raw.startsWith("{")) return null
    val page = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (page.text("id", 20) != id) return null
    val list = page.optJSONArray("formats") ?: return null
    val formats = (0 until minOf(list.length(), MAX_PAGE_FORMATS)).mapNotNull { index ->
        val f = list.optJSONObject(index) ?: return@mapNotNull null
        val mime = f.text("mime", 200) ?: return@mapNotNull null
        val isVideo = mime.startsWith("video/")
        if (!isVideo && !mime.startsWith("audio/")) return@mapNotNull null
        val rate = f.number("bitrate", MAX_RATE * 1000)?.div(1000) ?: -1.0
        val track = f.text("track", 200).orEmpty().lowercase()
        SocialFormat(
            hasVideo = isVideo,
            hasAudio = !isVideo,
            width = f.number("width", MAX_SIDE)?.toInt() ?: 0,
            height = f.number("height", MAX_SIDE)?.toInt() ?: 0,
            fps = f.number("fps", 1000.0) ?: 0.0,
            videoRate = if (isVideo) rate else 0.0,
            audioRate = if (isVideo) 0.0 else rate,
            totalRate = rate,
            size = f.number("size", MAX_BYTES)?.toLong() ?: 0L,
            isM4a = mime.startsWith("audio/mp4"),
            codec = mime.substringAfter("codecs=\"", "").substringBefore('"'),
            quality = when (f.text("audioQuality", 40)) {
                "AUDIO_QUALITY_HIGH" -> 4.0
                "AUDIO_QUALITY_MEDIUM" -> 3.0
                "AUDIO_QUALITY_LOW" -> 2.0
                else -> 0.0
            } - if (f.optBoolean("drc", false)) 0.5 else 0.0,
            channels = f.number("channels", 64.0)?.toInt() ?: 0,
            // The same values yt-dlp gives these tracks.
            language = when {
                "descriptive" in track -> -10
                "original" in track -> 10
                f.optBoolean("mainTrack", false) -> 5
                else -> -1
            },
        )
    }
    if (formats.none { it.hasVideo && it.width > 0 && it.height > 0 }) return null
    return SocialVideo(
        title = page.text("title", 200) ?: "video",
        options = socialOptions(formats),
        // Built from the checked id: the page does not choose what the app loads.
        thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        uploader = page.text("author", 100),
        duration = page.number("seconds", 1e8)?.toInt() ?: 0,
    )
}

/**
 * yt-dlp's readings kept as files, so a download starts from one instead of reading the page
 * again. They hold links that expire, and for a signed-in reading the site's cookies, so they
 * are few and short-lived.
 */
internal class SavedReadings(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    /** Saves yt-dlp's [output], or returns null when it cannot stand in for the page. */
    fun save(name: String, output: String, signedIn: Boolean): File? {
        // One line is one video; a post with several has to be read from its page again.
        val json = output.trim()
        if (json.isEmpty() || '\n' in json) return null
        val info = runCatching { JSONObject(json) }.getOrNull() ?: return null
        // A live stream's links change while it runs.
        if (info.optBoolean("is_live", false) || info.optJSONArray("formats") == null) return null
        return runCatching {
            dir.mkdirs()
            val file = File(dir, name + if (signedIn) SIGNED_IN else ".json")
            file.writeText(json)
            file.setLastModified(clock())
            prune()
            file
        }.getOrNull()
    }

    /** A copy for one download, which outlives the limits below; the download deletes it. */
    fun hold(file: File, name: String): File? =
        if (!isUsable(file)) null else runCatching { file.copyTo(File(dir, name + HELD), overwrite = true) }.getOrNull()

    fun isSignedIn(file: File) = file.name.endsWith(SIGNED_IN)

    fun isUsable(file: File): Boolean {
        val limit = if (isSignedIn(file)) SIGNED_IN_KEEP_MS else KEEP_MS
        // A second of slack: some file systems round the time.
        return file.isFile && clock() - file.lastModified() in -1000L..limit
    }

    /** Drops what is too old, then the oldest above [KEEP_COUNT]. */
    fun prune() {
        val (usable, old) = dir.listFiles().orEmpty().filterNot { it.name.endsWith(HELD) }.partition(::isUsable)
        (old + usable.sortedByDescending { it.lastModified() }.drop(KEEP_COUNT)).forEach { it.delete() }
    }

    fun clear() {
        dir.deleteRecursively()
    }

    companion object {
        const val KEEP_MS = 30 * 60 * 1000L
        const val SIGNED_IN_KEEP_MS = 5 * 60 * 1000L
        const val KEEP_COUNT = 8
        private const val SIGNED_IN = ".signed.json"
        private const val HELD = ".held"
    }
}
