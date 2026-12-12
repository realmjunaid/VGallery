package com.vgallery.app.ui.browser

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Lightweight host-based ad blocker for the in-app WebView.
 * Blocks common ad/tracker hosts via [intercept]; no remote list download.
 */
object AdBlocker {

    fun shouldBlock(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return BLOCKED_SUFFIXES.any { host == it || host.endsWith(".$it") }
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
        return if (shouldBlock(url)) emptyResponse() else null
    }

    private fun hostOf(url: String): String? = runCatching {
        android.net.Uri.parse(url).host?.lowercase(Locale.US)
    }.getOrNull()

    /** Compact built-in list — major ad/analytics CDNs without shipping EasyList. */
    private val BLOCKED_SUFFIXES = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "app-measurement.com",
        "2mdn.net",
        "adnxs.com",
        "adsrvr.org",
        "advertising.com",
        "adsafeprotected.com",
        "adform.net",
        "adcolony.com",
        "ads-twitter.com",
        "amazon-adsystem.com",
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
    )
}
