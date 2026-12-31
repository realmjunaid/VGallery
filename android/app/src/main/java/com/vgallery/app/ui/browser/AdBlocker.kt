package com.vgallery.app.ui.browser

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Lightweight host + path ad blocker for the in-app WebView.
 * Blocks common ad/tracker hosts and obvious ad URL paths; no remote list download.
 */
object AdBlocker {

    fun shouldBlock(url: String): Boolean {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (isAdHost(host)) return true
        val pathAndQuery = buildString {
            append(uri.encodedPath.orEmpty().lowercase(Locale.US))
            uri.encodedQuery?.let {
                append('?')
                append(it.lowercase(Locale.US))
            }
        }
        return BLOCKED_PATH_MARKERS.any { marker -> pathAndQuery.contains(marker) }
    }

    /** Blocking applies unless it is off or the user allowed ads on this site. */
    fun isActive(enabled: Boolean, pageHost: String?, exceptions: Set<String>): Boolean {
        if (!enabled) return false
        val page = pageHost?.lowercase(Locale.US)
        return page.isNullOrBlank() || exceptions.none { page == it || page.endsWith(".$it") }
    }

    /** True when [host] is one of the known ad or popunder networks. */
    fun isAdHost(host: String?): Boolean {
        // Looks up the host and each parent domain, not every entry of the list.
        var name = host?.lowercase(Locale.US) ?: return false
        while (name !in BLOCKED_SUFFIXES) {
            name = name.substringAfter('.', "").ifEmpty { return false }
        }
        return true
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
        )

    fun intercept(
        request: WebResourceRequest,
        enabled: Boolean,
        pageHost: String? = null,
        exceptions: Set<String> = emptySet(),
    ): WebResourceResponse? {
        if (!isActive(enabled, pageHost, exceptions)) return null
        val page = pageHost?.lowercase(Locale.US)
        val url = request.url?.toString() ?: return null
        FilterLists.awaitLoaded()
        // Never block the main document of the page itself — only subresources / navigations
        // that match ad hosts or ad path markers.
        if (request.isForMainFrame) {
            return if (isAdHost(request.url?.host)) emptyResponse() else null
        }
        val blocked = shouldBlock(url) || FilterLists.engine?.blocks(url, page, typeOf(request)) == true
        return if (blocked) emptyResponse() else null
    }

    /** True when a window opening on [url] is a popup ad. */
    fun isPopupAd(url: String, pageHost: String?): Boolean =
        isAdHost(runCatching { android.net.Uri.parse(url).host }.getOrNull()) ||
            FilterLists.engine?.blocks(url, pageHost, "popup") == true

    /** True when a page may not send the user on to [url]: an ad network, or a page the lists refuse. */
    fun isAdPage(url: String, pageHost: String?): Boolean {
        val host = hostOf(url) ?: return false
        return !FilterEngine.sameSite(host, pageHost) &&
            (isAdHost(host) || FilterLists.engine?.blocks(url, pageHost, FilterEngine.DOCUMENT) == true)
    }

    /** What to do with a window a page wants to open. */
    enum class Popup { OPEN, ASK, DROP }

    /**
     * Popup ads change their address daily, so a list alone never catches them. What gives them
     * away is that the user tapped something else: a window on another site opens by itself only
     * when it is where the tapped link ([tappedLink]) goes, or a sign-in or share page.
     */
    fun popup(url: String, pageHost: String?, tappedLink: String?): Popup {
        val host = hostOf(url)
        return when {
            isPopupAd(url, pageHost) -> Popup.DROP
            host != null && FilterEngine.sameSite(host, pageHost) -> Popup.OPEN
            tappedLink != null && leadsTo(tappedLink, url) -> Popup.OPEN
            // Another app's link (the Play Store) that nobody tapped.
            host == null || !url.startsWith("http", ignoreCase = true) -> Popup.DROP
            WINDOW_SITES.any { FilterEngine.sameSite(host, it) } -> Popup.OPEN
            else -> Popup.ASK
        }
    }

    /** Sites add tracking to a link as it is tapped, so the same site is close enough. */
    private fun leadsTo(link: String, url: String): Boolean {
        val linkHost = hostOf(link)
        return if (linkHost == null) link == url else hostOf(url)?.let { FilterEngine.sameSite(it, linkHost) } == true
    }

    private fun hostOf(url: String): String? =
        runCatching { android.net.Uri.parse(url).host }.getOrNull()?.lowercase(Locale.US)?.ifEmpty { null }

    /** Sign-in, payment and share pages that sites open from a button instead of a link. */
    private val WINDOW_SITES = listOf(
        "google.com", "youtube.com", "facebook.com", "apple.com", "microsoftonline.com", "live.com", "github.com",
        "twitter.com", "x.com", "linkedin.com", "t.me", "telegram.org", "wa.me", "whatsapp.com",
        "pinterest.com", "reddit.com", "discord.com", "paypal.com", "stripe.com", "bkash.com",
    )

