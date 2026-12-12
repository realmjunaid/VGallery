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
        if (BLOCKED_SUFFIXES.any { host == it || host.endsWith(".$it") }) return true
        val pathAndQuery = buildString {
            append(uri.encodedPath.orEmpty().lowercase(Locale.US))
            uri.encodedQuery?.let {
                append('?')
                append(it.lowercase(Locale.US))
            }
        }
        return BLOCKED_PATH_MARKERS.any { marker -> pathAndQuery.contains(marker) }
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
        if (!enabled) return null
        val page = pageHost?.lowercase(Locale.US)
        if (!page.isNullOrBlank() && exceptions.any { page == it || page.endsWith(".$it") }) {
            return null
        }
        val url = request.url?.toString() ?: return null
        // Never block the main document of the page itself — only subresources / navigations
        // that match ad hosts or ad path markers.
        if (request.isForMainFrame) {
            val host = request.url?.host?.lowercase(Locale.US)
            if (!host.isNullOrBlank() && BLOCKED_SUFFIXES.any { host == it || host.endsWith(".$it") }) {
                return emptyResponse()
            }
            return null
        }
        return if (shouldBlock(url)) emptyResponse() else null
    }

    /** Obvious ad/tracker path fragments (checked on non-main-frame requests). */
    private val BLOCKED_PATH_MARKERS = listOf(
        "/ads/",
        "/ad/",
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
        "/tracking/",
        "/track/",
        "adsystem",
        "/sponsor",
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
