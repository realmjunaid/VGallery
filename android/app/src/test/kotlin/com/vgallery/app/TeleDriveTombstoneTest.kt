package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveFolder
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.folderChildren
import com.vgallery.app.data.telegram.mergeIndex
import com.vgallery.app.data.telegram.tombstone
import org.junit.Assert.assertEquals
import org.junit.Test

/** Bulk delete: a picked folder takes everything inside it, and the delete survives a merge. */
class TeleDriveTombstoneTest {

    private fun entry(id: String, folder: String) = DriveEntry(
        id = id, folder = folder, name = "$id.jpg", mime = "image/jpeg", kind = "image",
        size = 1, msgId = 1, createdAt = 0, modifiedAt = 1,
    )

    private val index = DriveIndex(
        entries = listOf(entry("a", "/trip"), entry("b", "/trip/day1"), entry("c", "/trips"), entry("d", "/")),
        folders = listOf(DriveFolder("/trip/day1", 1, 1, deleted = false)),
    )

    @Test
    fun `a folder takes its files and subfolders but not a sibling with a similar name`() {
        val (next, removed) = index.tombstone(setOf("d"), setOf("/trip"), nowMs = 10)

        assertEquals(setOf("a", "b", "d"), removed.map { it.id }.toSet())
        assertEquals(listOf("/trips"), folderChildren(next, "/"))
    }

    @Test
    fun `an older copy of the index cannot bring the deleted items back`() {
        val (next, _) = index.tombstone(emptySet(), setOf("/trip"), nowMs = 10)

        val merged = mergeIndex(index, next)

        assertEquals(listOf("/trips"), folderChildren(merged, "/"))
    }
}
