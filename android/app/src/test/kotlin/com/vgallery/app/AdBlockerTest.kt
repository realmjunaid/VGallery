package com.vgallery.app

import com.vgallery.app.ui.browser.AdBlocker
import com.vgallery.app.ui.browser.AdBlocker.Popup
import com.vgallery.app.ui.browser.TabUnderGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// android.net.Uri is real only under Robolectric.
@RunWith(RobolectricTestRunner::class)
class AdBlockerTest {
    @Test
    fun `popunder networks and their subdomains are ad hosts, lookalikes are not`() {
        assertTrue(AdBlocker.isAdHost("www.profitableratecpm.com"))
        assertTrue(AdBlocker.isAdHost("Monetag.com"))
        assertFalse(AdBlocker.isAdHost("notmonetag.com"))
        assertFalse(AdBlocker.isAdHost("www.youtube.com"))
    }

    @Test
    fun `the toggle and the per-site exception both switch blocking off`() {
        assertTrue(AdBlocker.isActive(true, "m.youtube.com", emptySet()))
        assertFalse(AdBlocker.isActive(false, "m.youtube.com", emptySet()))
        assertFalse(AdBlocker.isActive(true, "m.youtube.com", setOf("youtube.com")))
    }

    @Test
    fun `a window opens only where the tap was going`() {
        fun popup(url: String, tapped: String? = null) = AdBlocker.popup(url, "movies.example.com", tapped)
        // Nobody tapped a link to it: a popup ad, or a button's window. The user is asked.
        assertEquals(Popup.ASK, popup("https://random-ad.net/x"))
        assertEquals(Popup.ASK, popup("https://random-ad.net/x", tapped = "https://movies.example.com/watch"))
        assertEquals(Popup.OPEN, popup("https://host.org/file?src=1", tapped = "https://www.host.org/file"))
        assertEquals(Popup.OPEN, popup("https://example.com/player"))
        assertEquals(Popup.OPEN, popup("https://accounts.google.com/o/oauth2"))
        // A known ad network never opens, even from a tapped link.
        assertEquals(Popup.DROP, popup("https://www.popads.net/x", tapped = "https://www.popads.net/x"))
        assertEquals(Popup.DROP, popup("market://details?id=ad"))
        assertEquals(Popup.OPEN, popup("market://details?id=app", tapped = "market://details?id=app"))
    }

    @Test
    fun `the page left behind by a new window is watched for a moment`() {
        val guard = TabUnderGuard(windowMs = 1_500)
        assertFalse(guard.suspects(0))
        guard.windowAsked(10_000)
        assertTrue(guard.suspects(10_400))
        assertFalse(guard.suspects(12_000))
    }
}
