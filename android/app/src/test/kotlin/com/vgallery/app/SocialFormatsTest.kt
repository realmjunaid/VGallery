package com.vgallery.app

import com.vgallery.app.data.download.SavedReadings
import com.vgallery.app.data.download.parseYouTubePage
import com.vgallery.app.data.download.parseYtDlpInfo
import com.vgallery.app.data.download.readingKey
import com.vgallery.app.data.download.socialDownloadRequest
import com.vgallery.app.data.download.youTubeVideoId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SocialFormatsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val id = "aqz-KE-bpKQ"

    /** A real yt-dlp reading, cut down to the fields and streams that matter. */
    private val info = javaClass.getResource("/ytdlp-info.json")!!.readText()

    @Test
    fun sizesAreThoseOfTheStreamsYtDlpPicks() {
        val sizes = parseYtDlpInfo(info, "x").options.associate { it.format to it.sizeBytes }
        // Checked with yt-dlp itself: "-f bv*+ba/b -S lang,res:N,fps,proto,vbr,abr" on this reading.
        val audio = 30_767_611L // 258
        assertEquals(1_468_852_876L + audio, sizes["v:2160"]) // 315+258
        assertEquals(282_209_171L + audio, sizes["v:1080"]) // 299+258
        assertEquals(159_981_757L + audio, sizes["v:720"]) // 298+258
        assertEquals(25_547_214L + audio, sizes["v:360"]) // 243+258
        assertEquals(5_475_167L + audio, sizes["v:144"]) // 278+258
        assertEquals(audio, sizes["a:m4a"])
        assertEquals(0L, sizes["a:mp3"])
    }

    @Test
    fun theOriginalAudioTrackCountsNotABiggerDub() {
        val json = """{"title":"t","formats":[
            {"ext":"mp4","vcodec":"avc1","acodec":"none","width":720,"height":1280,"vbr":900.5,"filesize":1000,"protocol":"https"},
            {"ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":128,"filesize":100,"language_preference":10,"protocol":"https"},
            {"ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":130,"filesize":300,"language_preference":-1,"protocol":"https"}]}"""
        val sizes = parseYtDlpInfo(json, "x").options.associate { it.format to it.sizeBytes }
        assertEquals(1100L, sizes["v:720"])
        assertEquals(100L, sizes["a:m4a"])
    }

    @Test
    fun aVideoThatHasSoundIsNotCountedTwice() {
        val json = """{"formats":[
            {"vcodec":"h264","acodec":"aac","width":576,"height":1024,"tbr":900,"filesize":500,"protocol":"https"},
            {"vcodec":"none","acodec":"mp3","filesize":70,"protocol":"https"}]}"""
        val video = parseYtDlpInfo(json, "tiktok.com")
        assertEquals("tiktok.com", video.title)
        assertEquals(500L, video.options.first { it.format == "v:576" }.sizeBytes)
    }

    private fun page(id: String = this.id, title: String = "Bunny", extra: String = "") = """{"id":"$id","title":"$title",
        "author":"Blender","seconds":"635","formats":[
        {"mime":"video/webm; codecs=\"vp9\"","width":3840,"height":2160,"fps":60,"bitrate":18517889,"size":"1468852876"},
        {"mime":"video/mp4; codecs=\"av01\"","width":3840,"height":2160,"fps":60,"bitrate":8844395,"size":"701544095"},
        {"mime":"video/mp4; codecs=\"avc1\"","width":1280,"height":720,"fps":30,"bitrate":3000000,"size":"294822632"},
        {"mime":"video/mp4; codecs=\"avc1\"","width":1280,"height":720,"fps":60,"bitrate":2016896,"size":"159981757"},
        {"mime":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":129481,"size":"10271496","audioQuality":"AUDIO_QUALITY_MEDIUM","channels":2},
        {"mime":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":387853,"size":"30767611","audioQuality":"AUDIO_QUALITY_HIGH","channels":6},
        {"mime":"audio/mp4; codecs=\"ec-3\"","bitrate":384105,"size":"30468811","audioQuality":"AUDIO_QUALITY_HIGH","channels":6}
        $extra]}"""

    @Test
    fun thePageGivesTheSameChoicesAsYtDlp() {
        val quick = parseYouTubePage(page(), id)!!
        val full = parseYtDlpInfo(info, "x").options.associate { it.format to it.sizeBytes }
        assertEquals(listOf("v:2160", "v:720", "a:m4a", "a:mp3"), quick.options.map { it.format })
        quick.options.forEach { assertEquals(it.format, full[it.format], it.sizeBytes) }
        assertEquals(635, quick.duration)
        assertEquals("https://i.ytimg.com/vi/$id/hqdefault.jpg", quick.thumbnail)
    }

    @Test
    fun aPageThatIsWrongOrHostileIsNotUsed() {
        assertNull(parseYouTubePage(null, id))
        assertNull(parseYouTubePage("null", id))
        assertNull(parseYouTubePage("{", id))
        assertNull(parseYouTubePage("\"text\"", id))
        assertNull("another video", parseYouTubePage(page(id = "jNQXAC9IVRw"), id))
        assertNull("no formats", parseYouTubePage("""{"id":"$id","formats":7}""", id))
        assertNull("too long", parseYouTubePage(page(title = "a".repeat(300_001)), id))
        assertEquals(200, parseYouTubePage(page(title = "a".repeat(5000)), id)!!.title.length)
        val odd = parseYouTubePage(
            page(
                extra = """,{"mime":"video/mp4","width":"NaN","height":-5},{"mime":5},7,null,
                {"mime":"video/mp4","width":1920,"height":1080,"size":"1e99","bitrate":"x"}""",
            ),
            id,
        )!!
        assertEquals(listOf("v:2160", "v:1080", "v:720"), odd.options.filter { !it.isAudio }.map { it.format })
        assertEquals("an absurd size is no size", 0L, odd.options.first { it.format == "v:1080" }.sizeBytes)
    }

    @Test
    fun onlyYouTubeVideoPagesHaveAnId() {
        assertEquals(id, youTubeVideoId("https://m.youtube.com/watch?app=m&v=$id&t=3"))
        assertEquals(id, youTubeVideoId("https://www.youtube.com/shorts/$id?feature=share"))
        assertNull(youTubeVideoId("https://m.youtube.com/watch?v=');alert(1)//"))
        assertEquals(readingKey("https://m.youtube.com/watch?v=$id"), readingKey("https://www.youtube.com/watch?v=$id&pp=x#menu"))
        assertNull(youTubeVideoId("https://m.youtube.com/"))
        assertNull(youTubeVideoId("https://notyoutube.com/watch?v=$id"))
        assertNull(youTubeVideoId("http://m.youtube.com/watch?v=$id"))
    }

    @Test
    fun aSavedReadingReplacesTheUrlAndKeepsTheSameChoice() {
        val dir = File("out")
        val url = "https://youtu.be/$id"
        for (format in listOf("v:720", "v:best", "a:mp3")) {
            val fromPage = socialDownloadRequest(url, format, dir, "cache", null).buildCommand()
            val file = File("r.json")
            val fromFile = socialDownloadRequest(url, format, dir, "cache", file).buildCommand()
            assertEquals(url, fromPage.last())
            assertFalse(url in fromFile)
            assertTrue("media-%(id)s.%(ext)s" in fromPage[fromPage.indexOf("-o") + 1])
            assertEquals(fromPage - url, fromFile - "--load-info-json" - file.absolutePath)
        }
        assertTrue("lang,res:720,fps,proto,vbr,abr" in socialDownloadRequest(url, "v:720", dir, "c", null).buildCommand())
    }

    @Test
    fun onlyOneFinishedVideoIsSaved() {
        val saved = SavedReadings(File(folder.root, "r"))
        val file = saved.save("a", info, signedIn = false)
        assertNotNull(file)
        assertEquals(info.trim(), file!!.readText())
        assertNull("several videos", saved.save("b", info.trim() + "\n" + info, signedIn = false))
        assertNull("live", saved.save("c", """{"is_live":true,"formats":[]}""", signedIn = false))
        assertNull(saved.save("d", "", signedIn = false))
        assertNull(saved.save("e", "oops", signedIn = false))
    }

    @Test
    fun savedReadingsAreFewAndShortLived() {
        var now = 1_700_000_000_000L
        val dir = File(folder.root, "r")
        val saved = SavedReadings(dir) { now }
        val plain = saved.save("plain", info, signedIn = false)!!
        val signed = saved.save("signed", info, signedIn = true)!!
        assertTrue(saved.isUsable(plain) && saved.isUsable(signed))

        now += SavedReadings.SIGNED_IN_KEEP_MS + 2000
        assertFalse(saved.isUsable(signed))
        saved.prune()
        assertFalse("cookies do not stay", signed.exists())
        assertTrue(saved.isUsable(plain))

        repeat(SavedReadings.KEEP_COUNT) {
            now += 2000
            saved.save("n$it", info, signedIn = false)
        }
        assertEquals(SavedReadings.KEEP_COUNT, dir.listFiles()!!.size)
        assertFalse("the oldest goes first", plain.exists())

        val held = saved.hold(File(dir, "n7.json"), "download")!!
        now += SavedReadings.KEEP_MS + 2000
        saved.prune()
        assertEquals("a running download keeps its own", listOf(held), dir.listFiles()!!.toList())
        assertFalse(saved.isUsable(plain))
        assertNull(saved.hold(plain, "other"))
    }
}
