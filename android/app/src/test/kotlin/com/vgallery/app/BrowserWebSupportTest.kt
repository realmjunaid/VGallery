package com.vgallery.app

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.ui.browser.FileUploadRequests
import com.vgallery.app.ui.browser.RendererCrashGuard
import com.vgallery.app.ui.browser.configurePopupWindows
import com.vgallery.app.ui.browser.createTabWebView
import com.vgallery.app.ui.browser.externalLinkIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class BrowserWebSupportTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun tabWebView(
        onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean = { _, _ -> false },
        onRendererGone: (WebView) -> Unit = {},
    ) = createTabWebView(
        context = context,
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
        onRendererGone = onRendererGone,
        onFileChooser = onFileChooser,
    )

    private fun request(url: String, gesture: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private fun startedIntent() = shadowOf(context as Application).nextStartedActivity

    @Test
    fun tappingAPhoneLinkOpensTheDialler() {
        val webView = tabWebView()
        val handled = shadowOf(webView).webViewClient
            .shouldOverrideUrlLoading(webView, request("tel:123", gesture = true))
        assertTrue(handled)
        assertEquals(Uri.parse("tel:123"), startedIntent()?.data)
    }

    @Test
    fun aPageCannotOpenAnotherAppWithoutATap() {
        val webView = tabWebView()
        val handled = shadowOf(webView).webViewClient
            .shouldOverrideUrlLoading(webView, request("tel:123", gesture = false))
        assertTrue(handled)
        assertNull(startedIntent())
    }

    @Test
    fun anUploadButtonReachesThePicker() {
        var asked = false
        val webView = tabWebView(onFileChooser = { _, _ -> asked = true; true })
        val params = object : WebChromeClient.FileChooserParams() {
            override fun getMode() = MODE_OPEN
            override fun getAcceptTypes() = arrayOf("image/*")
            override fun isCaptureEnabled() = false
            override fun getTitle(): CharSequence? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent() = Intent(Intent.ACTION_GET_CONTENT)
        }
        val handled = shadowOf(webView).webChromeClient.onShowFileChooser(webView, Answer(), params)
        assertTrue(handled)
        assertTrue(asked)
    }

    // ── popup windows ──

    @Test
    fun aPopupDoesNotAskForChildWindowsItCannotHost() {
        val webView = WebView(context)
        configurePopupWindows(webView.settings)
        assertFalse(webView.settings.supportMultipleWindows())
    }

    // ── renderer death ──

    @Test
    fun aDeadRendererIsHandledInsteadOfKillingTheApp() {
        var gone: WebView? = null
        val webView = tabWebView(onRendererGone = { gone = it })
        val detail = object : RenderProcessGoneDetail() {
            override fun didCrash() = true
            override fun rendererPriorityAtExit() = 0
        }

        val handled = shadowOf(webView).webViewClient.onRenderProcessGone(webView, detail)

        assertTrue(handled)
        assertSame(webView, gone)
    }

    @Test
    fun aPageThatKeepsCrashingIsNotReloadedForever() {
        val guard = RendererCrashGuard(windowMs = 30_000L)
        assertTrue(guard.shouldReload("a", nowMs = 1_000L))
        assertFalse(guard.shouldReload("a", nowMs = 2_000L))
        assertTrue(guard.shouldReload("b", nowMs = 2_000L))
        assertTrue(guard.shouldReload("a", nowMs = 60_000L))
    }

    // ── links other apps own ──

    @Test
    fun webPagesStayInTheBrowser() {
        listOf("https://example.com", "http://example.com/a", "about:blank", "data:text/plain,x")
            .forEach { assertNull(it, externalLinkIntent(it)) }
    }

    @Test
    fun phoneAndMailLinksOpenTheirApps() {
        listOf("tel:+15551234", "mailto:a@example.com", "sms:123", "geo:0,0?q=x").forEach {
            val intent = externalLinkIntent(it)
            assertNotNull(it, intent)
            assertEquals(Intent.ACTION_VIEW, intent!!.action)
            assertEquals(Uri.parse(it), intent.data)
        }
    }

    @Test
    fun localFilesAreNeverHandedToAnotherApp() {
        listOf("file:///data/data/x", "content://x/y", "javascript:alert(1)")
            .forEach { assertNull(it, externalLinkIntent(it)) }
    }

    @Test
    fun anIntentLinkCannotPickAPrivateComponent() {
        val intent = externalLinkIntent(
            "intent://scan/#Intent;scheme=zxing;package=com.example.scan;" +
                "component=com.vgallery.app/.Secret;end",
        )!!
        assertNull(intent.component)
        assertNull(intent.selector)
        assertEquals("com.example.scan", intent.`package`)
        assertTrue(intent.categories.contains(Intent.CATEGORY_BROWSABLE))
    }

    @Test
    fun anIntentLinkCannotSmuggleInAFile() {
        assertNull(externalLinkIntent("intent:///sdcard/x#Intent;scheme=file;end"))
        assertNull(externalLinkIntent("intent://x/y#Intent;scheme=content;end"))
    }

    // ── file upload ──

    private class Answer : android.webkit.ValueCallback<Array<Uri>> {
        val values = mutableListOf<List<Uri>?>()
        override fun onReceiveValue(value: Array<Uri>?) {
            values += value?.toList()
        }
    }

    @Test
    fun thePickedFilesGoBackToThePage() {
        val requests = FileUploadRequests()
        val answer = Answer()
        val first = Uri.parse("content://docs/1")
        val second = Uri.parse("content://docs/2")
        val data = Intent().apply {
            clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
        }

        requests.start(answer) {}
        requests.deliver(Activity.RESULT_OK, data)

        assertEquals(listOf(listOf(first, second)), answer.values)
    }

    @Test
    fun cancellingAnswersThePageWithNothing() {
        val requests = FileUploadRequests()
        val answer = Answer()
        requests.start(answer) {}
        requests.deliver(Activity.RESULT_CANCELED, null)
        assertEquals(listOf<List<Uri>?>(null), answer.values)
    }

    @Test
    fun aNewRequestReleasesTheOneStillWaiting() {
        val requests = FileUploadRequests()
        val old = Answer()
        requests.start(old) {}
        requests.start(Answer()) {}
        assertEquals(listOf<List<Uri>?>(null), old.values)
    }

    @Test
    fun aPickerThatCannotOpenStillAnswersThePage() {
        val requests = FileUploadRequests()
        val answer = Answer()
        requests.start(answer) { error("no picker") }
        assertEquals(listOf<List<Uri>?>(null), answer.values)
    }

    @Test
    fun aPickerCannotHandThePageAFilePath() {
        val requests = FileUploadRequests()
        val answer = Answer()
        requests.start(answer) {}
        requests.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("file:///data/x")))
        assertEquals(listOf<List<Uri>?>(null), answer.values)
    }
}
