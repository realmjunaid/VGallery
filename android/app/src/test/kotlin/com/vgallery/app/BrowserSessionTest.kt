package com.vgallery.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.browser.BrowserTab
import com.vgallery.app.ui.browser.BrowserUiState
import com.vgallery.app.ui.browser.BrowserViewModel
import com.vgallery.app.ui.browser.SavedSession
import com.vgallery.app.ui.browser.SavedTab
import com.vgallery.app.ui.browser.SearchEngine
import com.vgallery.app.ui.browser.withLastSession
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

    private val lastTime = SavedSession(
        listOf(SavedTab("https://a.example/", "A", false), SavedTab("https://b.example/", "B", false)),
        activeIndex = 1,
    )

    private fun startedWith(url: String = BrowserViewModel.DEFAULT_HOME_URL) = BrowserTab(url = url).let {
        BrowserUiState(tabs = listOf(it), activeTabId = it.id, addressBar = it.url)
    }

    @Test
    fun aClosedAppStartsOnANewTabAndKeepsTheOldOnes() {
        val start = startedWith()
        val state = start.withLastSession(lastTime, returning = false) { false }
        assertEquals(listOf("https://a.example/", "https://b.example/", start.addressBar), state.tabs.map { it.url })
        assertEquals(start.activeTabId, state.activeTabId)
        assertTrue(BrowserViewModel.isNewTabPage(state.addressBar))
    }

    @Test
    fun aPageOpenedBeforeTheOldTabsArriveDoesNotLoseThem() {
        val state = startedWith("https://new.example/").withLastSession(lastTime, returning = true) { false }
        assertEquals(3, state.tabs.size)
        assertEquals("https://new.example/", state.addressBar)
    }

    @Test
    fun anAppAndroidDroppedFromMemoryGoesBackToItsPage() {
        val state = startedWith().withLastSession(lastTime, returning = true) { false }
        assertEquals(2, state.tabs.size)
        assertEquals("https://b.example/", state.tabs.first { it.id == state.activeTabId }.url)
        val onNewTab = startedWith().withLastSession(lastTime.copy(activeIndex = -1), returning = true) { false }
        assertTrue(BrowserViewModel.isNewTabPage(onNewTab.addressBar))
    }

    @Test
    fun theNewestTabsAreKeptWhenThereAreTooMany() {
        val many = SavedSession((1..130).map { SavedTab("https://x.example/$it", "", false) }, activeIndex = 129)
        val parsed = SavedSession.parse(many.toJson())!!
        assertEquals("https://x.example/130", parsed.tabs[parsed.activeIndex].url)
        assertEquals(100, parsed.tabs.size)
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
