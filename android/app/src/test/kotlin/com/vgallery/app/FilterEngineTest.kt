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

    private fun engineOf(vararg lines: String) =
        lines.fold(FilterEngine.Builder()) { builder, line -> builder.add(line) }.build()

    @Test
    fun `whole pages are refused only by rules about pages or bare domains`() {
        val engine = engineOf("||scam.example^\$doc", "||net.example^", "/banner.", "||all.example^\$all")
        fun page(url: String) = engine.blocks(url, "news.example", FilterEngine.DOCUMENT)
        assertTrue(page("https://scam.example/"))
        assertTrue(page("https://net.example/x"))
        assertTrue(page("https://all.example/x"))
        assertFalse(page("https://shop.example/banner.html"))
        assertFalse(engine.blocks("https://scam.example/a.png", "news.example", "image"))
    }

    @Test
    fun `newer options work - redirect, badfilter, to, denyallow, regex popups, any ending`() {
        val engine = engineOf(
            "||sdk.example/ads.js\$script,redirect=noop.js",
            "||kept.example^\$script",
            "||kept.example^\$script,badfilter",
            "*\$popup,domain=stream.*,denyallow=good.example",
            "/^https?:\\/\\/\\d+\\.\\d+\\.\\d+\\.\\d+\\/\$/\$popup,3p",
            "tube.*##.over",
        )
        assertTrue(engine.blocks("https://sdk.example/ads.js", "a.example", "script"))
        assertFalse(engine.blocks("https://kept.example/a.js", "a.example", "script"))
        assertTrue(engine.blocks("https://any.example/", "www.stream.to", "popup"))
        assertFalse(engine.blocks("https://good.example/", "stream.to", "popup"))
        assertFalse(engine.blocks("https://any.example/", "other.to", "popup"))
        assertTrue(engine.blocks("http://35.1.2.3/", "a.example", "popup"))
        assertTrue(".over" in engine.css("m.tube.co.uk"))
        assertFalse(".over" in engine.css("mytube.com"))
    }

    @Test
    fun `conditional parts follow the platform`() {
        val engine = engineOf(
            "!#if env_firefox", "||fox.example^", "!#else", "||notfox.example^", "!#endif",
            "!#if env_mobile && !ext_ubol", "||phone.example^", "!#endif",
        )
        assertFalse(engine.blocks("https://fox.example/", "a.example", "script"))
        assertTrue(engine.blocks("https://notfox.example/", "a.example", "script"))
        assertTrue(engine.blocks("https://phone.example/", "a.example", "script"))
    }

    // Set VG_FILTER_LISTS to a folder with the downloaded lists to run it.
    @Test
    fun `the real lists load and catch real popups`() {
        val dir = System.getenv("VG_FILTER_LISTS")?.let { java.io.File(it) }
        org.junit.Assume.assumeTrue(dir != null)
        val start = System.nanoTime()
        val builder = FilterEngine.Builder()
        dir!!.listFiles()!!.sorted().forEach { f -> f.useLines { l -> l.forEach { builder.add(it) } }; builder.endOfList() }
        val engine = builder.build()
        println("LISTS rules=${engine.ruleCount} ms=${(System.nanoTime() - start) / 1_000_000}")
        val t = System.nanoTime()
        repeat(1000) { engine.blocks("https://cdn.site$it.example/assets/js/app.$it.js?v=1&x=abc", "www.news.example", "script") }
        println("LISTS us per request=${(System.nanoTime() - t) / 1_000_000}")
        for (site in listOf("google.com", "wikipedia.org", "github.com", "daraz.com.bd", "bkash.com", "prothomalo.com", "reddit.com", "mega.nz", "mediafire.com", "telegram.org")) {
            assertFalse(site, engine.blocks("https://www.$site/", "news.example", FilterEngine.DOCUMENT))
            assertFalse(site, engine.blocks("https://www.$site/", "news.example", "popup"))
        }
    }
}
