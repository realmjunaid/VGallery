package com.vgallery.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.gallery.DevicePhotoRow
import com.vgallery.app.data.gallery.sortDevicePhotos
import com.vgallery.app.data.preferences.SortOrder
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.folderChildren
import com.vgallery.app.data.telegram.inLocalOrder
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A synced folder lists its files exactly as the Local folder does, however they were uploaded. */
@RunWith(AndroidJUnit4::class)
class TeleDriveOrderTest {

    private val names = listOf("1(10).png", "b.jpg", "1(2).png", "IMG_007.jpg", "a.JPG", "IMG_7.jpg", "1(100).png", "B2.jpg")

    private fun entry(name: String, uploaded: Long, folder: String = "/trip") = DriveEntry(
        id = "m$uploaded", folder = folder, name = name, mime = "", kind = "image",
        size = 1, msgId = uploaded, createdAt = uploaded, modifiedAt = uploaded,
    )

    @Test
    fun `the files stand in the Local folder's order`() {
        val local = sortDevicePhotos(
            names.mapIndexed { i, name ->
                DevicePhotoRow(id = i.toLong(), size = 1, uri = Uri.parse("content://m/$i"), name = name, bucketName = "trip", dateModified = i.toLong())
            },
            SortOrder.NAME_ASC,
        ).map { it.name }
        repeat(5) { seed ->
            val shuffled = names.shuffled(java.util.Random(seed.toLong()))
            assertEquals(local, shuffled.mapIndexed { i, name -> entry(name, i + 1L) }.inLocalOrder().map { it.name })
        }
        assertEquals(listOf("1(2).png", "1(10).png", "1(100).png"), local.take(3))
    }

    @Test
    fun `numbered folders count up`() {
        val index = DriveIndex(entries = listOf("/day 10", "/day 2", "/Day 1").mapIndexed { i, f -> entry("x", i + 1L, f) })
        assertEquals(listOf("/Day 1", "/day 2", "/day 10"), folderChildren(index, "/"))
    }

    @Test
    fun `the file's own date is kept in the shared index`() {
        val dated = entry("x", 5).copy(fileModifiedAt = 1_700_000_000_000)
        assertEquals(dated.fileModifiedAt, DriveEntry.fromJson(dated.toJson()).fileModifiedAt)
        assertEquals(0L, DriveEntry.fromJson(entry("x", 5).toJson()).fileModifiedAt)
    }
}
