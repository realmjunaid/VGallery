package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.folderChildrenOfKind
import com.vgallery.app.data.telegram.folderCoverCandidates
import org.junit.Assert.assertEquals
import org.junit.Test

/** A folder card takes its cover from the folder's own files, which were once skipped. */
class TeleDriveFolderCoverTest {

    private fun entry(id: String, folder: String, kind: String = "image") = DriveEntry(
        id = id, folder = folder, name = "$id.x", mime = "", kind = kind,
        size = 1, msgId = 1, createdAt = 0, modifiedAt = 1,
    )

    private val index = DriveIndex(
        entries = listOf(
            entry("b", "/trip"), entry("a", "/trip/day1"), entry("v", "/trip", "video"),
            entry("z", "/trips"),
        ),
    )

    @Test
    fun `direct files come first, then subfolders, siblings never`() {
        assertEquals(listOf("b", "v", "a"), folderCoverCandidates(index, "/trip").map { it.id })
    }

    @Test
    fun `a tab lists only folders holding its kind, so select all cannot reach hidden ones`() {
        assertEquals(listOf("/trip", "/trips"), folderChildrenOfKind(index, "/", "image"))
        assertEquals(listOf("/trip"), folderChildrenOfKind(index, "/", "video"))
    }

    @Test
    fun `the videos tab gets a video for its cover`() {
        assertEquals(listOf("v"), folderCoverCandidates(index, "/trip", "video").map { it.id })
    }
}
