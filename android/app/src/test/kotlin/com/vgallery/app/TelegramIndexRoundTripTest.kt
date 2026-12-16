package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveFolder
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.DrivePart
import com.vgallery.app.data.telegram.DriveTag
import com.vgallery.app.data.telegram.ID_SPACE_LEGACY
import com.vgallery.app.data.telegram.ID_SPACE_SERVER
import com.vgallery.app.data.telegram.mergeIndex
import com.vgallery.app.data.telegram.pruneTombstones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The backup contract of the shared index: what Android writes to `vgallery-indice.json` in the
 * channel must read back identically (or a reinstall silently loses folders, files or tags),
 * and a merge must never throw away a newer change from either device.
 *
 * Pure JVM: [org.json] comes from `testsupport/JvmJson.kt` on the unit-test classpath.
 */
class TelegramIndexRoundTripTest {

    private fun entry(
        id: String,
        modified: Long,
        deleted: Boolean = false,
        parts: List<DrivePart> = emptyList(),
        size: Long = 0,
        msgId: Long = 7,
        thumbMsgId: Long? = 8,
    ) = DriveEntry(
        id = id,
        folder = "/trips/2026",
        name = "$id.jpg",
        mime = "image/jpeg",
        kind = "image",
        size = size,
        msgId = msgId,
        thumbMsgId = thumbMsgId,
        createdAt = modified,
        modifiedAt = modified,
        deleted = deleted,
        parts = parts,
    )

    // Recent timestamps: mergeIndex drops tombstones older than 30 days.
    private val now = 1_700_000_000_000
    private val hour = 60L * 60 * 1000

    private fun library() = DriveIndex(
        version = 1,
        rev = 42,
        updatedAt = now,
        entries = listOf(
            entry("a", now - 2 * hour, parts = listOf(DrivePart(101, 100), DrivePart(102, 50)), size = 150),
            entry("b", now - hour, deleted = true),
        ),
        tags = listOf(
            DriveTag("t1", "Holidays", mediaIds = listOf("a"), folderPaths = listOf("/trips"), now - hour, now),
        ),
        folders = listOf(DriveFolder("/trips/2026", now - hour, now)),
    )

    @Test
    fun theIndexSurvivesTheJsonRoundTrip() {
        val original = library()

        val restored = DriveIndex.parse(original.toJson())

        assertNotNull(restored)
        assertEquals(original, restored)
    }

    @Test
    fun anEntryWithThumbnailAndPartsSurvivesTheJsonRoundTrip() {
        val original = entry("m", 99, parts = listOf(DrivePart(1, 10), DrivePart(2, 20)), size = 30)

        val restored = DriveEntry.fromJson(original.toJson())

        assertEquals(original, restored)
        assertEquals(8L, restored.thumbMsgId)
        assertEquals(listOf(DrivePart(1, 10), DrivePart(2, 20)), restored.parts)
    }

    @Test
    fun windowsOnlyFieldsAreKeptThroughTheRoundTrip() {
        val windowsJson = """
            {"id":"m1","folder":"/","name":"clip.mp4","mime":"video/mp4","kind":"video",
             "size":123,"msgId":9,"thumbMsgId":null,"width":1920,"height":1080,
             "createdAt":1,"modifiedAt":2,"deleted":false,
             "parts":[{"msgId":9,"size":123}]}
        """.trimIndent()

        val parsed = DriveEntry.fromJson(org.json.JSONObject(windowsJson))
        assertEquals(1920, parsed.width)
        assertEquals(1080, parsed.height)

        val written = parsed.toJson()
        assertEquals(1920, written.optInt("width"))
        assertEquals(1080, written.optInt("height"))
    }

    @Test
    fun unknownKeysFromAnotherDeviceAreWrittenBack() {
        val windowsJson = """{"id":"m1","folder":"/","name":"x.jpg","mime":"image/jpeg",
            "kind":"image","size":1,"msgId":3,"createdAt":1,"modifiedAt":2,"futureField":"keep"}"""

        val written = DriveEntry.fromJson(org.json.JSONObject(windowsJson)).toJson()

        assertEquals("keep", written.optString("futureField"))
    }

    @Test
    fun aFreshInstallRestoresTheWholeLibraryFromTheChannelCopy() {
        val empty = DriveIndex()

        val restored = mergeIndex(empty, library(), nowMs = now)

        assertEquals(setOf("a", "b"), restored.entries.map { it.id }.toSet())
        assertEquals(listOf("t1"), restored.tags.map { it.id })
        assertEquals(listOf("/trips/2026"), restored.folders.map { it.path })
        assertEquals(42, restored.rev)
    }

