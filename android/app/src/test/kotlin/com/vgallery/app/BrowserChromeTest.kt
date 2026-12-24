package com.vgallery.app

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.browser.BrowserTab
import com.vgallery.app.ui.browser.ClosedTabs
import com.vgallery.app.ui.browser.PageError
import com.vgallery.app.ui.browser.PageErrorScreen
import com.vgallery.app.ui.browser.createTabWebView
import com.vgallery.app.ui.browser.findCountLabel
import com.vgallery.app.ui.browser.reopenTabs
import com.vgallery.app.ui.browser.tabsToUnload
import com.vgallery.app.ui.browser.toolbarHiddenAfterDrag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
class BrowserChromeTest {

    @get:Rule
    val compose = createComposeRule()

    // ── address bar ──

    private fun afterDrag(hidden: Boolean, dy: Float, scrolled: Int, longPage: Boolean = true) =
        toolbarHiddenAfterDrag(hidden, dy, scrolled, longPage, threshold = 50f)

    @Test
    fun readingDownThePageHidesTheBarAndPullingBackShowsIt() {
        assertTrue(afterDrag(hidden = false, dy = -200f, scrolled = 180))
        assertFalse(afterDrag(hidden = true, dy = 200f, scrolled = -180))
        // Even at the top, or in a box of its own, where the page does not move.
        assertFalse(afterDrag(hidden = true, dy = 200f, scrolled = 0))
    }

    @Test
    fun aTapAShortPageOrAScrollingBoxLeavesTheBarAlone() {
        assertTrue(afterDrag(hidden = true, dy = 5f, scrolled = 0))
        assertFalse(afterDrag(hidden = false, dy = -10f, scrolled = 10))
        assertFalse(afterDrag(hidden = false, dy = -200f, scrolled = 0))
        assertFalse(afterDrag(hidden = false, dy = -200f, scrolled = 60, longPage = false))
    }

    // ── tabs ──

    @Test
    fun onlyTheOldestTabsAreUnloadedAndNeverTheOpenOne() {
        val used = mapOf("a" to 1L, "b" to 2L, "c" to 3L, "d" to 4L)
        assertEquals(listOf("a"), tabsToUnload(used, activeId = "d", limit = 3))
        assertEquals(listOf("b"), tabsToUnload(used, activeId = "a", limit = 3))
        assertEquals(emptyList<String>(), tabsToUnload(used, activeId = "a", limit = 4))
    }

    private fun tab(id: String, url: String = "https://$id.example/") = BrowserTab(id = id, url = url)

    @Test
    fun undoPutsAClosedTabBackInItsPlace() {
        val closed = ClosedTabs(listOf(IndexedValue(1, tab("b"))))
        val tabs = reopenTabs(listOf(tab("a"), tab("c")), closed)
        assertEquals(listOf("a", "b", "c"), tabs.map { it.id })
    }

    @Test
    fun undoAfterClosingAllDropsTheBlankTabUnlessItWasUsed() {
        val closed = ClosedTabs(listOf(tab("a"), tab("b")).withIndex().toList(), "b", placeholderId = "new")
        assertEquals(listOf("a", "b"), reopenTabs(listOf(tab("new", "about:blank")), closed).map { it.id })
        assertEquals(listOf("a", "b", "new"), reopenTabs(listOf(tab("new")), closed).map { it.id })
    }

    // ── find in page ──

    @Test
    fun theFindCountReadsLikeAPosition() {
        assertEquals("", findCountLabel("", 0, 0))
        assertEquals("0/0", findCountLabel("cat", 0, 0))
        assertEquals("3/12", findCountLabel("cat", 2, 12))
    }

    // ── pages that do not open ──

    private val errors = mutableListOf<PageError?>()

    private fun webView() = createTabWebView(
        context = ApplicationProvider.getApplicationContext<Context>(),
        tabId = "t",
        desktopSiteState = mutableStateOf(false),
        adBlockEnabledState = mutableStateOf(false),
        exceptionsState = mutableStateOf(emptySet()),
        tabUrlProvider = { "" },
        onPageFinished = { _, _ -> },
        onHistoryChanged = { _, _ -> },
        onProgress = {},
        onTitle = {},
        onDownload = { _, _, _, _, _ -> },
        onLinkContextMenu = {},
        onCreateWindow = { _, _ -> false },
        onEnterFullscreen = { _, _ -> },
        onExitFullscreen = {},
        onPageError = { errors += it },
    )

    private fun request(url: String, mainFrame: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    @Test
    fun aFailedPageIsExplainedButAFailedPictureIsNot() {
        val view = webView()
        val client = shadowOf(view).webViewClient
        client.onReceivedError(view, request("https://x.example/a.png", mainFrame = false), null)
        assertEquals(emptyList<PageError?>(), errors)

        client.onReceivedError(view, request("https://x.example/", mainFrame = true), null)
        assertEquals("https://x.example/", errors.single()?.url)
    }

    @Test
    fun theNextPageClearsTheError() {
        val view = webView()
        shadowOf(view).webViewClient.shouldInterceptRequest(view, request("https://y.example/", mainFrame = true))
        ShadowLooper.idleMainLooper()
        assertNull(errors.single())
    }

    @Test
    fun errorsNameTheSiteAndTheCause() {
        val offline = PageError.of("https://www.news.example/x", WebViewClient.ERROR_HOST_LOOKUP)
        assertEquals("Site not found", offline.title)
        assertTrue("news.example" in offline.detail)
        assertEquals(
            PageError.notPrivate("https://news.example/"),
            PageError.of("https://news.example/", WebViewClient.ERROR_FAILED_SSL_HANDSHAKE),
        )
    }

    @Test
    fun theErrorScreenOffersRetry() {
        var retried = 0
        compose.setContent {
            PageErrorScreen(PageError("https://x.example/", "Could not connect", "No answer"), onRetry = { retried++ })
        }
        compose.onNodeWithText("Could not connect").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retried)
    }
}
