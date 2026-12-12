package com.vgallery.app

import com.vgallery.app.data.gallery.isTagAlbumKey
import com.vgallery.app.data.gallery.tagAlbumKey
import com.vgallery.app.data.gallery.tagIdFromAlbumKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM checks for tag album keys (org.json encode/decode needs an instrumented env). */
class TagFolderTest {

    @Test
    fun tagAlbumKeys_doNotCollideWithBuckets() {
        val key = tagAlbumKey("abc")
        assertTrue(isTagAlbumKey(key))
        assertFalse(isTagAlbumKey("Camera"))
        assertFalse(isTagAlbumKey(null))
        assertEquals("abc", tagIdFromAlbumKey(key))
    }

    @Test
    fun tagAlbumKeys_areStable() {
        assertEquals(tagAlbumKey("x"), tagAlbumKey("x"))
        assertTrue(tagAlbumKey("folder").startsWith("__vgallery_tag__:"))
    }
}