    /** The WebView does not say what a request is for; its Accept header and extension do. */
    private fun typeOf(request: WebResourceRequest): String {
        val accept = request.requestHeaders?.get("Accept").orEmpty()
        val path = request.url?.path.orEmpty().lowercase(Locale.US)
        return when {
            accept.startsWith("image/") -> "image"
            accept.startsWith("text/css") || path.endsWith(".css") -> "stylesheet"
            accept.startsWith("text/html") -> "subdocument"
            path.endsWith(".js") -> "script"
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") -> "media"
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf") -> "font"
            else -> "xhr"
        }
    }

    /** Obvious ad/tracker path fragments (checked on non-main-frame requests). */
    private val BLOCKED_PATH_MARKERS = listOf(
        "/ads/",
        "/adserve",
        "/adservice",
        "/adserver",
        "/pagead",
        "/pagead2",
        "doubleclick",
        "googlesyndication",
        "googleadservices",
        "/gen_204",
        "/pixel?",
        "/pixel/",
        "/beacon",
        "adsystem",
        "/prebid",
        "/preroll",
        "adsbygoogle",
        "/aax2/",
        "/adj?",
        "/adjs?",
        "/adunit",
        "imasdk.googleapis",
    )

    /** Compact built-in list — major ad/analytics CDNs without shipping EasyList. */
    private val BLOCKED_SUFFIXES = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "googleanalytics.com",
        "googleoptimize.com",
        "app-measurement.com",
        "2mdn.net",
        "pagead2.googlesyndication.com",
        "adservice.google.com",
        "adservice.google.co.uk",
        "partner.googleadservices.com",
        "adnxs.com",
        "adsrvr.org",
        "advertising.com",
        "adsafeprotected.com",
        "adform.net",
        "adcolony.com",
        "ads-twitter.com",
        "static.ads-twitter.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "c.amazon-adsystem.com",
        "scorecardresearch.com",
        "quantserve.com",
        "outbrain.com",
        "taboola.com",
        "criteo.com",
        "criteo.net",
        "moatads.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "bidswitch.net",
        "smartadserver.com",
        "media.net",
        "mgid.com",
        "popads.net",
        "popcash.net",
        "popmyads.com",
        "onclickads.net",
        "onclicka.com",
        "adcash.com",
        "hilltopads.net",
        "clickadu.com",
        "trafficjunky.net",
        "monetag.com",
        "highperformanceformat.com",
        "profitableratecpm.com",
        "effectiveratecpm.com",
        "revenuecpmgate.com",
        "bidvertiser.com",
        "evadav.com",
        "richads.com",
        "galaksion.com",
        "propellerads.com",
        "adsterra.com",
        "exoclick.com",
        "juicyads.com",
        "serving-sys.com",
        "demdex.net",
        "everesttech.net",
        "omtrdc.net",
        "hotjar.com",
        "clarity.ms",
        "mixpanel.com",
        "segment.io",
        "segment.com",
        "amplitude.com",
        "branch.io",
        "mopub.com",
        "unityads.unity3d.com",
        "flurry.com",
        "facebook.net",
        "connect.facebook.net",
        "tr.snapchat.com",
        "sc-static.net",
        "ads.linkedin.com",
        "px.ads.linkedin.com",
        "ads-api.twitter.com",
        "ads.yahoo.com",
        "adtechus.com",
        "adtech.de",
        "yieldmo.com",
        "sharethrough.com",
        "indexww.com",
        "sovrn.com",
        "lijit.com",
        "3lift.com",
        "rlcdn.com",
        "bluekai.com",
        "krxd.net",
        "exelator.com",
        "agkn.com",
        "mathtag.com",
        "turn.com",
        "rfihub.com",
        "contextweb.com",
        "bidr.io",
        "1rx.io",
        "liadm.com",
        "inmobi.com",
        "smaato.net",
        "chartboost.com",
        "vungle.com",
        "applovin.com",
        "applvn.com",
        "ironsrc.com",
        "supersonicads.com",
        "admob.com",
        "ads.mopub.com",
        "teads.tv",
        "outbrainimg.com",
        "zemanta.com",
        "revcontent.com",
        "mgid.com",
        "adthrive.com",
        "mediavine.com",
        "futuristicadvantage.com",
        "sneakystimuli.com",
        "doubleverify.com",
        "adobedtm.com",
        "omappapi.com",
        "onesignal.com",
        "pushwoosh.com",
        "browser-intake.googleapis.com",
        "safeframe.googlesyndication.com",
        "tpc.googlesyndication.com",
        "pagead46.l.doubleclick.net",
        "googleads.g.doubleclick.net",
        "cm.g.doubleclick.net",
        "ad.doubleclick.net",
        "static.doubleclick.net",
        "stats.g.doubleclick.net",
    )
}
