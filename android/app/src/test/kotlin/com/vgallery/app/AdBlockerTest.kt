package com.vgallery.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.browser.AdBlocker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdBlockerTest {

    @Test
    fun ordinaryPathsThatOnlySoundLikeAdsAreLoaded() {
        listOf(
            "https://music.example.com/api/track/123",
            "https://shop.example.com/tracking/order-9",
            "https://github.com/sponsors/someone",
            "https://news.example.com/ad/classifieds.css",
        ).forEach { assertFalse(it, AdBlocker.shouldBlock(it)) }
    }

    @Test
    fun knownAdRequestsAreStillBlocked() {
        listOf(
            "https://ad.doubleclick.net/x",
            "https://example.com/pagead/show_ads.js",
            "https://example.com/ads/banner.png",
        ).forEach { assertTrue(it, AdBlocker.shouldBlock(it)) }
    }
}
