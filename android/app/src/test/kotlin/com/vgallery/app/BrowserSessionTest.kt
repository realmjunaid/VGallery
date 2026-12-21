package com.vgallery.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.browser.BrowserViewModel
import com.vgallery.app.ui.browser.SavedSession
import com.vgallery.app.ui.browser.SavedTab
import com.vgallery.app.ui.browser.SearchEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserSessionTest {

    @After
    fun resetEngine() {
        BrowserViewModel.activeSearchEngine = SearchEngine.GOOGLE
    }

    @Test
    fun sessionRoundTripsAndKeepsTheActiveTab() {
        val session = SavedSession(
            tabs = listOf(
                SavedTab("https://a.example/", "A", false),
                SavedTab("https://b.example/x?y=1", "B", true),
            ),
            activeIndex = 1,
        )
        val parsed = SavedSession.parse(session.toJson())
        assertEquals(session, parsed)
    }

    @Test
    fun sessionDropsNonWebTabsAndClampsTheActiveIndex() {
        val raw = """{"active":9,"tabs":[{"url":"about:blank","title":"x"},{"url":"https://ok.example/","title":"ok"}]}"""
        val parsed = SavedSession.parse(raw)!!
        assertEquals(1, parsed.tabs.size)
        assertEquals(0, parsed.activeIndex)
    }

    @Test
    fun emptyOrBrokenSessionIsNull() {
        assertNull(SavedSession.parse(""))
        assertNull(SavedSession.parse("{not json"))
        assertNull(SavedSession.parse("""{"active":0,"tabs":[]}"""))
    }

    @Test
    fun plainTextGoesToTheChosenEngine() {
        assertTrue(BrowserViewModel.normalizeUrl("cats and dogs").startsWith("https://www.google.com/search?q="))
        BrowserViewModel.activeSearchEngine = SearchEngine.DUCKDUCKGO
        assertTrue(BrowserViewModel.normalizeUrl("cats and dogs").startsWith("https://duckduckgo.com/?q=cats"))
        // An address stays an address whatever the engine.
        assertEquals("https://example.com", BrowserViewModel.normalizeUrl("example.com"))
    }

    @Test
    fun unknownEngineIdFallsBackToGoogle() {
        assertEquals(SearchEngine.GOOGLE, SearchEngine.fromId("nope"))
        assertEquals(SearchEngine.BRAVE, SearchEngine.fromId("brave"))
    }
}
