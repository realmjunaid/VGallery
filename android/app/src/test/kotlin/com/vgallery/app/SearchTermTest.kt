package com.vgallery.app

import com.vgallery.app.ui.browser.searchTermOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTermTest {
    @Test
    fun readsTheWordsBackFromAResultPage() {
        assertEquals("server anywhere", searchTermOf("https://www.google.com/search?q=server+anywhere&sourceid=x"))
        assertEquals("a b", searchTermOf("https://duckduckgo.com/?q=a%20b"))
        assertNull(searchTermOf("https://example.com/?q=hello"))
        assertNull(searchTermOf("https://www.google.com/maps"))
    }
}
