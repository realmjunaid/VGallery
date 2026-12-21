package com.vgallery.app

import com.vgallery.app.data.download.isSocialVideoPage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialVideoPageTest {
    @Test
    fun onlyVideoPagesAreReadAhead() {
        assertTrue(isSocialVideoPage("https://m.youtube.com/watch?v=abc"))
        assertTrue(isSocialVideoPage("https://www.youtube.com/shorts/abc"))
        assertTrue(isSocialVideoPage("https://youtu.be/abc"))
        assertTrue(isSocialVideoPage("https://www.tiktok.com/@a/video/1"))
        assertFalse(isSocialVideoPage("https://m.youtube.com/"))
        assertFalse(isSocialVideoPage("https://www.facebook.com/"))
        assertFalse(isSocialVideoPage("https://example.com/watch"))
    }
}
