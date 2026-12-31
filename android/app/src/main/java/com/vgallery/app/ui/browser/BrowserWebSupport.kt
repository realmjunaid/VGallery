package com.vgallery.app.ui.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast

/** Schemes that name another app: the dialler, mail, messages, maps and the store. */
private val APP_SCHEMES = setOf("tel", "mailto", "sms", "smsto", "mms", "geo", "market")

/** Data an `intent://` link must never point another app at. */
private val LOCAL_SCHEMES = setOf("file", "content", "javascript", "data")

/**
 * The intent for a link another app should open, or null when the WebView keeps it.
 *
 * `intent://` links come from web pages, so they are stripped of anything that would let a page
 * choose a private component or reach local files.
 */
internal fun externalLinkIntent(url: String): Intent? {
    val scheme = url.substringBefore(':', "").lowercase()
    return when (scheme) {
        in APP_SCHEMES -> Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)

        "intent" -> runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }
            .getOrNull()
            ?.takeIf { it.data?.scheme?.lowercase() !in LOCAL_SCHEMES }
            ?.apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                component = null
                selector = null
                flags = 0
            }

        else -> null
    }
}

/**
 * A popup is a single WebView, and a WebView cannot host its own child window (Android throws).
 * With multiple windows off, `window.open` inside the popup just loads in place.
 */
internal fun configurePopupWindows(settings: WebSettings) {
    settings.setSupportMultipleWindows(false)
}

/** Where the link under the last tap goes, or null when the tap was not on a link. */
internal fun tappedLink(webView: WebView): String? {
    val type = webView.hitTestResult.type
    if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE && type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return null
    // For a linked picture the hit result holds the picture's address; this holds the link's.
    val message = Handler(Looper.getMainLooper()).obtainMessage()
    webView.requestFocusNodeHref(message)
    return message.data.getString("url")?.ifBlank { null }
}

/**
 * Finds "tab-unders": one tap opens the site's own page in a new window and sends the page left
 * behind to an ad.
 */
internal class TabUnderGuard(private val windowMs: Long = 1_500L) {
    private var windowAt = Long.MIN_VALUE / 2

    fun windowAsked(nowMs: Long) {
        windowAt = nowMs
    }

    fun suspects(nowMs: Long): Boolean = nowMs - windowAt < windowMs
}

/** Takes a WebView whose renderer has died off the screen; it can never be used again. */
internal fun discardDeadWebView(webView: WebView) {
    (webView.parent as? ViewGroup)?.removeView(webView)
    webView.destroy()
}

/**
 * Holds the page's `<input type="file">` callback while the system picker is open. Every callback is
 * answered exactly once, or the page's upload button stops working until it is reloaded.
 */
internal class FileUploadRequests {
    private var pending: ValueCallback<Array<Uri>>? = null

    fun start(callback: ValueCallback<Array<Uri>>, launch: () -> Unit) {
        answer(null)
        pending = callback
        runCatching(launch).onFailure { answer(null) }
    }

    fun deliver(resultCode: Int, data: Intent?) {
        val picked = if (resultCode == Activity.RESULT_OK) pickedUris(data) else emptyList()
        answer(picked.takeIf { it.isNotEmpty() }?.toTypedArray())
    }

    private fun answer(value: Array<Uri>?) {
        val callback = pending ?: return
        pending = null
        callback.onReceiveValue(value)
    }

    /** Only content URIs: a `file://` answer could point the page at this app's own files. */
    private fun pickedUris(data: Intent?): List<Uri> {
        val clip = data?.clipData
        val uris = if (clip != null) {
            (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        } else {
            listOfNotNull(data?.data)
        }
        return uris.filter { it.scheme == "content" }
    }
}

/** Stops a page that keeps killing its renderer from being reloaded in a loop. */
internal class RendererCrashGuard(private val windowMs: Long = 30_000L) {
    private val lastCrash = mutableMapOf<String, Long>()

    fun shouldReload(tabId: String, nowMs: Long): Boolean {
        val previous = lastCrash.put(tabId, nowMs)
        return previous == null || nowMs - previous > windowMs
    }
}

/**
 * Hands `tel:`, `mailto:`, `intent://` and the like to the app that owns them. True when the WebView
 * must not load the link itself. A page needs a tap (or a redirect from one) to leave the browser.
 */
internal fun openExternalLink(view: WebView, request: WebResourceRequest): Boolean {
    val intent = externalLinkIntent(request.url?.toString().orEmpty()) ?: return false
    if (!request.hasGesture() && !request.isRedirect) return true
    runCatching { view.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
        val fallback = intent.getStringExtra("browser_fallback_url")
        if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
            view.loadUrl(fallback)
        } else {
            Toast.makeText(view.context, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }
    return true
}

/** The system picker for a page's `<input type="file">`, allowing several files when asked. */
internal fun fileChooserIntent(params: WebChromeClient.FileChooserParams): Intent =
    params.createIntent().apply {
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }
