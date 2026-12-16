package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.ui.teldrive.teldriveEntryId
import com.vgallery.app.ui.teldrive.teldriveViewerItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The grid → viewer mapping: the viewer gets the grid's list in its exact order, each entry
 * tagged with the `teldrive://<entryId>` URI its page is keyed and played by.
 */
class TeleDriveViewerItemsTest {

    private fun entry(id: String, kind: String, modifiedAt: Long) = DriveEntry(
        id = id,
        folder = "/",
        name = "$id.dat",
        mime = if (kind == "video") "video/mp4" else "image/jpeg",
        kind = kind,
        size = 10,
        msgId = 1,
        createdAt = 0,
        modifiedAt = modifiedAt,
    )

    @Test
    fun `keeps the grid order and maps the media fields`() {
        val entries = listOf(
            entry("m3", "image", 300),
            entry("m1", "video", 100),
            entry("m2", "image", 200),
        )

        val items = teldriveViewerItems(entries)

        assertEquals(listOf("m3", "m1", "m2"), items.map { it.entryId })
        assertEquals(listOf(false, true, false), items.map { it.isVideo })
        assertEquals(listOf("teldrive://m3", "teldrive://m1", "teldrive://m2"), items.map { it.uri })
        assertEquals("m1.dat", items[1].name)
        assertEquals("video/mp4", items[1].mimeType)
        assertEquals(100L, items[1].dateModified)
    }

    @Test
    fun `entry id round-trips through the viewer uri`() {
        val items = teldriveViewerItems(listOf(entry("m42", "video", 1)))

        assertEquals("m42", teldriveEntryId(items.single().uri))
    }

    @Test
    fun `other uris have no entry id`() {
        assertNull(teldriveEntryId("content://media/external/images/media/1"))
        assertNull(teldriveEntryId("file:///tmp/a.jpg"))
        assertNull(teldriveEntryId("teldrive-thumb://m1"))
        assertNull(teldriveEntryId("teldrive://"))
    }

    @Test
    fun `empty list stays empty`() {
        assertEquals(emptyList<Any>(), teldriveViewerItems(emptyList()))
    }
}
