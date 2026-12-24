package com.vgallery.app

import com.vgallery.app.data.download.fetchNewerYtDlp
import com.vgallery.app.data.download.socialErrorText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class YtDlpUpdateTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val latest = "new yt-dlp".toByteArray()
    private val asked = mutableListOf<String>()

    private fun sum(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun release(file: ByteArray, sum: String, code: Int = 200): (String) -> HttpURLConnection = { name ->
        asked += name
        val sums = "${"0".repeat(64)}  yt-dlp.exe\n$sum  yt-dlp\n"
        object : HttpURLConnection(URL("https://github.com/$name")) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = code
            override fun getInputStream() = (if (name == "yt-dlp") file else sums.toByteArray()).inputStream()
        }
    }

    @Test
    fun anOldYtDlpIsReplacedByTheCheckedLatest() {
        val current = folder.newFile("current").apply { writeText("old") }
        val into = File(folder.root, "next")
        assertArrayEquals(latest, fetchNewerYtDlp(current, into, release(latest, sum(latest)))!!.readBytes())
        assertEquals("the one in use is not touched", "old", current.readText())
    }

    @Test
    fun theLatestIsNotFetchedAgain() {
        val current = folder.newFile("current").apply { writeBytes(latest) }
        assertNull(fetchNewerYtDlp(current, File(folder.root, "next"), release(latest, sum(latest))))
        assertEquals(listOf("SHA2-256SUMS"), asked)
    }

    @Test
    fun aWrongOrRefusedFileIsNeverKept() {
        val current = folder.newFile("current").apply { writeText("old") }
        val into = File(folder.root, "next")
        assertTrue(runCatching { fetchNewerYtDlp(current, into, release("cut".toByteArray(), sum(latest))) }.isFailure)
        assertFalse(into.exists())
        assertTrue(runCatching { fetchNewerYtDlp(current, into, release(latest, sum(latest), code = 403)) }.isFailure)
        assertFalse(into.exists())
    }

    @Test
    fun aRobotCheckIsNotCalledASignIn() {
        assertTrue("Wait a minute" in socialErrorText("ERROR: [youtube] x: Sign in to confirm you\u2019re not a bot."))
        assertTrue("asks you to sign in" in socialErrorText("ERROR: [youtube] x: Sign in to confirm your age"))
    }
}
