package com.vgallery.app

import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.DrivePart
import com.vgallery.app.data.telegram.ID_SPACE_LEGACY
import com.vgallery.app.data.telegram.ID_SPACE_SERVER
import com.vgallery.app.data.telegram.TD_SERVER_ID_MULTIPLIER
import com.vgallery.app.data.telegram.mergeIndex
import com.vgallery.app.data.telegram.serverToTdlibId
import com.vgallery.app.data.telegram.tdlibToServerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The message-id contract shared with Windows: TDLib ids (server id << 20) live only inside
 * this app, the index stores raw server ids, and an index written before the `idSpace` marker
 * is migrated exactly once.
 *
 * Pure JVM: [org.json] comes from `testsupport/JvmJson.kt` on the unit-test classpath.
 */
class TelegramMessageIdTest {

    private fun entry(
        id: String,
        msgId: Long,
        thumbMsgId: Long? = null,
        parts: List<DrivePart> = emptyList(),
    ) = DriveEntry(
        id = id,
        folder = "/",
        name = "file.jpg",
        mime = "image/jpeg",
        kind = "image",
        size = parts.sumOf { it.size },
        msgId = msgId,
        thumbMsgId = thumbMsgId,
        createdAt = 1,
        modifiedAt = 2,
        parts = parts,
    )

    @Test
    fun tdlibIdsRoundTripThroughTheServerIdSpace() {
        listOf(1L, 2L, 57L, 123_456L).forEach { serverId ->
            val tdlibId = serverToTdlibId(serverId)
            assertEquals(serverId * TD_SERVER_ID_MULTIPLIER, tdlibId)
            assertEquals(serverId, tdlibToServerId(tdlibId))
        }
    }

    @Test
    fun aLocalOrMissingMessageIdIsRefused() {
        // Not a multiple of 2^20: a local (yet unsent) TDLib message.
        assertThrows(IllegalArgumentException::class.java) { tdlibToServerId(123) }
        assertThrows(IllegalArgumentException::class.java) { tdlibToServerId(0) }
        assertThrows(IllegalArgumentException::class.java) { serverToTdlibId(0) }
    }

    @Test
    fun anOldTdlibIndexIsMigratedToServerIds() {
        val legacy = DriveIndex(
            entries = listOf(
                entry(
                    id = "m2097152",
                    msgId = 2097152,
                    thumbMsgId = 3145728,
                    parts = listOf(DrivePart(2097152, 10), DrivePart(4194304, 20)),
                ),
                // Every id of the index must be TDLib-shaped, including ids without parts.
                entry(id = "m1048576", msgId = 1048576),
            ),
        ).copy(idSpace = ID_SPACE_LEGACY)

        val migrated = legacy.migrateIdSpace()

        assertEquals(ID_SPACE_SERVER, migrated.idSpace)
        val first = migrated.entries[0]
        assertEquals("m2", first.id)
        assertEquals(2L, first.msgId)
        assertEquals(3L, first.thumbMsgId)
        assertEquals(listOf(DrivePart(2, 10), DrivePart(4, 20)), first.parts)
        // Without parts the id string is kept, only the message id changes.
        assertEquals("m1048576", migrated.entries[1].id)
        assertEquals(1L, migrated.entries[1].msgId)
    }

    @Test
    fun oneOrdinaryServerIdStopsTheWholeMigration() {
        // A genuine server id that happens to be a multiple of 2^20 is indistinguishable
        // from a TDLib id on its own; a second, ordinary id proves the index is in server
        // space, so nothing (not even the ambiguous one) may be divided.
        val mixed = DriveIndex(
            entries = listOf(
                entry(
                    id = "m2097152",
                    msgId = 2097152,
                    thumbMsgId = 3145728,
                    parts = listOf(DrivePart(2097152, 10), DrivePart(4194304, 20)),
                ),
                entry(id = "m57", msgId = 57),
            ),
        ).copy(idSpace = ID_SPACE_LEGACY)

        val untouched = mixed.migrateIdSpace()

        assertEquals(2097152L, untouched.entries[0].msgId)
        assertEquals(3145728L, untouched.entries[0].thumbMsgId)
        assertEquals(listOf(DrivePart(2097152, 10), DrivePart(4194304, 20)), untouched.entries[0].parts)
        assertEquals(57L, untouched.entries[1].msgId)
    }

