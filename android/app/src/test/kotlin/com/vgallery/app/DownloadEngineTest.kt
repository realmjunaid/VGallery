package com.vgallery.app

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.download.DownloadRequest
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.ParallelDownloadEngine
import com.vgallery.app.data.download.SocialDownloader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * A segmented download writes into a file that has its full length from the start, so its size
 * proves nothing: a short or misplaced segment must never be published as a finished file.
 * Android 9, where a download is published as a plain file the test can read back.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28])
class DownloadEngineTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val engine = ParallelDownloadEngine(SocialDownloader(context), context)
    private val body = ByteArray(400_000) { (it * 31 % 251).toByte() }
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @After
    fun stop() = server.close()

    /** Answers HEAD with "ranges welcome", and GET with whatever [answer] makes of the range. */
    private fun serve(answer: (range: LongRange?) -> Pair<String, ByteArray>) {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        socket.use {
                            val reader = it.getInputStream().bufferedReader()
                            val head = generateSequence { reader.readLine()?.ifEmpty { null } }.toList()
                            val out = it.getOutputStream()
                            if (head.first().startsWith("HEAD")) {
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n" +
                                        "Accept-Ranges: bytes\r\nConnection: close\r\n\r\n").toByteArray(),
                                )
                            } else {
                                val range = head.firstOrNull { line -> line.startsWith("Range:", true) }
                                    ?.substringAfter("bytes=")?.split('-')
                                    ?.let { (a, b) -> a.toLong()..b.toLong() }
                                val (status, bytes) = answer(range)
                                out.write("HTTP/1.1 $status\r\nConnection: close\r\n\r\n".toByteArray())
                                out.write(bytes)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    private fun run(id: String): ByteArray = runBlocking {
        val item = download(id, DownloadStatus.RUNNING, name = "$id.bin")
        val uri = engine.download(
            item, DownloadRequest(url = "http://127.0.0.1:${server.localPort}/$id.bin"),
            onProgress = { _, _, _ -> },
        )
        // Decoded by hand: a Windows path in a file: URI does not survive Uri.parse.
        val file = File(Uri.decode(uri.removePrefix("file://")))
        val address = "file:///" + file.invariantSeparatorsPath.trimStart('/')
        assertFalse(engine.isFileMissing(address))
        file.readBytes().also {
            file.delete()
            assertTrue(engine.isFileMissing(address))
        }
    }

    private fun part(range: LongRange) = body.copyOfRange(range.first.toInt(), range.last.toInt() + 1)

    @Test
    fun segmentsArePutTogetherInOrder() {
        serve { range -> "206 Partial Content" to part(range!!) }
        assertArrayEquals(body, run("ok"))
    }

    @Test
    fun aServerThatIgnoresTheRangeStillGivesTheRightFile() {
        serve { "200 OK" to body }
        assertArrayEquals(body, run("whole"))
    }

    @Test
    fun aServerThatRefusesManyConnectionsStillGivesTheFileOverOne() {
        serve { range -> if (range != null) "429 Too Many Requests" to ByteArray(0) else "200 OK" to body }
        assertArrayEquals(body, run("limited"))
    }

    @Test
    fun aShortSegmentFailsAndTheResumeCompletesIt() {
        var cut = true
        serve { range ->
            val bytes = part(range!!)
            "206 Partial Content" to if (cut && range.first > 0L) bytes.copyOf(bytes.size / 2) else bytes
        }
        val error = runCatching { run("short") }.exceptionOrNull()
        assertTrue("$error", error is IOException)
        // What is shown after a pause or failure is what was saved, not the part file's length.
        val saved = engine.savedBytes("short")!!
        assertTrue("saved $saved", saved in 1 until body.size)

        cut = false
        assertArrayEquals(body, run("short"))
    }

    @Test
    fun nothingIsSavedForADownloadThatNeverStarted() {
        assertEquals(0L, engine.savedBytes("none"))
    }
}
