package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.DrivePart
import com.vgallery.app.data.telegram.mergeIndex
import com.vgallery.app.data.telegram.partSlices
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The cross-device contract of the TeleDrive index: windows of merging and the part mapping that
 * lets a file larger than Telegram's limit be read as one stream. Pure Kotlin, no Android.
 */
class TelegramDriveModelsTest {

    private fun entry(
        id: String,
        modified: Long,
        deleted: Boolean = false,
        parts: List<DrivePart> = emptyList(),
        size: Long = 0,
    ) = DriveEntry(
        id = id,
        folder = "/",
        name = "$id.jpg",
        mime = "image/jpeg",
        kind = "image",
        size = size,
        msgId = 1,
        thumbMsgId = null,
        createdAt = modified,
        modifiedAt = modified,
        deleted = deleted,
        parts = parts,
    )

    @Test
    fun mergeKeepsTheNewestVersionOfAnEntry() {
        val local = DriveIndex(entries = listOf(entry("a", 10)))
        val remote = DriveIndex(entries = listOf(entry("a", 20), entry("b", 5)))

        val merged = mergeIndex(local, remote, nowMs = 100)

        assertEquals(20, merged.entries.first { it.id == "a" }.modifiedAt)
        assertEquals(setOf("a", "b"), merged.entries.map { it.id }.toSet())
    }

    @Test
    fun mergeKeepsFreshTombstonesAndDropsOldOnes() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        val old = entry("old", now - 40 * day, deleted = true)
        val fresh = entry("fresh", now - 2 * day, deleted = true)

        val merged = mergeIndex(DriveIndex(), DriveIndex(entries = listOf(old, fresh)), nowMs = now)

        assertEquals(listOf("fresh"), merged.entries.map { it.id })
    }

    @Test
    fun partsMapAGlobalOffsetToTheRightMessage() {
        val file = entry(
            id = "m",
            modified = 1,
            parts = listOf(DrivePart(101, 100), DrivePart(102, 100), DrivePart(103, 50)),
            size = 250,
        )

        val slices = file.partSlices(start = 120, length = 100)

        assertEquals(2, slices.size)
        assertEquals(102, slices[0].part.msgId)
        assertEquals(20, slices[0].partOffset)
        assertEquals(80, slices[0].length)
        assertEquals(103, slices[1].part.msgId)
        assertEquals(0, slices[1].partOffset)
        assertEquals(20, slices[1].length)
    }

    @Test
    fun anEntryWithoutPartsIsOnePartOfItsSize() {
        assertEquals(listOf(DrivePart(1, 42)), entry("m", 1, size = 42).effectiveParts())
    }
}
