package com.vgallery.app

import com.vgallery.app.data.download.DirectFetch
import com.vgallery.app.data.download.DirectStream
import com.vgallery.app.data.download.directPlan
import com.vgallery.app.data.download.finishedName
import com.vgallery.app.data.download.parseYtDlpInfo
import com.vgallery.app.data.download.pickStreams
import com.vgallery.app.data.download.shortTitle
import com.vgallery.app.data.download.ytDlpFormats
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class DirectStreamsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun reading(name: String) = javaClass.getResource("/$name.json")!!.readText()

    private fun picked(name: String, format: String): String? {
        val info = JSONObject(reading(name))
        return pickStreams(ytDlpFormats(info), format)
            ?.joinToString("+") { info.optJSONArray("formats")!!.optJSONObject(it.index)!!.optString("format_id") }
    }

    /** Each answer is what yt-dlp itself printed for the same reading and options. */
    @Test
    fun picksWhatYtDlpPicks() {
        val every = mapOf(
            "v:best" to "315+258", "v:2160" to "315+258", "v:1440" to "308+258", "v:1080" to "299+258",
            "v:720" to "298+258", "v:480" to "244+258", "v:360" to "243+258", "v:240" to "242+258",
            "v:144" to "278+258", "a:m4a" to "258",
        )
        every.forEach { (format, ids) -> assertEquals(format, ids, picked("ytdlp-info", format)) }
        // Nothing in the list is left unchecked, and its sizes are those same streams.
        val info = JSONObject(reading("ytdlp-info"))
        val listed = info.optJSONArray("formats")!!
        val sizes = (0 until listed.length()).map { listed.optJSONObject(it)!! }
            .associate { it.optString("format_id") to it.optLong("filesize", 0L) }
        parseYtDlpInfo(reading("ytdlp-info"), "").options.filter { it.format != "a:mp3" }.forEach { option ->
            assertEquals(option.format, every.getValue(option.format).split('+').sumOf { sizes.getValue(it) }, option.sizeBytes)
        }
        assertEquals("134+140-23", picked("ytdlp-dubbed", "v:360"))
        assertEquals("247+140-23", picked("ytdlp-dubbed", "v:720"))
        assertEquals("137+140-23", picked("ytdlp-dubbed", "v:1080"))
        assertEquals("140-23", picked("ytdlp-dubbed", "a:m4a"))
        // Not offered: the next lower size, never a guess above it.
        assertEquals("137+140-23", picked("ytdlp-dubbed", "v:1440"))
    }

    @Test
    fun namesAreTheOnesYtDlpLooksFor() {
        val streams = directPlan(reading("ytdlp-dubbed"), "v:720")!!.streams
        assertEquals(listOf("media-0e3GPea1Tyg.f247.webm", "media-0e3GPea1Tyg.f140-23.m4a"), streams.map { it.fileName })
        assertEquals(216_298_439L, streams[0].size)
        assertEquals(mapOf("User-Agent" to "UA"), streams[0].headers)
        assertEquals("media-0e3GPea1Tyg.m4a", directPlan(reading("ytdlp-dubbed"), "a:mp3")!!.streams.single().fileName)
    }

    @Test
    fun whatOnlyYtDlpCanFetchIsLeftToIt() {
        fun one(id: String = "abc", extra: String = "", protocol: String = "https", size: Long = 9) =
            directPlan(
                """{"id":"$id","formats":[{"format_id":"0","ext":"mp4","width":720,"height":1280,"vcodec":"h264","acodec":"aac",
                "url":"https://cdn.example/v","protocol":"$protocol","filesize":$size$extra}]}""",
                "v:best",
            )
        assertEquals("media-abc.mp4", one()!!.streams.single().fileName)
        assertNull("a playlist", one(protocol = "m3u8_native"))
        assertNull("cookies", one(extra = ""","cookies":"a=b; Domain=.x.com""""))
        assertNull("unknown size", one(size = 0))
        assertNull("a name that could leave the folder", one(id = "../../x"))
        assertNull(directPlan("oops", "v:best"))
    }

    /** The options yt-dlp gives ffmpeg for the same work. */
    @Test
    fun ffmpegGetsYtDlpsOptions() {
        fun plan(format: String) = directPlan(reading("ytdlp-dubbed"), format)!!
        val video = plan("v:720")
        assertEquals("media-0e3GPea1Tyg.mp4", video.fileName)
        assertEquals(
            listOf(
                "-y", "-loglevel", "error",
                "-i", "file:${File("d", video.streams[0].fileName).path}",
                "-i", "file:${File("d", video.streams[1].fileName).path}",
                "-c", "copy", "-map", "0:v:0", "-map", "1:a:0", "-movflags", "+faststart", "file:out.mp4",
            ),
            video.ffmpegArguments(File("d"), File("out.mp4")),
        )
        assertEquals("media-0e3GPea1Tyg.mp3", plan("a:mp3").fileName)
        assertTrue("libmp3lame" in plan("a:mp3").finish!!)
        assertEquals("media-0e3GPea1Tyg.m4a", plan("a:m4a").fileName)
        assertEquals("a fragmented m4a is rewritten", listOf("-c", "copy", "-f", "mp4"), plan("a:m4a").finish!!.takeLast(4))
    }

    @Test
    fun aTitleIsCutLikeYtDlpCutsIt() {
        assertEquals("a".repeat(60), shortTitle("a".repeat(61)))
        assertEquals("\u0995".repeat(20), shortTitle("\u0995".repeat(40)))
        assertEquals("a".repeat(58), shortTitle("a".repeat(58) + "\uD83D\uDE00"))
    }

    private class Site(private val data: ByteArray, private val breakAt: Int = -1, private val code: Int = 206) {
        val asked = mutableListOf<String>()

        fun open(url: URL) = object : HttpURLConnection(url) {
            private var from = 0
            private var to = 0
            override fun setRequestProperty(key: String, value: String) {
                if (key != "Range") return
                asked += value
                val (a, b) = value.removePrefix("bytes=").split('-').map { it.toInt() }
                from = a
                to = b
            }
            override fun getResponseCode() = code
            override fun getHeaderField(name: String?) = "bytes $from-$to/${data.size}"
            override fun getInputStream(): java.io.InputStream {
                val end = if (breakAt in (from + 1)..to) breakAt else to + 1
                val body = data.copyOfRange(from, end).inputStream()
                return if (end == to + 1) body else object : java.io.InputStream() {
                    override fun read(): Int = body.read().also { if (it < 0) throw IOException("lost") }
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        body.read(b, off, len).also { if (it < 0) throw IOException("lost") }
                }
            }
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
        }
    }

    private val data = ByteArray(11 * 1024 * 1024) { (it * 31 % 251).toByte() }
    private fun stream(size: Long = data.size.toLong()) = DirectStream("https://cdn.example/v", emptyMap(), "media-a.mp4", size, 0L)

    @Test
    fun fetchesInPiecesAndGoesOnAfterALostConnection() {
        val site = Site(data, breakAt = 5_000_000)
        var last = 0L
        assertTrue(DirectFetch(site::open).fetch(listOf(stream()), folder.root) { bytes, total, _ ->
            assertTrue(bytes in last..total)
            last = bytes
        })
        assertArrayEquals(data, File(folder.root, "media-a.mp4").readBytes())
        assertEquals("bytes=5000000-${data.size - 1}", site.asked[1])
        assertFalse(File(folder.root, "media-a.mp4.part").exists())
    }

    @Test
    fun aResumeAsksOnlyForTheRest() {
        File(folder.root, "media-a.mp4.part").writeBytes(data.copyOf(10_000_000))
        val site = Site(data)
        assertTrue(DirectFetch(site::open).fetch(listOf(stream()), folder.root) { _, _, _ -> })
        assertEquals(listOf("bytes=10000000-${data.size - 1}"), site.asked)
        assertArrayEquals(data, File(folder.root, "media-a.mp4").readBytes())
    }

    @Test
    fun aRefusedLinkIsLeftToYtDlpWithNothingSpoiled() {
        File(folder.root, "media-a.mp4.part").writeBytes(data.copyOf(100))
        assertFalse(DirectFetch(Site(data, code = 403)::open).fetch(listOf(stream()), folder.root) { _, _, _ -> })
        assertFalse(DirectFetch(Site(data, code = 200)::open).fetch(listOf(stream()), folder.root) { _, _, _ -> })
        assertFalse("another file", DirectFetch(Site(data)::open).fetch(listOf(stream(5_000L)), folder.root) { _, _, _ -> })
        assertEquals(100L, File(folder.root, "media-a.mp4.part").length())
    }

    @Test
    fun aPauseKeepsThePartFile() {
        lateinit var fetch: DirectFetch
        fetch = DirectFetch(Site(data)::open)
        assertFalse(fetch.fetch(listOf(stream()), folder.root) { _, _, _ -> fetch.stop() })
        val part = File(folder.root, "media-a.mp4.part").readBytes()
        assertTrue(part.isNotEmpty() && part.size < data.size)
        assertArrayEquals(data.copyOf(part.size), part)
    }

    @Test
    fun theFinishedFileGetsItsTitle() {
        assertEquals("Me_ at the zoo [a-1].mp4", finishedName(File("media-a-1.mp4"), "zz\tOther\na-1\tMe/ at the zoo\n"))
        assertEquals("video [x].mp3", finishedName(File("media-x.mp3"), ""))
    }
}
