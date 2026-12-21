package com.vgallery.app

import com.vgallery.app.ui.browser.FilterEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterEngineTest {
    private val engine = listOf(
        "[Adblock Plus 2.0]",
        "||adnet.example^",
        "||cdn.example/banner/*/ad.js\$script",
        "&ad_type=video",
        "||widgets.example^\$third-party",
        "@@||adnet.example/allowed/\$image",
        "||popunder.example^\$popup",
        "##.ad-box",
        "##.sponsored",
        "news.example#@#.sponsored",
        "shop.example##.promo",
        "shop.example##+js(set, x, true)",
        "##div:has-text(Ad)",
    ).fold(FilterEngine.Builder()) { builder, line -> builder.add(line) }.build()

    private fun blocks(url: String, page: String = "news.example", type: String = "xhr") =
        engine.blocks(url, page, type)

    @Test
    fun `network rules honour domain, path, type, party and exceptions`() {
        assertTrue(blocks("https://x.adnet.example/a"))
        assertFalse(blocks("https://notadnet.example/a"))
        assertFalse(blocks("https://adnet.example/allowed/1.png", type = "image"))
        assertTrue(blocks("https://cdn.example/banner/7/ad.js", type = "script"))
        assertFalse(blocks("https://cdn.example/banner/7/ad.js", type = "image"))
        assertTrue(blocks("https://v.example/get?x=1&ad_type=video"))
        assertTrue(blocks("https://widgets.example/w.js"))
        assertFalse(blocks("https://widgets.example/w.js", page = "www.widgets.example"))
        assertTrue(blocks("https://popunder.example/go", type = "popup"))
        assertFalse(blocks("https://popunder.example/go"))
    }

    @Test
    fun `hiding rules follow the site and skip what cannot run`() {
        val news = engine.css("www.news.example")
        assertTrue(".ad-box" in news)
        assertFalse(".sponsored" in news)
        assertFalse(".promo" in news)
        val shop = engine.css("shop.example")
        assertTrue(".promo" in shop)
        assertFalse("+js" in shop)
        assertFalse("has-text" in shop)
    }
}