    @Test
    fun theMergeKeepsTheNewerSidePerItem() {
        val local = DriveIndex(
            rev = 7,
            entries = listOf(entry("local-new", 30), entry("shared", 5)),
            tags = listOf(DriveTag("t1", "Local name", createdAt = 1, modifiedAt = 30)),
        )
        val remote = DriveIndex(
            rev = 9,
            entries = listOf(entry("remote-new", 20), entry("shared", 40)),
            tags = listOf(DriveTag("t1", "Remote name", createdAt = 1, modifiedAt = 10)),
        )

        val merged = mergeIndex(local, remote, nowMs = 100)

        assertEquals(setOf("local-new", "remote-new", "shared"), merged.entries.map { it.id }.toSet())
        assertEquals(40, merged.entries.first { it.id == "shared" }.modifiedAt)
        assertEquals("Local name", merged.tags.first().name)
        assertEquals(9, merged.rev)
    }

    @Test
    fun aFreshTombstoneStillWinsOverAnOlderCopy() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        val local = DriveIndex(entries = listOf(entry("x", now - 10 * day)))
        val remote = DriveIndex(entries = listOf(entry("x", now - 2 * day, deleted = true)))

        val merged = mergeIndex(local, remote, nowMs = now)

        assertTrue(merged.entries.single().deleted)
    }

    @Test
    fun pruningKeepsTagsAndFoldersButDropsOldMediaTombstones() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        val index = DriveIndex(
            entries = listOf(entry("gone", now - 40 * day, deleted = true), entry("kept", now)),
            tags = listOf(DriveTag("t", "Old", createdAt = 1, modifiedAt = now - 90 * day, deleted = true)),
            folders = listOf(DriveFolder("/old", 1, now - 90 * day, deleted = true)),
        )

        val pruned = index.pruneTombstones(nowMs = now)

        assertEquals(listOf("kept"), pruned.entries.map { it.id })
        assertEquals(1, pruned.tags.size)
        assertEquals(1, pruned.folders.size)
    }

    @Test
    fun theIdSpaceMarkerSurvivesTheJsonRoundTrip() {
        val server = DriveIndex(entries = listOf(entry("a", now)))

        assertEquals(ID_SPACE_SERVER, DriveIndex.parse(server.toJson())?.idSpace)

        // A legacy index (no marker) reads back as legacy, so it is checked for migration.
        val legacy = server.copy(idSpace = ID_SPACE_LEGACY)
        assertEquals(ID_SPACE_LEGACY, DriveIndex.parse(legacy.toJson())?.idSpace)
    }

    @Test
    fun anUnmarkedIndexMigratesOnlyWhenEveryIdIsTdlibShaped() {
        val mixed = DriveIndex(
            entries = listOf(
                entry(
                    "m2097152", now, msgId = 2097152, thumbMsgId = null,
                    parts = listOf(DrivePart(2097152, 10)),
                ),
                entry("m57", now, msgId = 57, thumbMsgId = null),
            ),
            idSpace = ID_SPACE_LEGACY,
        )

        val untouched = mixed.migrateIdSpace()

        assertEquals(2097152L, untouched.entries[0].msgId)
        assertEquals(listOf(DrivePart(2097152, 10)), untouched.entries[0].parts)
        assertEquals(57L, untouched.entries[1].msgId)

        val tdlibShaped = DriveIndex(
            entries = listOf(
                entry(
                    "m2097152", now, msgId = 2097152, thumbMsgId = 3145728,
                    parts = listOf(DrivePart(2097152, 10), DrivePart(4194304, 20)),
                ),
            ),
            idSpace = ID_SPACE_LEGACY,
        )

        val migrated = tdlibShaped.migrateIdSpace()

        val single = migrated.entries.single()
        assertEquals(ID_SPACE_SERVER, migrated.idSpace)
        assertEquals("m2", single.id)
        assertEquals(2L, single.msgId)
        assertEquals(3L, single.thumbMsgId)
        assertEquals(listOf(DrivePart(2, 10), DrivePart(4, 20)), single.parts)
    }

    @Test
    fun anEqualModifiedAtTombstoneWinsOverTheLiveCopy() {
        val live = DriveIndex(entries = listOf(entry("x", now)))
        val tombstone = DriveIndex(entries = listOf(entry("x", now, deleted = true)))

        // Either merge order converges on the tombstone, so the devices cannot diverge.
        assertTrue(mergeIndex(live, tombstone, nowMs = now).entries.single().deleted)
        assertTrue(mergeIndex(tombstone, live, nowMs = now).entries.single().deleted)

        // The same rule applies to tags (and folders), whose tombstones are kept forever.
        val liveTag = DriveIndex(tags = listOf(DriveTag("t", "Name", createdAt = 1, modifiedAt = now)))
        val deadTag = DriveIndex(tags = listOf(DriveTag("t", "Name", createdAt = 1, modifiedAt = now, deleted = true)))
        assertTrue(mergeIndex(liveTag, deadTag, nowMs = now).tags.single().deleted)
    }

    @Test
    fun unparseableIndexTextIsNullNotAnEmptyLibrary() {
        assertNull(DriveIndex.parse("not json"))
        assertNull(DriveIndex.parse(""))
    }
}