    @Test
    fun theMigrationNeverRunsTwice() {
        val once = DriveIndex(entries = listOf(entry("m2097152", msgId = 2097152)))
            .copy(idSpace = ID_SPACE_LEGACY)
            .migrateIdSpace()

        val twice = once.migrateIdSpace()

        assertSame(once, twice)
        // 2, not 2 / 1048576 = 0: a second division would have destroyed the id.
        assertEquals(2L, twice.entries.single().msgId)
    }

    @Test
    fun aSavedIndexKeepsTheServerMarker() {
        val index = DriveIndex(entries = listOf(entry("m2", msgId = 2, parts = listOf(DrivePart(2, 10)))))

        val parsed = DriveIndex.parse(index.toJson())

        assertEquals(ID_SPACE_SERVER, parsed?.idSpace)
        assertEquals(index, parsed)
    }

    @Test
    fun anIndexWithoutTheMarkerDoesNotMigrateTypicalServerIds() {
        // A lone server id that is a multiple of 2^20 is ambiguous; an ordinary id next to
        // it proves the index is already in server space.
        val windowsJson = """
            {"version":1,"entries":[
              {"id":"m2097152","folder":"/","name":"a.jpg","mime":"image/jpeg","kind":"image",
               "size":10,"msgId":2097152,"createdAt":1,"modifiedAt":2,
               "parts":[{"msgId":2097152,"size":10}]},
              {"id":"m57","folder":"/","name":"b.jpg","mime":"image/jpeg","kind":"image",
               "size":5,"msgId":57,"createdAt":1,"modifiedAt":2}]}
        """.trimIndent()

        val parsed = DriveIndex.parse(windowsJson)!!
        assertEquals(ID_SPACE_LEGACY, parsed.idSpace)

        val migrated = parsed.migrateIdSpace()
        assertEquals(2097152L, migrated.entries[0].msgId)
        assertEquals(listOf(DrivePart(2097152, 10)), migrated.entries[0].parts)
        assertEquals(57L, migrated.entries[1].msgId)

        // The marker is restored, so loading it again changes nothing.
        val reloaded = DriveIndex.parse(migrated.toJson())!!
        assertEquals(ID_SPACE_SERVER, reloaded.idSpace)
        assertSame(reloaded, reloaded.migrateIdSpace())
    }

    @Test
    fun anAllTdlibShapedIndexIsMigratedIncludingEntryIds() {
        val legacy = DriveIndex(
            entries = listOf(
                entry(
                    id = "m2097152",
                    msgId = 2097152,
                    thumbMsgId = 3145728,
                    parts = listOf(DrivePart(2097152, 10), DrivePart(4194304, 20)),
                ),
                entry(id = "m3145728", msgId = 3145728),
            ),
        ).copy(idSpace = ID_SPACE_LEGACY)

        val migrated = legacy.migrateIdSpace()

        assertEquals(ID_SPACE_SERVER, migrated.idSpace)
        assertEquals(listOf("m2", "m3145728"), migrated.entries.map { it.id })
        assertEquals(listOf(2L, 3L), migrated.entries.map { it.msgId })
    }

    @Test
    fun mergingAnOldIndexWithAServerOneMigratesBothSides() {
        val legacy = DriveIndex(
            entries = listOf(entry("m2097152", msgId = 2097152, parts = listOf(DrivePart(2097152, 10)))),
        ).copy(idSpace = ID_SPACE_LEGACY)
        val windows = DriveIndex(
            entries = listOf(entry("m2", msgId = 2, parts = listOf(DrivePart(2, 10)))),
        )

        val merged = mergeIndex(legacy, windows, nowMs = 100)

        assertEquals(ID_SPACE_SERVER, merged.idSpace)
        // The migrated entry id is "m2" too, so both sides are the same file, not duplicates.
        assertEquals(listOf("m2"), merged.entries.map { it.id })
        assertEquals(listOf(2L), merged.entries.map { it.msgId })
    }

    @Test
    fun aZeroThumbnailIdIsNoThumbnail() {
        val entry = DriveEntry.fromJson(
            org.json.JSONObject(
                """{"id":"m1","folder":"/","name":"x.jpg","mime":"image/jpeg","kind":"image",
                   "size":1,"msgId":1,"thumbMsgId":0,"createdAt":1,"modifiedAt":2}"""
            )
        )

        assertNull(entry.thumbMsgId)
    }
}
