package com.vgallery.app

import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.ProgressMeter
import com.vgallery.app.data.download.claimQueued
import com.vgallery.app.data.download.describeFailure
import com.vgallery.app.data.download.formatTimeLeft
import com.vgallery.app.data.download.progressFraction
import com.vgallery.app.data.download.progressText
import com.vgallery.app.data.download.summarize
import com.vgallery.app.ui.downloads.DownloadsSort
import com.vgallery.app.ui.downloads.DownloadsTab
import com.vgallery.app.ui.downloads.buildDownloadsList
import com.vgallery.app.ui.downloads.rowStatusText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

private const val MB = 1024L * 1024L

internal fun download(
    id: String,
    status: DownloadStatus,
    done: Long = 0L,
    total: Long = -1L,
    speed: Long = 0L,
    name: String = "$id.mp4",
    createdAt: Long = 1L,
    format: String? = null,
    error: String? = null,
    scheduledAt: Long = 0L,
    localUri: String? = null,
) = DownloadItem(
    id = id, url = "https://example.com/$id", fileName = name, mimeType = null, status = status,
    bytesDownloaded = done, totalBytes = total, speedBytesPerSec = speed, errorMessage = error,
    localUri = localUri, createdAt = createdAt, updatedAt = 1L, format = format, scheduledAtMs = scheduledAt,
)

class DownloadProgressTest {

    @Test
    fun aRunningDownloadWithoutBytesSaysWhatItIsDoing() {
        val social = download("a", DownloadStatus.RUNNING, format = "v:1080")
        assertEquals("Preparing…", social.progressText())
        assertNull(social.progressFraction)
        assertEquals("Connecting…", download("b", DownloadStatus.RUNNING, total = MB).progressText())
        // A paused one is not preparing anything.
        assertEquals("Paused", download("c", DownloadStatus.PAUSED, format = "v:1080").progressText())
    }

    @Test
    fun theProgressLineHasPercentSpeedTimeLeftAndSize() {
        val item = download("a", DownloadStatus.RUNNING, done = 25 * MB, total = 100 * MB, speed = MB)
        assertEquals("25% · 1.0 MB/s · 2m left · 100.0 MB", item.progressText())
        assertEquals("Finishing…", item.copy(bytesDownloaded = 100 * MB, speedBytesPerSec = 0L).progressText())
        assertEquals("25.0 MB", item.copy(totalBytes = -1L, speedBytesPerSec = 0L).progressText())
        assertEquals("Paused · 25% · 100.0 MB", item.copy(status = DownloadStatus.PAUSED).progressText())
    }

    @Test
    fun timeLeftIsRoundedToWhatIsUseful() {
        assertEquals("45s left", formatTimeLeft(45))
        assertEquals("2m left", formatTimeLeft(61))
        assertEquals("1h 5m left", formatTimeLeft(3900))
    }

    @Test
    fun theMeterDropsTicksThatComeTooSoonButNotTheLast() {
        val meter = ProgressMeter(intervalMs = 500)
        assertEquals(1000L, meter.tick(0, 5000, 1000, nowMs = 0))
        assertNull(meter.tick(100, 5000, 9000, nowMs = 499))
        // 0.6 of the old speed and 0.4 of the new.
        assertEquals(1400L, meter.tick(200, 5000, 2000, nowMs = 500))
        assertEquals(0L, meter.tick(5000, 5000, 2000, nowMs = 501))
    }

    @Test
    fun theMeterMeasuresSpeedWhenTheSourceGivesNone() {
        val meter = ProgressMeter(intervalMs = 500)
        // The first bytes may be from before a pause, so they are no speed.
        assertEquals(0L, meter.tick(10_000, 90_000, 0, nowMs = 0))
        assertEquals(2000L, meter.tick(12_000, 90_000, 0, nowMs = 1000))
    }

    @Test
    fun theSummaryAddsUpRunningDownloads() {
        val a = download("a", DownloadStatus.RUNNING, done = 50 * MB, total = 100 * MB, speed = 3 * MB)
        val b = download("b", DownloadStatus.RUNNING, done = 0, total = 100 * MB, speed = 2 * MB)
        val rest = listOf(download("c", DownloadStatus.QUEUED), download("d", DownloadStatus.PAUSED, speed = MB))
        val sum = summarize(listOf(a, b) + rest)
        assertEquals("2 active · 5.0 MB/s · 30s left", sum.text)
        assertEquals(1, sum.queued)
        assertEquals(0.25f, sum.fraction!!, 0.001f)
        // One unknown size makes any time left a guess.
        assertNull(summarize(listOf(a, b.copy(totalBytes = -1L))).secondsLeft)
        assertEquals("1 active", summarize(listOf(download("e", DownloadStatus.RUNNING))).text)
    }

