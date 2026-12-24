package com.vgallery.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.DownloadStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The queue file is the only record of a user's downloads, so a bad read must not erase it. */
@RunWith(AndroidJUnit4::class)
class DownloadStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val queue = File(context.filesDir, "downloads_queue.json")

    private fun item(id: String) = DownloadItem(
        id = id,
        url = "https://example.com/$id.jpg",
        fileName = "$id.jpg",
        mimeType = "image/jpeg",
        status = DownloadStatus.entries.first(),
        bytesDownloaded = 0L,
        totalBytes = 10L,
        speedBytesPerSec = 0L,
        errorMessage = null,
        localUri = null,
        createdAt = 1L,
        updatedAt = 1L,
        extracted = false,
        category = DownloadCategory.entries.first(),
    )

    @Test
    fun savedItemsAreReadBack() = runTest {
        val store = DownloadStore(context)
        store.save(listOf(item("a"), item("b")))
        assertEquals(listOf("a", "b"), store.load().map { it.id })
    }

    @Test
    fun anUnreadableQueueIsKeptAsideBeforeItIsOverwritten() = runTest {
        val broken = """[{"id":"old","url":"https://exa"""
        queue.writeText(broken)

        val store = DownloadStore(context)
        store.save(store.load() + item("new"))

        val kept = File(context.filesDir, "downloads_queue.json.corrupt")
        assertEquals(broken, kept.takeIf { it.isFile }?.readText())
    }
}
