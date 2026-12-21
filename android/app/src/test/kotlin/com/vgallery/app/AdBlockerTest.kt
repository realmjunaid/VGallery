package com.vgallery.app

import com.vgallery.app.ui.browser.AdBlocker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