    @Test
    fun failuresSayWhatToDo() {
        val refused = describeFailure(IOException("Segment download failed (HTTP 403)."))
        assertTrue(refused.text.contains("403"))
        assertFalse(refused.retryNow)
        assertFalse(describeFailure(IOException("Download failed (HTTP 404).")).retryNow)
        assertTrue(describeFailure(IOException("Download failed (HTTP 503).")).retryNow)
        assertEquals(
            "Storage is full. Free up space, then retry.",
            describeFailure(IOException("write failed: ENOSPC (No space left on device)")).text,
        )
        assertTrue(describeFailure(UnknownHostException("Unable to resolve host")).text.contains("connection"))
        // The social downloader's own words are kept, and it has already retried.
        val social = describeFailure(IllegalStateException("This video is private"))
        assertEquals("This video is private", social.text)
        assertFalse(social.retryNow)
        assertEquals("The download failed.", describeFailure(RuntimeException()).text)
    }

    @Test
    fun freeSlotsGoToTheFirstQueuedDownloadsWhoseTimeHasCome() {
        val items = listOf(
            download("later", DownloadStatus.QUEUED, scheduledAt = 100),
            download("paused", DownloadStatus.PAUSED),
            download("a", DownloadStatus.QUEUED),
            download("b", DownloadStatus.QUEUED),
            download("c", DownloadStatus.QUEUED),
        )
        val (next, started) = claimQueued(items, freeSlots = 2, nowMs = 50)
        assertEquals(listOf("a", "b"), started.map { it.id })
        assertEquals(
            listOf("later" to false, "paused" to false, "a" to true, "b" to true, "c" to false),
            next.map { it.id to (it.status == DownloadStatus.RUNNING) },
        )
        assertTrue(claimQueued(items, freeSlots = 0, nowMs = 50).second.isEmpty())
    }

    private val library = listOf(
        download("old", DownloadStatus.COMPLETED, total = 10, name = "Beach trip.mp4", createdAt = 1),
        download("run", DownloadStatus.RUNNING, total = 30, name = "alpha.zip", createdAt = 2),
        download("bad", DownloadStatus.FAILED, name = "Beach.jpg", createdAt = 3),
        download("off", DownloadStatus.CANCELLED, total = 20, name = "Trip to beach.png", createdAt = 3),
    )

    private fun ids(tab: DownloadsTab, query: String = "", sort: DownloadsSort = DownloadsSort.NEWEST) =
        buildDownloadsList(library, tab, query, sort).ids

    @Test
    fun theListIsFilteredSearchedAndSorted() {
        assertEquals(listOf("off", "bad", "run", "old"), ids(DownloadsTab.ALL))
        assertEquals(listOf("run"), ids(DownloadsTab.ACTIVE))
        assertEquals(listOf("off", "bad"), ids(DownloadsTab.FAILED))
        assertEquals(listOf("off", "old"), ids(DownloadsTab.ALL, query = " trip BEACH "))
        assertEquals(listOf("run", "old", "bad", "off"), ids(DownloadsTab.ALL, sort = DownloadsSort.NAME))
        assertEquals(listOf("run", "off", "old", "bad"), ids(DownloadsTab.ALL, sort = DownloadsSort.SIZE))
    }

    @Test
    fun progressLeavesTheScreenStateEqualSoOnlyTheRowIsRedrawn() {
        val before = buildDownloadsList(library, DownloadsTab.ALL, "", DownloadsSort.SIZE)
        val ticked = library.map { if (it.id == "run") it.copy(bytesDownloaded = 7, speedBytesPerSec = 9, updatedAt = 9) else it }
        assertEquals(before, buildDownloadsList(ticked, DownloadsTab.ALL, "", DownloadsSort.SIZE))
        assertEquals(1, before.failed)
        assertTrue(before.canPause)
        assertFalse(before.canResume)
    }

    @Test
    fun aFinishedRowSaysWhenItsFileIsGone() {
        val done = download("a", DownloadStatus.COMPLETED, done = MB, total = MB)
        assertTrue(rowStatusText(done, missing = false).startsWith("1.0 MB · "))
        assertTrue(rowStatusText(done, missing = true).startsWith("File missing"))
    }
}
