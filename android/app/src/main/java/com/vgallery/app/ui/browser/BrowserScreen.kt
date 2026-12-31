package com.vgallery.app.ui.browser

import kotlinx.coroutines.delay
import androidx.webkit.WebViewCompat
import com.vgallery.app.ui.theme.SoftShape

import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.SurfaceCard
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.ReadOnlyComposable
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.view.MotionEvent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.vgallery.app.ui.theme.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import com.vgallery.app.ui.theme.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import com.vgallery.app.data.download.SavedPage
import java.io.File
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.glassDock
import com.vgallery.app.ui.theme.glassPanel
import com.vgallery.app.ui.theme.motionSpec
import kotlin.math.roundToInt

private val ChromeBar: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
private val OmniboxFill: Color
    @Composable @ReadOnlyComposable get() = TextPrimary.copy(alpha = 0.06f)
private val OmniboxStroke: Color
    @Composable @ReadOnlyComposable get() = TextPrimary.copy(alpha = 0.12f)
private val ChromeBlue: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary

/** Chrome-style long-press target: a link or an image. Text is left to the WebView's selection. */
internal data class LinkContextMenu(
    val url: String = "",
    val isImage: Boolean = false,
    val pageUrl: String = "",
    val linkText: String? = null,
)

@Composable
fun BrowserScreen(
    onOpenDownloads: () -> Unit = {},
    /** False while another main tab is shown — WebView stays alive but paused. */
    isActive: Boolean = true,
    /** One-shot URL from Downloads Properties (page / download link). */
    pendingOpenUrl: String? = null,
    onPendingOpenUrlConsumed: () -> Unit = {},
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val tabWebViews = remember { mutableStateMapOf<String, WebView>() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    var pendingWindowMessage by remember { mutableStateOf<Message?>(null) }
    /** The page that opened the popup window, and the link tapped on it. */
    var popupOpener by remember { mutableStateOf<Pair<String, String?>>("" to null) }
    var linkContextMenu by remember { mutableStateOf<LinkContextMenu?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var addressFocused by remember { mutableStateOf(false) }
    var videoFullscreenView by remember { mutableStateOf<View?>(null) }
    var videoFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var grabSheetVisible by remember { mutableStateOf(false) }
    var grabLoading by remember { mutableStateOf(false) }
    var grabItems by remember { mutableStateOf<List<GrabbedMedia>>(emptyList()) }
    var grabSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var grabSniffEpoch by remember { mutableStateOf(0) }
    // Why a tab has no page to show, by tab id.
    val pageErrors = remember { mutableStateMapOf<String, PageError>() }
    var scrolledAway by remember { mutableStateOf(false) }
    val barHeight = remember { mutableIntStateOf(0) }
    val uploads = remember { FileUploadRequests() }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result -> uploads.deliver(result.resultCode, result.data) }
    val chooseFiles = { callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams ->
        uploads.start(callback) { filePicker.launch(fileChooserIntent(params)) }
        true
    }
    val grabBadgeCount = remember(uiState.activeTabId, grabSniffEpoch) {
        MediaGrabber.sniffedCount(uiState.activeTabId)
    }

    fun runMediaGrab() {
        val wv = webView
        if (wv == null || BrowserViewModel.isNewTabPage(uiState.addressBar)) {
            viewModel.showStatusToast("Open a page first")
            return
        }
        grabLoading = true
        grabSheetVisible = true
        grabItems = emptyList()
        grabSelected = emptySet()
        val sniffed = MediaGrabber.sniffedFor(uiState.activeTabId)
        MediaGrabber.scan(wv) { found ->
            val merged = MediaGrabber.merge(found, sniffed)
            grabItems = merged
            // Prefer original/raw; leave HLS/thumbnails unchecked when better copies exist.
            grabSelected = merged.map { it.id }.toSet()
            grabLoading = false
            grabSniffEpoch++
            if (merged.isEmpty()) {
                viewModel.showStatusToast("Nothing to download on this page")
            }
        }
    }

    fun clearVideoFullscreenUi() {
        val view = videoFullscreenView
        videoFullscreenView = null
        videoFullscreenCallback = null
        (view?.parent as? ViewGroup)?.removeView(view)
    }

    fun exitVideoFullscreen() {
        val callback = videoFullscreenCallback
        clearVideoFullscreenUi()
        callback?.onCustomViewHidden()
    }

    fun enterVideoFullscreen(view: View, callback: WebChromeClient.CustomViewCallback?) {
        if (videoFullscreenView != null) exitVideoFullscreen()
        videoFullscreenView = view
        videoFullscreenCallback = callback
    }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional; downloads still work without shade alerts */ }

    fun ensureDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun syncNavigation(wv: WebView) {
        viewModel.onNavigationStateChanged(wv.canGoBack(), wv.canGoForward())
    }

    // Pause every retained tab WebView only while Browser itself is off-screen.
    // Tab switches must NOT onPause — that is what made sites reload like a fresh load.
    LaunchedEffect(isActive) {
        if (isActive) {
            tabWebViews[uiState.activeTabId]?.onResume()
        } else {
            tabWebViews.values.forEach { it.onPause() }
        }
    }

    // Point chrome actions at the active tab's WebView after a switch (no reload).
    LaunchedEffect(uiState.activeTabId) {
        val wv = tabWebViews[uiState.activeTabId]
        webView = wv
        wv?.let {
            if (isActive) it.onResume()
            syncNavigation(it)
            // The line must show this tab's load, not the one that was on screen before.
            viewModel.onProgressChanged(it.progress)
        }
    }

    // A new page or tab starts with its address in view.
    LaunchedEffect(uiState.activeTabId) { scrolledAway = false }
    LaunchedEffect(uiState.isLoading) { if (uiState.isLoading) scrolledAway = false }

    LaunchedEffect(uiState.closedTabs) {
        val closed = uiState.closedTabs ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = if (closed.tabs.size == 1) "Tab closed" else "${closed.tabs.size} tabs closed",
            actionLabel = "Undo",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoCloseTabs()
        else viewModel.forgetClosedTabs(closed)
    }

    fun reloadPage() {
        val wv = webView ?: return
        val failed = pageErrors.remove(uiState.activeTabId)
        // After a crash the new WebView is empty, so there is nothing to reload yet.
        if (failed != null && wv.url != failed.url) wv.loadUrl(failed.url) else wv.reload()
    }

    LaunchedEffect(uiState.blockedPopup) {
        val url = uiState.blockedPopup ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "Popup blocked: ${BrowserViewModel.hostOf(url)}",
            actionLabel = "Open",
            duration = SnackbarDuration.Short,
        )
        viewModel.clearBlockedPopup(url)
        if (result == SnackbarResult.ActionPerformed) viewModel.newTabWithUrl(url)
    }

    // Read the filter lists before the first page needs them.
    LaunchedEffect(uiState.adBlockEnabled) {
        if (uiState.adBlockEnabled) FilterLists.refresh(context)
    }

    /** Whether a window a page asked for may open; tells the user when it may not. */
    fun allowPopup(url: String, parentUrl: String, tappedLink: String?): Boolean {
        val parentHost = BrowserViewModel.hostOf(parentUrl)
        if (!AdBlocker.isActive(uiState.adBlockEnabled, parentHost, uiState.adBlockExceptions)) return true
        val verdict = AdBlocker.popup(url, parentHost, tappedLink)
        if (verdict == AdBlocker.Popup.ASK) viewModel.onPopupBlocked(url)
        return verdict == AdBlocker.Popup.OPEN
    }

    LaunchedEffect(uiState.statusToast) {
        val message = uiState.statusToast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        viewModel.clearStatusToast()
    }

    // Capture page previews when the tab switcher opens.
    LaunchedEffect(uiState.showTabSwitcher) {
        if (!uiState.showTabSwitcher) return@LaunchedEffect
        val dir = File(context.cacheDir, "tab_previews")
        val open = uiState.tabs + uiState.closedTabs?.tabs.orEmpty().map { it.value }
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            // Pictures left by tabs of an earlier run.
            dir.listFiles()?.filter { file -> open.none { file.name.startsWith(it.id) } }?.forEach { it.delete() }
        }
        // Only the page on screen can have changed; the others are drawn once.
        val stale = uiState.tabs.filter { it.id == uiState.activeTabId || it.previewPath == null }
        for (tab in stale) {
            if (BrowserViewModel.isNewTabPage(tab.url) || tab.id in pageErrors) continue
            val wv = tabWebViews[tab.id] ?: continue
            // A new name each time, or the image cache would keep showing the old picture.
            val path = captureTabPreview(wv, File(dir, "${tab.id}-${System.currentTimeMillis()}.jpg"))
            if (path != null) viewModel.setTabPreview(tab.id, path)
        }
    }

    // Downloads → Properties link: open page or download URL in a new browser tab.
    LaunchedEffect(pendingOpenUrl) {
        val url = pendingOpenUrl?.trim()?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        onPendingOpenUrlConsumed()
        if (url.startsWith("magnet:", ignoreCase = true)) {
            viewModel.showStatusToast("Torrent / magnet links are not supported")
        } else {
            viewModel.newTabWithUrl(url)
        }
    }

    fun applyDesktopMode(wv: WebView, desktopSite: Boolean = uiState.desktopSite) {
        val defaultUa = WebSettings.getDefaultUserAgent(wv.context)
        wv.settings.apply {
            userAgentString = BrowserViewModel.userAgentFor(defaultUa, desktopSite)
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            textZoom = 100
            // NORMAL avoids mobile text-autosizing quirks that leave desktop layouts half-stuck.
            layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
        }
        // Hint a desktop-width layout; 0 restores WebView default for mobile.
        wv.setInitialScale(if (desktopSite) 100 else 0)
        applyDesktopUserAgentMetadata(wv.settings, defaultUa, desktopSite)
    }

    // HTML5 video fullscreen must win over every other browser back target.
    BackHandler(enabled = videoFullscreenView != null) {
        exitVideoFullscreen()
    }

    DisposableEffect(videoFullscreenView) {
        val activity = context.findActivity()
        if (videoFullscreenView == null || activity == null) {
            return@DisposableEffect onDispose { }
        }
        val previousOrientation = activity.requestedOrientation
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = previousOrientation
        }
    }

    BackHandler(enabled = uiState.showTabSwitcher) {
        viewModel.closeTabSwitcher()
    }
    BackHandler(enabled = uiState.showBookmarks) {
        viewModel.setShowBookmarks(false)
    }
    BackHandler(enabled = uiState.showHistory) {
        viewModel.setShowHistory(false)
    }
    BackHandler(enabled = uiState.showSavedPages) {
        viewModel.setShowSavedPages(false)
    }
    BackHandler(enabled = uiState.showPopupSitesManager) {
        viewModel.setShowPopupSitesManager(false)
    }
    BackHandler(enabled = videoFullscreenView == null && uiState.popupSession != null) {
        val pwv = popupWebView
        if (pwv?.canGoBack() == true) {
            pwv.goBack()
            pwv.post {
                viewModel.updatePopupSession(
                    url = pwv.url,
                    title = pwv.title,
                    canGoBack = pwv.canGoBack(),
                    canGoForward = pwv.canGoForward(),
                )
            }
        } else {
            popupWebView?.stopLoading()
            (popupWebView?.parent as? ViewGroup)?.removeView(popupWebView)
            popupWebView?.destroy()
            popupWebView = null
            viewModel.closePopupSession()
        }
    }
    BackHandler(enabled = uiState.showClearDataDialog) {
        viewModel.setShowClearDataDialog(false)
    }
    BackHandler(enabled = uiState.showFindInPage) {
        viewModel.setFindInPage(false)
    }
    BackHandler(enabled = uiState.pendingDownload != null) {
        viewModel.dismissPendingDownload()
    }
    // Phone back → WebView history (must win over leaving the Browser tab).
    BackHandler(
        enabled = videoFullscreenView == null &&
            uiState.canGoBack &&
            !uiState.showTabSwitcher &&
            !uiState.showBookmarks &&
            !uiState.showSavedPages &&
            !uiState.showHistory &&
            !uiState.showPopupSitesManager &&
            uiState.popupSession == null &&
            !uiState.showClearDataDialog &&
            !uiState.showFindInPage &&
            uiState.pendingDownload == null,
    ) {
        viewModel.exitReaderMode()
        webView?.goBack()
        webView?.let { wv -> wv.post { syncNavigation(wv) } }
    }

    LaunchedEffect(uiState.readerMode) {
        val wv = webView ?: return@LaunchedEffect
        if (uiState.readerMode) {
            wv.evaluateJavascript(READER_MODE_JS, null)
        }
    }

    // Only a muted tab needs this: writing "not muted" to every page made silent autoplay loud.
    val activeMuted = viewModel.isActiveTabMuted()
    LaunchedEffect(webView, activeMuted, uiState.addressBar, uiState.isLoading) {
        if (activeMuted) webView?.let { setPageMuted(it, true) }
    }

    LaunchedEffect(uiState.downloadQueuedMessage) {
        val message = uiState.downloadQueuedMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = "Downloads",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) onOpenDownloads()
        viewModel.clearDownloadQueuedMessage()
    }

    // Only consume pending once WebView exists — otherwise the URL was dropped forever.
    // Never reload a tab that is already showing the target URL (tab switches clear pending).
    LaunchedEffect(uiState.pendingLoadUrl, uiState.activeTabId, webView) {
        if (uiState.pendingLoadUrl == null) return@LaunchedEffect
        val wv = webView ?: return@LaunchedEffect
        val url = viewModel.consumePendingLoad() ?: return@LaunchedEffect
        val target = BrowserViewModel.normalizeUrl(url)
        val current = wv.url
        if (!current.isNullOrBlank() && urlsMatch(current, target)) {
            if (uiState.activeTabId in pageErrors) reloadPage()
            wv.post { syncNavigation(wv) }
            return@LaunchedEffect
        }
        if (BrowserViewModel.isNewTabPage(target) &&
            (current.isNullOrBlank() || BrowserViewModel.isNewTabPage(current))
        ) {
            wv.post { syncNavigation(wv) }
            return@LaunchedEffect
        }
        viewModel.exitReaderMode()
        applyDesktopMode(wv)
        pageErrors.remove(uiState.activeTabId)
        wv.loadUrl(target)
        wv.post { syncNavigation(wv) }
    }

    val showNtp = BrowserViewModel.isNewTabPage(uiState.addressBar)
    val displayHost = remember(uiState.addressBar, showNtp) {
        if (showNtp) "" else chromeDisplayUrl(uiState.addressBar)
    }
    val isSecure = uiState.addressBar.startsWith("https://", ignoreCase = true)
    val tabCount = uiState.tabs.size.coerceAtMost(99)
    val pageError = pageErrors[uiState.activeTabId].takeIf { !showNtp }
    val toolbarHidden = scrolledAway && !showNtp && pageError == null && !uiState.showFindInPage && !menuExpanded
    // 1 = in view, 0 = gone. The page is resized once; the slide itself only moves layers.
    val barShown by animateFloatAsState(
        targetValue = if (toolbarHidden) 0f else 1f,
        animationSpec = motionSpec(Motion.Standard),
        label = "browserToolbar",
    )

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(Modifier.fillMaxWidth()) {
            // Stays put, and on top of the bar while that slides away beneath it.
            Box(Modifier.zIndex(1f).fillMaxWidth().background(ChromeBar).statusBarsPadding())
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val bar = measurable.measure(constraints)
                        barHeight.intValue = bar.height
                        layout(bar.width, if (toolbarHidden) 0 else bar.height) {
                            if (!toolbarHidden || barShown > 0f) {
                                bar.placeWithLayer(0, 0) { translationY = (barShown - 1f) * bar.height }
                            }
                        }
                    }
                    .background(ChromeBar),
            ) {
                // Chrome top chrome: Home | omnibox | tab count | ⋮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { viewModel.goHome() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Home,
                            contentDescription = "Home",
                            tint = TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(SoftShape)
                            .background(SurfaceElevated)
                            .pointerInput(uiState.addressBar) {
                                detectTapGestures(
                                    onTap = { addressFocused = true },
                                    onLongPress = {
                                        val url = uiState.addressBar.trim()
                                        if (url.isBlank() || BrowserViewModel.isNewTabPage(url)) {
                                            return@detectTapGestures
                                        }
                                        val cm = context.getSystemService(
                                            Context.CLIPBOARD_SERVICE,
                                        ) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("url", url))
                                        Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!showNtp) {
                            Icon(
                                imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Outlined.Info,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (showNtp) "Search or type web address" else displayHost,
                            color = if (showNtp) TextMuted else TextPrimary,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(
                            onClick = { runMediaGrab() },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Download,
                                contentDescription = "Grab media",
                                tint = TextPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        if (grabBadgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 2.dp)
                                    .size(16.dp)
                                    .background(Color(0xFFE53935), SoftShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (grabBadgeCount > 99) "99" else grabBadgeCount.toString(),
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        lineHeight = 9.sp,
                                    ),
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(SoftShape)
                            .clickable(
                                onClickLabel = "Open tabs",
                                role = Role.Button,
                            ) { viewModel.openTabSwitcher() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(1.6.dp, TextPrimary, SoftShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tabCount.toString(),
                                color = TextPrimary,
                                textAlign = TextAlign.Center,
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    lineHeight = 12.sp,
                                    lineHeightStyle = LineHeightStyle(
                                        alignment = LineHeightStyle.Alignment.Center,
                                        trim = LineHeightStyle.Trim.Both,
                                    ),
                                ),
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More options", tint = TextPrimary)
                        }
                        ChromeOverflowMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            canGoBack = uiState.canGoBack,
                            canGoForward = uiState.canGoForward,
                            desktopSite = uiState.desktopSite,
                            adBlockEnabled = uiState.adBlockEnabled,
                            adBlockException = viewModel.currentHostHasAdBlockException(),
                            popupForSite = viewModel.currentHostUsesPopup(),
                            readerMode = uiState.readerMode,
                            muted = viewModel.isActiveTabMuted(),
                            searchEngineLabel = uiState.searchEngine.label,
                            onSearchEngine = {
                                menuExpanded = false
                                viewModel.setShowSearchEnginePicker(true)
                            },
                            onBack = {
                                menuExpanded = false
                                viewModel.exitReaderMode()
                                webView?.goBack()
                                webView?.post { webView?.let(::syncNavigation) }
                            },
                            onForward = {
                                menuExpanded = false
                                viewModel.exitReaderMode()
                                webView?.goForward()
                                webView?.post { webView?.let(::syncNavigation) }
                            },
                            hasPage = !showNtp,
                            bookmarked = viewModel.isCurrentBookmarked(),
                            loading = uiState.isLoading,
                            onBookmark = {
                                menuExpanded = false
                                viewModel.toggleBookmarkCurrent()
                            },
                            onReload = {
                                menuExpanded = false
                                if (uiState.isLoading) webView?.stopLoading() else reloadPage()
                            },
                            onNewTab = {
                                menuExpanded = false
                                viewModel.newTab()
                            },
                            onShare = {
                                menuExpanded = false
                                context.startActivitySafely(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, uiState.pageTitle)
                                            putExtra(Intent.EXTRA_TEXT, viewModel.currentPageUrl())
                                        },
                                        null,
                                    ),
                                )
                            },
                            onOpenExternal = {
                                menuExpanded = false
                                val page = viewModel.currentPageUrl()
                                if (page.isBlank() || BrowserViewModel.isNewTabPage(page)) return@ChromeOverflowMenu
                                context.startActivitySafely(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
                            },
                            onDesktopToggle = {
                                menuExpanded = false
                                val wv = webView ?: return@ChromeOverflowMenu
                                val next = !uiState.desktopSite
                                viewModel.setDesktopSite(next)
                                applyDesktopMode(wv, next)
                                val current = wv.url?.takeIf { it.isNotBlank() && !BrowserViewModel.isNewTabPage(it) }
                                wv.stopLoading()
                                if (current != null) wv.loadUrl(current) else wv.reload()
                            },
                            onAdBlockToggle = {
                                menuExpanded = false
                                viewModel.toggleAdBlock()
                                webView?.reload()
                            },
                            onAdBlockException = {
                                menuExpanded = false
                                viewModel.toggleAdBlockExceptionForCurrentHost()
                                webView?.reload()
                            },
                            onDownloads = {
                                menuExpanded = false
                                onOpenDownloads()
                            },
                            onFind = {
                                menuExpanded = false
                                viewModel.setFindInPage(true)
                            },
                            onBookmarks = {
                                menuExpanded = false
                                viewModel.setShowBookmarks(true)
                            },
                            onSavedPages = {
                                menuExpanded = false
                                viewModel.setShowSavedPages(true)
                            },
                            onSavePage = {
                                menuExpanded = false
                                val wv = webView ?: return@ChromeOverflowMenu
                                val pageUrl = viewModel.currentPageUrl()
                                if (pageUrl.isBlank() || BrowserViewModel.isNewTabPage(pageUrl)) return@ChromeOverflowMenu
                                val id = java.util.UUID.randomUUID().toString()
                                val dir = File(context.filesDir, "saved_pages").apply { mkdirs() }
                                val archiveFile = File(dir, "$id.mht")
                                val title = uiState.pageTitle.ifBlank {
                                    BrowserViewModel.hostLabel(pageUrl)
                                }
                                wv.saveWebArchive(
                                    archiveFile.absolutePath,
                                    false,
                                    ValueCallback { path ->
                                        val archivePath = path?.takeIf { it.isNotBlank() }
                                            ?: if (archiveFile.isFile) archiveFile.absolutePath else null
                                        viewModel.savePage(title, pageUrl, archivePath)
                                    },
                                )
                            },
                            onHistory = {
                                menuExpanded = false
                                viewModel.setShowHistory(true)
                            },
                            onPopupSites = {
                                menuExpanded = false
                                viewModel.setShowPopupSitesManager(true)
                            },
                            onPopupToggle = {
                                menuExpanded = false
                                viewModel.togglePopupForCurrentHost()
                            },
                            onReader = {
                                menuExpanded = false
                                val turningOff = uiState.readerMode
                                viewModel.toggleReaderMode()
                                val wv = webView ?: return@ChromeOverflowMenu
                                if (turningOff) wv.reload()
                                else wv.evaluateJavascript(READER_MODE_JS, null)
                            },
                            onMute = {
                                menuExpanded = false
                                webView?.let { setPageMuted(it, !activeMuted) }
                                viewModel.toggleMuteActiveTab()
                            },
                            onPrint = {
                                menuExpanded = false
                                val wv = webView ?: return@ChromeOverflowMenu
                                val mgr = context.getSystemService(PrintManager::class.java) ?: return@ChromeOverflowMenu
                                val adapter = wv.createPrintDocumentAdapter("VGallery")
                                mgr.print("VGallery page", adapter, PrintAttributes.Builder().build())
                            },
                            onClearData = {
                                menuExpanded = false
                                viewModel.setShowClearDataDialog(true)
                            },
                        )
                    }
                }
                if (uiState.showFindInPage) {
                    FindInPageBar(
                        webView = webView,
                        query = uiState.findQuery,
                        onQueryChange = viewModel::setFindQuery,
                        onClose = { viewModel.setFindInPage(false) },
                    )
                }
                LoadProgressLine(viewModel.loadProgress, visible = uiState.isLoading && !showNtp)
            }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .graphicsLayer {
                    // Starts where the page was before the resize and slides with the bar.
                    val inset = if (toolbarHidden) 0 else barHeight.intValue
                    translationY = barShown * barHeight.intValue - inset
                },
        ) {
            // Recent tabs keep their WebView inside a single host, so switching between
            // them only toggles visibility.
            BrowserTabHost(
                modifier = Modifier.fillMaxSize(),
                tabs = uiState.tabs,
                activeTabId = uiState.activeTabId,
                browserActive = isActive,
                adBlockEnabled = uiState.adBlockEnabled,
                adBlockExceptions = uiState.adBlockExceptions,
                pullToRefreshEnabled = !showNtp && pageError == null,
                tabWebViews = tabWebViews,
                undoableTabIds = uiState.closedTabs?.tabs.orEmpty().map { it.value.id }.toSet(),
                onPageError = { tabId, error ->
                    if (error == null) pageErrors.remove(tabId) else pageErrors[tabId] = error
                },
                onDragEnd = { fingerDy, pageScrolledBy, longPage ->
                    scrolledAway = toolbarHiddenAfterDrag(
                        scrolledAway,
                        fingerDy,
                        pageScrolledBy,
                        longPage,
                        threshold = barHeight.intValue / 2f,
                    )
                },
                onActiveWebView = { wv ->
                    webView = wv
                    if (wv != null) syncNavigation(wv)
                },
                onPageFinished = { tabId, wv, url ->
                    viewModel.onTabNavigated(tabId, url, wv.title)
                    if (tabId == uiState.activeTabId) {
                        if (!BrowserViewModel.isNewTabPage(url) && tabId !in pageErrors) {
                            viewModel.recordHistoryVisit(url, wv.title)
                        }
                        syncNavigation(wv)
                        viewModel.onLoadingChanged(false)
                        if (uiState.desktopSite && !BrowserViewModel.isNewTabPage(url)) {
                            wv.evaluateJavascript(BrowserViewModel.DESKTOP_MODE_JS, null)
                        }
                        if (uiState.readerMode) {
                            wv.evaluateJavascript(READER_MODE_JS, null)
                        }
                        grabSniffEpoch++
                    }
                },
                onHistoryChanged = { tabId, wv, url ->
                    viewModel.onTabNavigated(tabId, url, wv.title)
                    if (tabId == uiState.activeTabId) {
                        viewModel.exitReaderMode()
                        syncNavigation(wv)
                    }
                },
                onMediaSniffed = { tabId ->
                    if (tabId == uiState.activeTabId) {
                        grabSniffEpoch++
                    }
                },
                onProgress = { tabId, progress ->
                    if (tabId == uiState.activeTabId) viewModel.onProgressChanged(progress)
                },
                onTitle = { tabId, title ->
                    viewModel.onTabNavigated(tabId, tabWebViews[tabId]?.url, title)
                    if (tabId == uiState.activeTabId) viewModel.onTitleChanged(title)
                },
                onDownload = { tabId, url, userAgent, contentDisposition, mimeType, contentLength ->
                    val pageUrl = tabWebViews[tabId]?.url ?: viewModel.currentPageUrl()
                    val cookieMgr = CookieManager.getInstance()
                    val cookies = listOfNotNull(
                        cookieMgr.getCookie(url),
                        cookieMgr.getCookie(pageUrl),
                    ).flatMap { it.split(';') }
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString("; ")
                        .ifBlank { null }
                    viewModel.onDownloadRequestedWithCookies(
                        url = url,
                        suggestedFileName = null,
                        mimeType = mimeType,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        cookies = cookies,
                        referer = pageUrl,
                        contentLength = contentLength,
                    )
                },
                onLinkContextMenu = { menu -> linkContextMenu = menu },
                onCreateWindow = { parentUrl, resultMsg ->
                    val tapped = webView?.let(::tappedLink)
                    if (viewModel.shouldOpenInPopup(parentUrl)) {
                        pendingWindowMessage = resultMsg
                        popupOpener = parentUrl to tapped
                        viewModel.openPopupSession()
                        true
                    } else {
                        val child = WebView(context)
                        // This throwaway WebView exists only to carry the URL the popup asked
                        // for into a real tab; the tab owns a WebView of its own, so this one is
                        // torn down once it has, instead of leaking its renderer for the session.
                        // Its own post() would wait for a window it is never put in.
                        val main = Handler(Looper.getMainLooper())
                        var gone = false
                        fun discard() {
                            if (gone) return
                            gone = true
                            main.post {
                                runCatching {
                                    child.stopLoading()
                                    child.destroy()
                                }
                            }
                        }
                        child.settings.javaScriptEnabled = true
                        child.webViewClient = object : WebViewClient() {
                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                gone = true
                                discardDeadWebView(view)
                                return true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val u = request.url.toString()
                                // Some windows open empty and get their address a moment later.
                                if (gone || u.isBlank() || u == "about:blank") return true
                                if (allowPopup(u, parentUrl, tapped)) viewModel.newTabWithUrl(u)
                                discard()
                                return true
                            }
                        }
                        (resultMsg.obj as? WebView.WebViewTransport)?.webView = child
                        resultMsg.sendToTarget()
                        main.postDelayed(::discard, POPUP_ADDRESS_WAIT_MS)
                        true
                    }
                },
                onEnterFullscreen = ::enterVideoFullscreen,
                onExitFullscreen = ::clearVideoFullscreenUi,
                onFileChooser = chooseFiles,
                onPopupBlocked = viewModel::onPopupBlocked,
                onRendererCrash = { reloading ->
                    viewModel.showStatusToast(
                        if (reloading) "The page crashed and was reloaded"
                        else "This page keeps crashing",
                    )
                },
            )
            pageError?.let { PageErrorScreen(it, onRetry = ::reloadPage) }
            if (showNtp) {
                ChromeNewTabPage(
                    shortcuts = uiState.homeShortcuts,
                    engineLabel = uiState.searchEngine.label,
                    onOpenUrl = viewModel::openShortcut,
                    onAddShortcut = viewModel::addHomeShortcut,
                    onRemoveShortcut = viewModel::removeHomeShortcut,
                    onFocusOmnibox = {
                        addressFocused = true
                    },
                )
            }
        }
    }

        if (addressFocused) {
            OmniboxPanel(
                pageUrl = if (showNtp) "" else uiState.addressBar,
                pageTitle = uiState.pageTitle,
                history = uiState.history,
                shortcuts = uiState.homeShortcuts,
                onGo = { value ->
                    addressFocused = false
                    viewModel.onAddressBarChange(value)
                    viewModel.commitAddressAndLoad()
                },
                onDismiss = { addressFocused = false },
            )
        }

        if (uiState.showTabSwitcher) {
            TabSwitcher(
                tabs = uiState.tabs,
                activeTabId = uiState.activeTabId,
                onSelect = viewModel::selectTab,
                onClose = viewModel::closeTab,
                onNewTab = viewModel::newTab,
                onCloseAll = viewModel::closeAllTabs,
                onClearData = { viewModel.setShowClearDataDialog(true) },
                onDismiss = viewModel::closeTabSwitcher,
            )
        }

        if (uiState.showBookmarks) {
            BookmarksSheet(
                bookmarks = uiState.bookmarks,
                onOpen = viewModel::openBookmark,
                onRemove = viewModel::removeBookmark,
                onDismiss = { viewModel.setShowBookmarks(false) },
            )
        }

        if (uiState.showHistory) {
            HistorySheet(
                history = uiState.history,
                onOpen = viewModel::openHistoryEntry,
                onRemove = viewModel::removeHistoryEntry,
                onClearAll = viewModel::clearHistoryOnly,
                onDismiss = { viewModel.setShowHistory(false) },
            )
        }

        if (uiState.showSavedPages) {
            SavedPagesSheet(
                pages = uiState.savedPages,
                onOpen = viewModel::openSavedPage,
                onRemove = viewModel::removeSavedPage,
                onDismiss = { viewModel.setShowSavedPages(false) },
            )
        }

        if (uiState.showPopupSitesManager) {
            PopupSitesSheet(
                hosts = uiState.popupHosts.sorted(),
                onRemove = viewModel::removePopupHost,
                onDismiss = { viewModel.setShowPopupSitesManager(false) },
            )
        }

        uiState.popupSession?.let { session ->
            BrowserPopupOverlay(
                session = session,
                allowsPage = { url, first ->
                    val (parentUrl, tapped) = popupOpener
                    val parentHost = BrowserViewModel.hostOf(parentUrl)
                    val allowed = if (first) {
                        allowPopup(url, parentUrl, tapped)
                    } else {
                        !AdBlocker.isActive(uiState.adBlockEnabled, parentHost, uiState.adBlockExceptions) ||
                            !AdBlocker.isAdPage(url, parentHost)
                    }
                    // Nothing has loaded in it yet, so there is nothing to show.
                    if (first && !allowed) {
                        popupWebView = null
                        viewModel.closePopupSession()
                    }
                    allowed
                },
                interceptAd = { request ->
                    AdBlocker.intercept(
                        request,
                        uiState.adBlockEnabled,
                        BrowserViewModel.hostOf(popupOpener.first),
                        uiState.adBlockExceptions,
                    )
                },
                onWebViewReady = { wv ->
                    popupWebView = wv
                    pendingWindowMessage?.let { msg ->
                        (msg.obj as? WebView.WebViewTransport)?.webView = wv
                        msg.sendToTarget()
                        pendingWindowMessage = null
                    }
                },
                onNavigation = { wv ->
                    viewModel.updatePopupSession(
                        url = wv.url.orEmpty(),
                        title = wv.title.orEmpty(),
                        canGoBack = wv.canGoBack(),
                        canGoForward = wv.canGoForward(),
                    )
                },
                onDownload = { url, userAgent, contentDisposition, mimeType, contentLength ->
                    val pageUrl = popupWebView?.url
                        ?.takeIf { it.isNotBlank() && it != "about:blank" }
                        ?: session.url
                    val cookieMgr = CookieManager.getInstance()
                    val cookies = listOfNotNull(
                        cookieMgr.getCookie(url),
                        cookieMgr.getCookie(pageUrl),
                    ).flatMap { it.split(';') }
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString("; ")
                        .ifBlank { null }
                    viewModel.onDownloadRequestedWithCookies(
                        url = url,
                        suggestedFileName = null,
                        mimeType = mimeType,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        cookies = cookies,
                        referer = pageUrl,
                        contentLength = contentLength,
                    )
                },
                onLinkContextMenu = { menu ->
                    linkContextMenu = menu
                },
                onEnterFullscreen = ::enterVideoFullscreen,
                onExitFullscreen = ::clearVideoFullscreenUi,
                onFileChooser = chooseFiles,
                onRendererGone = {
                    popupWebView = null
                    viewModel.closePopupSession()
                    viewModel.showStatusToast("The popup crashed and was closed")
                },
                onOpenInNewTab = {
                    val url = popupWebView?.url
                        ?.takeIf { it.isNotBlank() && it != "about:blank" }
                        ?: session.url.takeIf { it.isNotBlank() && it != "about:blank" }
                    popupWebView?.stopLoading()
                    (popupWebView?.parent as? ViewGroup)?.removeView(popupWebView)
                    popupWebView?.destroy()
                    popupWebView = null
                    viewModel.closePopupSession()
                    if (!url.isNullOrBlank()) {
                        viewModel.newTabWithUrl(url)
                    }
                },
                onClose = {
                    popupWebView?.stopLoading()
                    (popupWebView?.parent as? ViewGroup)?.removeView(popupWebView)
                    popupWebView?.destroy()
                    popupWebView = null
                    viewModel.closePopupSession()
                },
                onBack = {
                    popupWebView?.goBack()
                    popupWebView?.post {
                        popupWebView?.let { wv ->
                            viewModel.updatePopupSession(
                                url = wv.url.orEmpty(),
                                title = wv.title.orEmpty(),
                                canGoBack = wv.canGoBack(),
                                canGoForward = wv.canGoForward(),
                            )
                        }
                    }
                },
                onForward = {
                    popupWebView?.goForward()
                    popupWebView?.post {
                        popupWebView?.let { wv ->
                            viewModel.updatePopupSession(
                                url = wv.url.orEmpty(),
                                title = wv.title.orEmpty(),
                                canGoBack = wv.canGoBack(),
                                canGoForward = wv.canGoForward(),
                            )
                        }
                    }
                },
            )
        }

        if (uiState.showClearDataDialog) {
            ClearBrowsingDataDialog(
                onDismiss = { viewModel.setShowClearDataDialog(false) },
                onClear = { history, cookies, cache ->
                    viewModel.clearBrowsingData(
                        clearHistory = history,
                        clearCookies = cookies,
                        clearCache = cache,
                        onClearCache = {
                            webView?.clearCache(true)
                            webView?.clearFormData()
                            webView?.clearHistory()
                        },
                    )
                    if (cache) webView?.reload()
                },
            )
        }

        if (uiState.showSearchEnginePicker) {
            AlertDialog(
                onDismissRequest = { viewModel.setShowSearchEnginePicker(false) },
                title = { Text("Search engine") },
                text = {
                    androidx.compose.foundation.layout.Column {
                        SearchEngine.entries.forEach { engine ->
                            androidx.compose.foundation.layout.Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.setSearchEngine(engine) }
                                    .padding(vertical = 4.dp),
                            ) {
                                androidx.compose.material3.RadioButton(
                                    selected = engine == uiState.searchEngine,
                                    onClick = { viewModel.setSearchEngine(engine) },
                                )
                                Text(engine.label)
                            }
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { viewModel.setShowSearchEnginePicker(false) },
                    ) { Text("Close") }
                },
            )
        }

        if (grabSheetVisible) {
            MediaGrabSheet(
                loading = grabLoading,
                items = grabItems,
                selectedIds = grabSelected,
                onToggle = { id ->
                    grabSelected = if (id in grabSelected) grabSelected - id else grabSelected + id
                },
                onSelectAll = {
                    grabSelected = if (grabSelected.size == grabItems.size) {
                        emptySet()
                    } else {
                        grabItems.map { it.id }.toSet()
                    }
                },
                onDismiss = {
                    grabSheetVisible = false
                    grabLoading = false
                },
                onDownload = {
                    val chosen = grabItems.filter { it.id in grabSelected }
                    if (chosen.isEmpty()) {
                        viewModel.showStatusToast("Select at least one file")
                    } else {
                        ensureDownloadNotifications()
                        val pageUrl = uiState.addressBar
                        val cookies = CookieManager.getInstance().getCookie(pageUrl)
                        viewModel.enqueueGrabbedMedia(
                            items = chosen,
                            userAgent = webView?.settings?.userAgentString,
                            cookies = cookies,
                            referer = pageUrl,
                        )
                        grabSheetVisible = false
                    }
                },
            )
        }

        linkContextMenu?.let { menu ->
            LinkMenuSheet(
                menu = menu,
                onDismiss = { linkContextMenu = null },
                onOpenInNewTab = {
                    // Keep popup open — only open the link in a background tab.
                    viewModel.newTabWithUrl(menu.url, switchToTab = uiState.popupSession == null)
                    linkContextMenu = null
                },
                onDownload = {
                    ensureDownloadNotifications()
                    val cookies = CookieManager.getInstance().getCookie(menu.url)
                        ?: CookieManager.getInstance().getCookie(menu.pageUrl)
                    viewModel.promptDownload(
                        url = menu.url,
                        suggestedFileName = null,
                        mimeType = if (menu.isImage) "image/*" else null,
                        userAgent = webView?.settings?.userAgentString,
                        contentDisposition = null,
                        cookies = cookies,
                        referer = menu.pageUrl,
                    )
                    linkContextMenu = null
                },
            )
        }

        uiState.pendingDownload?.let { pending ->
            var name by remember(pending.url) { mutableStateOf(pending.fileName) }
            AlertDialog(
                onDismissRequest = viewModel::dismissPendingDownload,
                title = { Text("Download file?") },
                text = {
                    Column {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            label = { Text("File name") },
                        )
                        Text(
                            text = buildString {
                                pending.mimeType?.let { append(it) }
                                if (pending.contentLength > 0L) {
                                    if (isNotEmpty()) append(" · ")
                                    append(formatDownloadSize(pending.contentLength))
                                }
                            }.ifBlank { pending.url },
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 8.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        ensureDownloadNotifications()
                        viewModel.confirmPendingDownload(name)
                    }) {
                        Text("Download", color = Violet500)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPendingDownload) {
                        Text("Cancel")
                    }
                },
            )
        }

        // Over the tab switcher too, where Undo is needed most.
        SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))

        videoFullscreenView?.let { fsView ->
            Dialog(
                onDismissRequest = { exitVideoFullscreen() },
                properties = DialogProperties(
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false,
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        }
                    },
                    update = { container ->
                        if (fsView.parent !== container) {
                            (fsView.parent as? ViewGroup)?.removeView(fsView)
                            container.removeAllViews()
                            container.addView(
                                fsView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                )
            }
        }
    }
}

@Composable
private fun SavedPagesSheet(
    pages: List<SavedPage>,
    onOpen: (SavedPage) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChromeBar)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onDismiss) { Text("Done", color = ChromeBlue) }
            Text("Saved pages", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.width(64.dp))
        }
        if (pages.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No saved pages yet", color = TextMuted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pages, key = { it.id }) { page ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SoftShape)
                            .background(OmniboxFill)
                            .clickable { onOpen(page) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(page.title, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(page.url, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (page.archivePath != null) {
                                Text("Offline copy saved", color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                        IconButton(onClick = { onRemove(page.id) }) {
                            Icon(Icons.Outlined.Close, "Remove", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupSitesSheet(
    hosts: List<String>,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChromeBar)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onDismiss) { Text("Done", color = ChromeBlue) }
            Text("Popup sites", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.width(64.dp))
        }
        if (hosts.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No popup sites yet", color = TextMuted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(hosts, key = { it }) { host ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SoftShape)
                            .background(OmniboxFill)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(host, color = TextPrimary, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onRemove(host) }) {
                            Icon(Icons.Outlined.Close, "Remove", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserPopupOverlay(
    session: BrowserPopupSession,
    /** Whether the popup may go to an address; `first` for the one it was opened with. */
    allowsPage: (url: String, first: Boolean) -> Boolean,
    interceptAd: (WebResourceRequest) -> android.webkit.WebResourceResponse?,
    onWebViewReady: (WebView) -> Unit,
    onNavigation: (WebView) -> Unit,
    onDownload: (
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) -> Unit,
    onLinkContextMenu: (LinkContextMenu) -> Unit = {},
    onEnterFullscreen: (View, WebChromeClient.CustomViewCallback?) -> Unit = { _, _ -> },
    onExitFullscreen: () -> Unit = {},
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onRendererGone: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .statusBarsPadding()
            .padding(horizontal = 6.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(SoftShape)
                .background(Black)
                .border(0.5.dp, OmniboxStroke, SoftShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChromeNavIcon(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    label = "Back",
                    enabled = session.canGoBack,
                    onClick = onBack,
                )
                ChromeNavIcon(
                    icon = Icons.AutoMirrored.Outlined.ArrowForward,
                    label = "Forward",
                    enabled = session.canGoForward,
                    onClick = onForward,
                )
                Text(
                    text = session.title.ifBlank { chromeDisplayUrl(session.url) },
                    color = TextPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                )
                IconButton(
                    onClick = onOpenInNewTab,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = "Open in new tab",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Close popup",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            javaScriptCanOpenWindowsAutomatically = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
                        configurePopupWindows(settings)
                        webViewClient = object : WebViewClient() {
                            private var opened = false

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                                interceptAd(request)

                            override fun onPageFinished(view: WebView, url: String?) {
                                onNavigation(view)
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                onNavigation(view)
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val u = request.url?.toString().orEmpty()
                                // blob:/data: downloads never hit DownloadListener — ignore navigate.
                                if (u.startsWith("blob:", ignoreCase = true) ||
                                    u.startsWith("data:", ignoreCase = true)
                                ) {
                                    return true
                                }
                                if (u.isNotBlank() && u != "about:blank") {
                                    val allowed = allowsPage(u, !opened)
                                    opened = true
                                    if (!allowed) return true
                                }
                                return openExternalLink(view, request)
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                onRendererGone()
                                return true
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                webView: WebView,
                                filePathCallback: ValueCallback<Array<Uri>>,
                                fileChooserParams: FileChooserParams,
                            ): Boolean = onFileChooser(filePathCallback, fileChooserParams)

                            override fun onShowCustomView(
                                view: View?,
                                callback: CustomViewCallback?,
                            ) {
                                if (view == null) {
                                    callback?.onCustomViewHidden()
                                    return
                                }
                                onEnterFullscreen(view, callback)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onShowCustomView(
                                view: View?,
                                requestedOrientation: Int,
                                callback: CustomViewCallback?,
                            ) {
                                onShowCustomView(view, callback)
                            }

                            override fun onHideCustomView() {
                                onExitFullscreen()
                            }

                            override fun getDefaultVideoPoster(): Bitmap =
                                Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
                        }
                        setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                            onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
                        }
                        setOnLongClickListener {
                            handleChromeLongClick(this, onLinkContextMenu)
                        }
                        onWebViewReady(this)
                    }
                },
                onRelease = { wv ->
                    wv.stopLoading()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.destroy()
                },
            )
        }
    }
}

@Composable
private fun BookmarksSheet(
    bookmarks: List<com.vgallery.app.data.download.BrowserBookmark>,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChromeBar)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onDismiss) { Text("Done", color = ChromeBlue) }
            Text("Bookmarks", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.width(64.dp))
        }
        if (bookmarks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No bookmarks yet", color = TextMuted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(bookmarks, key = { it.id }) { bookmark ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SoftShape)
                            .background(OmniboxFill)
                            .clickable { onOpen(bookmark.url) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(bookmark.title, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(bookmark.url, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onRemove(bookmark.id) }) {
                            Icon(Icons.Outlined.Close, "Remove", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySheet(
    history: List<com.vgallery.app.data.download.BrowserHistoryEntry>,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(history, query) {
        val q = query.trim()
        if (q.isEmpty()) history
        else history.filter {
            it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ChromeBar)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onDismiss) { Text("Done", color = ChromeBlue) }
            Text("History", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            TextButton(
                onClick = onClearAll,
                enabled = history.isNotEmpty(),
            ) {
                Text("Clear", color = if (history.isEmpty()) TextMuted else ChromeBlue)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(40.dp)
                .clip(SoftShape)
                .background(SurfaceElevated)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(ChromeBlue),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box {
                        if (query.isBlank()) {
                            Text("Search history", color = TextMuted, fontSize = 15.sp)
                        }
                        inner()
                    }
                },
            )
            if (query.isNotBlank()) {
                IconButton(
                    onClick = { query = "" },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(Icons.Outlined.Close, "Clear search", tint = TextMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        when {
            history.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No browsing history", color = TextMuted)
                }
            }
            filtered.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No matching history", color = TextMuted)
                }
            }
            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.id }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(SoftShape)
                                .background(OmniboxFill)
                                .clickable { onOpen(entry.url) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.History,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.url, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    formatHistoryTime(entry.visitedAt),
                                    color = TextMuted.copy(alpha = 0.8f),
                                    fontSize = 11.sp,
                                )
                            }
                            IconButton(onClick = { onRemove(entry.id) }) {
                                Icon(Icons.Outlined.Close, "Remove", tint = TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClearBrowsingDataDialog(
    onDismiss: () -> Unit,
    onClear: (history: Boolean, cookies: Boolean, cache: Boolean) -> Unit,
) {
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookies by remember { mutableStateOf(true) }
    var clearCache by remember { mutableStateOf(true) }
    val anySelected = clearHistory || clearCookies || clearCache

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear browsing data", color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Choose what to remove. Bookmarks and downloads are kept.",
                    color = TextMuted,
                    fontSize = 13.sp,
                )
                ClearDataCheckRow(
                    label = "Browsing history",
                    checked = clearHistory,
                    onCheckedChange = { clearHistory = it },
                )
                ClearDataCheckRow(
                    label = "Cookies and site data",
                    checked = clearCookies,
                    onCheckedChange = { clearCookies = it },
                )
                ClearDataCheckRow(
                    label = "Cached images and files",
                    checked = clearCache,
                    onCheckedChange = { clearCache = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onClear(clearHistory, clearCookies, clearCache) },
                enabled = anySelected,
            ) {
                Text("Clear data", color = if (anySelected) Violet500 else TextMuted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
    )
}

@Composable
private fun ClearDataCheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = Violet500,
                uncheckedColor = TextMuted,
            ),
        )
        Text(label, color = TextPrimary, fontSize = 14.sp)
    }
}

private fun formatHistoryTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val now = System.currentTimeMillis()
    val diff = (now - epochMs).coerceAtLeast(0L)
    val minute = 60_000L
    val hour = 60 * minute
    val day = 24 * hour
    return when {
        diff < minute -> "Just now"
        diff < hour -> "${diff / minute} min ago"
        diff < day -> "${diff / hour} hr ago"
        diff < 7 * day -> "${diff / day} day${if (diff / day == 1L) "" else "s"} ago"
        else -> {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = epochMs }
            "%02d/%02d/%d".format(
                cal.get(java.util.Calendar.DAY_OF_MONTH),
                cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.YEAR),
            )
        }
    }
}

private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "file", "javascript", null)

internal fun formatDownloadSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

@Composable
private fun TabSwitcher(
    tabs: List<BrowserTab>,
    activeTabId: String,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNewTab: () -> Unit,
    onCloseAll: () -> Unit,
    onClearData: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tabQuery by remember { mutableStateOf("") }
    var switcherMenu by remember { mutableStateOf(false) }
    val filtered = remember(tabs, tabQuery) {
        val q = tabQuery.trim()
        if (q.isEmpty()) tabs
        else tabs.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.url.contains(q, ignoreCase = true)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(SoftShape)
                    .background(ChromeBlue)
                    .clickable(role = Role.Button, onClick = onNewTab),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "New tab", tint = MaterialTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(SoftShape)
                    .clickable(onClickLabel = "Back to the page", role = Role.Button, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tabs.size.coerceAtMost(99).toString(),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .border(1.6.dp, TextPrimary, SoftShape)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { switcherMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More", tint = TextPrimary)
                }
                DropdownMenu(
                    expanded = switcherMenu,
                    onDismissRequest = { switcherMenu = false },
                    modifier = Modifier.background(SurfaceCard),
                ) {
                    DropdownMenuItem(
                        text = { Text("New tab", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Outlined.Add, null, tint = TextPrimary) },
                        onClick = {
                            switcherMenu = false
                            onNewTab()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Close all tabs", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Outlined.Close, null, tint = TextPrimary) },
                        onClick = {
                            switcherMenu = false
                            onCloseAll()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete browsing data", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = TextPrimary) },
                        onClick = {
                            switcherMenu = false
                            onClearData()
                        },
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(40.dp)
                .clip(SoftShape)
                .background(SurfaceElevated)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = tabQuery,
                onValueChange = { tabQuery = it },
                singleLine = true,
                textStyle = TextStyle(color = TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(ChromeBlue),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box {
                        if (tabQuery.isBlank()) {
                            Text("Search your tabs", color = TextMuted, fontSize = 15.sp)
                        }
                        inner()
                    }
                },
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            gridItems(filtered, key = { it.id }) { tab ->
                val selected = tab.id == activeTabId
                val isNtp = BrowserViewModel.isNewTabPage(tab.url)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SoftShape)
                        .background(SurfaceCard)
                        .border(
                            width = if (selected) 2.dp else Dp.Hairline,
                            color = if (selected) ChromeBlue else TextPrimary.copy(alpha = 0.08f),
                            shape = SoftShape,
                        )
                        .clickable { onSelect(tab.id) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(SoftShape)
                                .background(ChromeBlue.copy(alpha = 0.25f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (isNtp) {
                                    "N"
                                } else {
                                    BrowserViewModel.hostLabel(tab.url).take(1).uppercase().ifBlank { "•" }
                                },
                                color = ChromeBlue,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                isNtp -> "New tab"
                                tab.title.isNotBlank() -> tab.title
                                else -> BrowserViewModel.hostLabel(tab.url)
                            },
                            color = TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onClose(tab.id) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Close tab",
                                tint = TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(if (isNtp) Black else SurfaceVariant),
                    ) {
                        when {
                            !isNtp && tab.previewPath != null -> {
                                AsyncImage(
                                    model = File(tab.previewPath),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    alignment = Alignment.TopCenter,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            isNtp -> {
                                Icon(
                                    Icons.Outlined.Home,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.align(Alignment.Center).size(32.dp),
                                )
                            }
                            else -> {
                                Text(
                                    text = BrowserViewModel.hostLabel(tab.url)
                                        .take(1)
                                        .uppercase()
                                        .ifBlank { "•" },
                                    color = ChromeBlue,
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChromeNewTabPage(
    shortcuts: List<com.vgallery.app.data.download.BrowserHomeShortcut>,
    engineLabel: String,
    onOpenUrl: (String) -> Unit,
    onAddShortcut: (url: String, title: String?) -> Unit,
    onRemoveShortcut: (id: String) -> Unit,
    onFocusOmnibox: () -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var addUrl by remember { mutableStateOf("") }
    var addTitle by remember { mutableStateOf("") }
    var pendingRemove by remember {
        mutableStateOf<com.vgallery.app.data.download.BrowserHomeShortcut?>(null)
    }
    val canAdd = shortcuts.size < BrowserViewModel.MAX_HOME_SHORTCUTS

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add shortcut", color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = addUrl,
                        onValueChange = { addUrl = it },
                        singleLine = true,
                        label = { Text("Website URL") },
                        placeholder = { Text("https://example.com") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = addTitle,
                        onValueChange = { addTitle = it },
                        singleLine = true,
                        label = { Text("Name (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddShortcut(addUrl, addTitle.ifBlank { null })
                        showAddDialog = false
                        addUrl = ""
                        addTitle = ""
                    },
                    enabled = addUrl.isNotBlank(),
                ) { Text("Add", color = ChromeBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }
    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove shortcut?", color = TextPrimary) },
            text = {
                Text(
                    "Remove “${target.title.ifBlank { BrowserViewModel.hostLabel(target.url) }}” from Home?",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveShortcut(target.id)
                        pendingRemove = null
                    },
                ) { Text("Remove", color = Color(0xFFEA4335)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(64.dp))
        Text(
            text = engineLabel,
            color = TextPrimary,
            fontSize = 36.sp,
            maxLines = 1,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.5).sp,
        )
        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(SoftShape)
                .background(SurfaceElevated)
                .clickable(onClick = onFocusOmnibox)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            // One way in: the address screen, with its history and suggestions.
            Text("Search or type web address", color = TextMuted, fontSize = 16.sp, maxLines = 1)
        }
        Spacer(Modifier.height(32.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SoftShape)
                .background(SurfaceCard)
                .padding(vertical = 16.dp, horizontal = 8.dp),
        ) {
            val cells = buildList {
                addAll(shortcuts)
                if (canAdd) add(null) // null = Add new tile
            }
            cells.chunked(4).forEachIndexed { rowIndex, rowCells ->
                if (rowIndex > 0) Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    rowCells.forEach { shortcut ->
                        if (shortcut == null) {
                            NtpShortcut(
                                label = "Add new",
                                url = null,
                                onClick = {
                                    addUrl = ""
                                    addTitle = ""
                                    showAddDialog = true
                                },
                                isAdd = true,
                            )
                        } else {
                            NtpShortcut(
                                label = shortcut.title.ifBlank {
                                    BrowserViewModel.hostLabel(shortcut.url)
                                },
                                url = shortcut.url,
                                onClick = { onOpenUrl(shortcut.url) },
                                onLongClick = { pendingRemove = shortcut },
                            )
                        }
                    }
                    repeat((4 - rowCells.size).coerceAtLeast(0)) {
                        Spacer(Modifier.width(72.dp))
                    }
                }
            }
        }
        Text(
            text = "Long-press a shortcut to remove",
            color = TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
        )
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NtpShortcut(
    label: String,
    url: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    isAdd: Boolean = false,
) {
    val context = LocalContext.current
    val favicon = remember(url) {
        url?.let { BrowserViewModel.faviconUrl(it, 128) }
    }
    val letter = label.take(1).uppercase().ifBlank { "•" }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(72.dp)
            .then(
                if (onLongClick != null && !isAdd) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(SoftShape)
                .background(SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isAdd -> {
                    Icon(Icons.Outlined.Add, null, tint = TextPrimary, modifier = Modifier.size(24.dp))
                }
                favicon != null -> {
                    var failed by remember(favicon) { mutableStateOf(false) }
                    if (failed) {
                        Text(
                            text = letter,
                            color = ChromeBlue,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                        )
                    } else {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(favicon)
                                .crossfade(true)
                                .build(),
                            contentDescription = label,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(SoftShape),
                            onError = { failed = true },
                        )
                    }
                }
                else -> {
                    Text(
                        text = letter,
                        color = ChromeBlue,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ChromeNavIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(36.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) TextPrimary else TextMuted.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ChromeOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canGoBack: Boolean,
    canGoForward: Boolean,
    desktopSite: Boolean,
    adBlockEnabled: Boolean,
    adBlockException: Boolean,
    popupForSite: Boolean,
    readerMode: Boolean,
    muted: Boolean,
    searchEngineLabel: String,
    onSearchEngine: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    hasPage: Boolean,
    bookmarked: Boolean,
    loading: Boolean,
    onBookmark: () -> Unit,
    onReload: () -> Unit,
    onNewTab: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onDesktopToggle: () -> Unit,
    onAdBlockToggle: () -> Unit,
    onAdBlockException: () -> Unit,
    onDownloads: () -> Unit,
    onFind: () -> Unit,
    onBookmarks: () -> Unit,
    onSavedPages: () -> Unit,
    onSavePage: () -> Unit,
    onHistory: () -> Unit,
    onPopupSites: () -> Unit,
    onPopupToggle: () -> Unit,
    onReader: () -> Unit,
    onMute: () -> Unit,
    onPrint: () -> Unit,
    onClearData: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .background(SurfaceCard)
            .width(280.dp),
    ) {
        // What the open page needs most: Back · Forward · Bookmark · Share · Reload
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChromeMenuRoundIcon(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                label = "Back",
                enabled = canGoBack,
                onClick = onBack,
            )
            ChromeMenuRoundIcon(
                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                label = "Forward",
                enabled = canGoForward,
                onClick = onForward,
            )
            ChromeMenuRoundIcon(
                icon = if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                label = if (bookmarked) "Remove bookmark" else "Bookmark this page",
                enabled = hasPage,
                onClick = onBookmark,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Outlined.Share,
                label = "Share",
                enabled = hasPage,
                onClick = onShare,
            )
            ChromeMenuRoundIcon(
                icon = if (loading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                label = if (loading) "Stop loading" else "Reload",
                enabled = hasPage,
                onClick = onReload,
            )
        }
        HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("New tab", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Add, null, tint = TextPrimary) },
            onClick = onNewTab,
        )
        // No Incognito / AI Mode.
        HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("History", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.History, null, tint = TextPrimary) },
            onClick = onHistory,
        )
        DropdownMenuItem(
            text = { Text("Downloads", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Download, null, tint = TextPrimary) },
            onClick = onDownloads,
        )
        DropdownMenuItem(
            text = { Text("Bookmarks", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Star, null, tint = TextPrimary) },
            onClick = onBookmarks,
        )
        DropdownMenuItem(
            text = { Text("Saved pages", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Save, null, tint = TextPrimary) },
            onClick = onSavedPages,
        )
        // Only with a page open: none of these can do anything on the new tab page.
        if (hasPage) {
            HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
            DropdownMenuItem(
                text = { Text("Find in page", color = TextPrimary) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextPrimary) },
                onClick = onFind,
            )
            MenuToggle("Desktop site", Icons.Outlined.Computer, desktopSite, onDesktopToggle)
            MenuToggle("Reader mode", Icons.AutoMirrored.Outlined.Article, readerMode, onReader)
            MenuToggle(
                "Mute tab",
                if (muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                muted,
                onMute,
            )
            MenuToggle("Allow ads on this site", Icons.Outlined.Block, adBlockException, onAdBlockException)
            MenuToggle("Use popup on this site", Icons.Outlined.WebAsset, popupForSite, onPopupToggle)
            DropdownMenuItem(
                text = { Text("Save page", color = TextPrimary) },
                leadingIcon = { Icon(Icons.Outlined.Save, null, tint = TextPrimary) },
                onClick = onSavePage,
            )
            DropdownMenuItem(
                text = { Text("Print…", color = TextPrimary) },
                leadingIcon = { Icon(Icons.Outlined.Print, null, tint = TextPrimary) },
                onClick = onPrint,
            )
            DropdownMenuItem(
                text = { Text("Open in another app", color = TextPrimary) },
                leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null, tint = TextPrimary) },
                onClick = onOpenExternal,
            )
        }
        HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
        MenuToggle("Ad block", Icons.Outlined.Block, adBlockEnabled, onAdBlockToggle)
        DropdownMenuItem(
            text = { Text("Search engine: $searchEngineLabel", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextPrimary) },
            onClick = onSearchEngine,
        )
        DropdownMenuItem(
            text = { Text("Popup sites…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.WebAsset, null, tint = TextPrimary) },
            onClick = onPopupSites,
        )
        DropdownMenuItem(
            text = { Text("Delete browsing data", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = TextPrimary) },
            onClick = onClearData,
        )
    }
}

/** A menu row that is on or off, with the tick at its end. */
@Composable
private fun MenuToggle(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    on: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, color = TextPrimary) },
        leadingIcon = { Icon(icon, null, tint = TextPrimary) },
        trailingIcon = if (on) {
            { Icon(Icons.Outlined.Check, "On", tint = ChromeBlue) }
        } else {
            null
        },
        onClick = onClick,
    )
}

@Composable
private fun ChromeMenuRoundIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) TextPrimary else TextMuted.copy(alpha = 0.35f),
            modifier = Modifier.size(22.dp),
        )
    }
}

private fun chromeDisplayUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return runCatching {
        val uri = Uri.parse(if (trimmed.contains("://")) trimmed else "https://$trimmed")
        val host = uri.host?.removePrefix("www.") ?: return trimmed
        val path = uri.path.orEmpty()
        if (path.isEmpty() || path == "/") host else "$host$path"
    }.getOrDefault(trimmed)
}

private const val READER_MODE_JS = """
(function(){
  try {
    var article = document.querySelector('article') || document.querySelector('main') || document.body;
    var clone = article.cloneNode(true);
    clone.querySelectorAll('script,style,nav,aside,iframe,footer,header,form').forEach(function(n){n.remove();});
    document.body.innerHTML = '';
    document.body.style.cssText = 'margin:0;padding:24px;max-width:720px;margin-inline:auto;font:18px/1.6 Georgia,serif;background:#111;color:#eee;';
    document.body.appendChild(clone);
  } catch(e) {}
})();
"""

/**
 * Holds the recent tabs' WebViews in one Android host. Switching between them only flips
 * visibility, so nothing reloads; beyond [MAX_LIVE_TABS] the oldest is saved and let go.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserTabHost(
    modifier: Modifier = Modifier,
    tabs: List<BrowserTab>,
    activeTabId: String,
    browserActive: Boolean,
    adBlockEnabled: Boolean,
    adBlockExceptions: Set<String>,
    pullToRefreshEnabled: Boolean,
    tabWebViews: MutableMap<String, WebView>,
    /** Closed tabs that Undo can still bring back; their history is kept for that long. */
    undoableTabIds: Set<String>,
    onPageError: (tabId: String, PageError?) -> Unit,
    onDragEnd: (fingerDy: Float, pageScrolledBy: Int, longPage: Boolean) -> Unit,
    onActiveWebView: (WebView?) -> Unit,
    onPageFinished: (tabId: String, WebView, String?) -> Unit,
    onHistoryChanged: (tabId: String, WebView, String?) -> Unit,
    onProgress: (tabId: String, Int) -> Unit,
    onTitle: (tabId: String, String?) -> Unit,
    onDownload: (
        tabId: String,
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) -> Unit,
    onMediaSniffed: (tabId: String) -> Unit = {},
    onLinkContextMenu: (LinkContextMenu) -> Unit,
    onCreateWindow: (parentUrl: String, resultMsg: Message) -> Boolean,
    onEnterFullscreen: (View, WebChromeClient.CustomViewCallback?) -> Unit,
    onExitFullscreen: () -> Unit,
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onRendererCrash: (reloading: Boolean) -> Unit,
    onPopupBlocked: (url: String) -> Unit = {},
) {
    val onPopupBlockedState = rememberUpdatedState(onPopupBlocked)
    val crashGuard = remember { RendererCrashGuard() }
    // Tabs whose page must not be loaded again after it kept crashing.
    val crashedTabs = remember { mutableSetOf<String>() }
    // Back/forward history and scroll position of tabs whose WebView was let go.
    val savedStates = remember { mutableMapOf<String, Bundle>() }
    val lastUsed = remember { mutableMapOf<String, Long>() }
    val undoableState = rememberUpdatedState(undoableTabIds)
    val onPageErrorState = rememberUpdatedState(onPageError)
    val onDragEndState = rememberUpdatedState(onDragEnd)
    val onFileChooserState = rememberUpdatedState(onFileChooser)
    val onRendererCrashState = rememberUpdatedState(onRendererCrash)
    val adBlockEnabledState = rememberUpdatedAdBlock(adBlockEnabled)
    val exceptionsState = rememberUpdatedAdBlockSet(adBlockExceptions)
    val browserActiveState = rememberUpdatedAdBlock(browserActive)
    val pullEnabledState = rememberUpdatedAdBlock(pullToRefreshEnabled)
    val activeTabIdState = rememberUpdatedState(activeTabId)
    val tabsState = rememberUpdatedState(tabs)
    val enterFsState = rememberUpdatedState(onEnterFullscreen)
    val exitFsState = rememberUpdatedState(onExitFullscreen)
    val onPageFinishedState = rememberUpdatedState(onPageFinished)
    val onHistoryChangedState = rememberUpdatedState(onHistoryChanged)
    val onProgressState = rememberUpdatedState(onProgress)
    val onTitleState = rememberUpdatedState(onTitle)
    val onDownloadState = rememberUpdatedState(onDownload)
    val onMediaSniffedState = rememberUpdatedState(onMediaSniffed)
    val onLinkMenuState = rememberUpdatedState(onLinkContextMenu)
    val onCreateWindowState = rememberUpdatedState(onCreateWindow)
    val onActiveWebViewState = rememberUpdatedState(onActiveWebView)

    /** Frees a tab's page but keeps its history, so it can come back where it was. */
    fun release(tabId: String) {
        val wv = tabWebViews.remove(tabId) ?: return
        MediaGrabber.clearSniffed(tabId)
        lastUsed.remove(tabId)
        val state = Bundle()
        if (wv.saveState(state) != null) savedStates[tabId] = state
        wv.stopLoading()
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.destroy()
    }

    val spinnerColor = MaterialTheme.colorScheme.primary.toArgb()
    val spinnerBackground = SurfaceCard.toArgb()
    AndroidView(
        modifier = modifier.background(Black),
        factory = { ctx ->
            val host = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(android.graphics.Color.WHITE)
            }
            object : SwipeRefreshLayout(ctx) {
                private var moving = false

                override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                    moving = ev.actionMasked != MotionEvent.ACTION_DOWN
                    if (!moving) activePage()?.pulledPastTop = false
                    return super.onInterceptTouchEvent(ev)
                }

                private fun activePage() = tabWebViews[activeTabIdState.value] as? BrowserWebView

                // Being at the top is not enough: the drag may belong to a box inside the page.
                override fun canChildScrollUp(): Boolean {
                    val active = activePage() ?: return false
                    return active.canScrollVertically(-1) || (moving && !active.pulledPastTop)
                }
            }.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setColorSchemeColors(spinnerColor)
                setProgressBackgroundColorSchemeColor(spinnerBackground)
                setOnRefreshListener {
                    val active = tabWebViews[activeTabIdState.value]
                    if (active != null && browserActiveState.value) active.reload()
                    else isRefreshing = false
                }
                addView(
                    host,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                tag = host
            }
        },
        update = { refresh ->
            val host = refresh.tag as FrameLayout
            val currentTabs = tabsState.value
            val activeId = activeTabIdState.value
            val ids = currentTabs.map { it.id }.toSet()

            // Closed tabs, then the ones not opened for the longest time.
            tabWebViews.keys.filter { it !in ids }.toList().forEach(::release)
            savedStates.keys.retainAll(ids + undoableState.value)
            lastUsed[activeId] = SystemClock.elapsedRealtime()
            tabsToUnload(lastUsed, activeId).forEach(::release)

            currentTabs.forEach { tab ->
                val existing = tabWebViews[tab.id]
                // A tab loads when it is first opened, so 30 restored tabs are not 30 page loads.
                val wanted = tab.id == activeId || (tab.loadInBackground && tab.id !in savedStates)
                if (existing == null && !wanted) return@forEach
                val wv = existing ?: createTabWebView(
                    context = refresh.context,
                    tabId = tab.id,
                    desktopSiteState = derivedStateOf {
                        tabsState.value.any { it.id == tab.id && it.desktop }
                    },
                    onPageError = { onPageErrorState.value(tab.id, it) },
                    onDragEnd = { dy, scrolled, long -> onDragEndState.value(dy, scrolled, long) },
                    adBlockEnabledState = adBlockEnabledState,
                    exceptionsState = exceptionsState,
                    tabUrlProvider = { tabsState.value.firstOrNull { it.id == tab.id }?.url.orEmpty() },
                    onPageFinished = { view, url ->
                        refresh.isRefreshing = false
                        onPageFinishedState.value(tab.id, view, url)
                    },
                    onHistoryChanged = { view, url ->
                        onHistoryChangedState.value(tab.id, view, url)
                    },
                    onProgress = { progress ->
                        onProgressState.value(tab.id, progress)
                        if (progress >= 100) refresh.isRefreshing = false
                    },
                    onTitle = { title -> onTitleState.value(tab.id, title) },
                    onDownload = { url, ua, cd, mime, len ->
                        onDownloadState.value(tab.id, url, ua, cd, mime, len)
                    },
                    onMediaSniffed = { onMediaSniffedState.value(tab.id) },
                    onLinkContextMenu = { onLinkMenuState.value(it) },
                    onCreateWindow = { parent, msg -> onCreateWindowState.value(parent, msg) },
                    onPopupBlocked = { onPopupBlockedState.value(it) },
                    onEnterFullscreen = { v, cb -> enterFsState.value(v, cb) },
                    onExitFullscreen = { exitFsState.value() },
                    onFileChooser = { cb, params -> onFileChooserState.value(cb, params) },
                    onRendererGone = { dead ->
                        // Dropping it from the map makes this block run again and build a new one.
                        val reload = crashGuard.shouldReload(tab.id, SystemClock.elapsedRealtime())
                        if (!reload) {
                            crashedTabs += tab.id
                            onPageErrorState.value(
                                tab.id,
                                PageError.crashed(tabsState.value.firstOrNull { it.id == tab.id }?.url.orEmpty()),
                            )
                        }
                        lastUsed.remove(tab.id)
                        if (tabWebViews[tab.id] === dead) tabWebViews.remove(tab.id)
                        discardDeadWebView(dead)
                        onRendererCrashState.value(reload)
                    },
                ).also { created ->
                    tabWebViews[tab.id] = created
                    // First paint only — never reload when returning to this tab.
                    val target = BrowserViewModel.normalizeUrl(tab.url)
                    val keptCrashing = crashedTabs.remove(tab.id)
                    lastUsed.getOrPut(tab.id) { SystemClock.elapsedRealtime() }
                    val restored = savedStates.remove(tab.id)?.let { created.restoreState(it) } != null
                    if (!restored && !keptCrashing && !BrowserViewModel.isNewTabPage(target) &&
                        created.url.isNullOrBlank()
                    ) {
                        created.loadUrl(target)
                    }
                }

                if (wv.parent !== host) {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    host.addView(
                        wv,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
                // Recent off-screen tabs stay warm; being invisible already tells the page it is hidden.
                wv.visibility = if (tab.id == activeId) View.VISIBLE else View.INVISIBLE
            }

            val activeWv = tabWebViews[activeId]
            refresh.isEnabled = browserActiveState.value && pullEnabledState.value
            if (browserActiveState.value) {
                // Resume the visible tab; leave hidden tab WebViews running (Chrome-like).
                activeWv?.onResume()
            } else {
                tabWebViews.values.forEach { it.onPause() }
            }
            onActiveWebViewState.value(activeWv)
        },
        onRelease = { refresh ->
            val host = refresh.tag as? FrameLayout
            tabWebViews.values.toList().forEach { wv ->
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            }
            tabWebViews.clear()
            host?.removeAllViews()
            onActiveWebViewState.value(null)
        },
    )
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createTabWebView(
    context: Context,
    tabId: String,
    desktopSiteState: androidx.compose.runtime.State<Boolean>,
    adBlockEnabledState: androidx.compose.runtime.State<Boolean>,
    exceptionsState: androidx.compose.runtime.State<Set<String>>,
    tabUrlProvider: () -> String,
    onPageFinished: (WebView, String?) -> Unit,
    onHistoryChanged: (WebView, String?) -> Unit,
    onProgress: (Int) -> Unit,
    onTitle: (String?) -> Unit,
    onDownload: (
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) -> Unit,
    onMediaSniffed: () -> Unit = {},
    onLinkContextMenu: (LinkContextMenu) -> Unit,
    onCreateWindow: (parentUrl: String, resultMsg: Message) -> Boolean,
    onEnterFullscreen: (View, WebChromeClient.CustomViewCallback?) -> Unit,
    onExitFullscreen: () -> Unit,
    onRendererGone: (WebView) -> Unit = {},
    /** The page was not let go to this address, because it is an ad. */
    onPopupBlocked: (url: String) -> Unit = {},
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean =
        { _, _ -> false },
    /** Why the page did not open, or null once a new one is on its way. */
    onPageError: (PageError?) -> Unit = {},
    onDragEnd: (fingerDy: Float, pageScrolledBy: Int, longPage: Boolean) -> Unit = { _, _, _ -> },
): WebView {
    val desktopSite = desktopSiteState.value
    val mainHandler = Handler(Looper.getMainLooper())
    return BrowserWebView(context).apply {
        this.onDragEnd = onDragEnd
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(android.graphics.Color.WHITE)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
            layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            val defaultUa = WebSettings.getDefaultUserAgent(context)
            userAgentString = BrowserViewModel.userAgentFor(defaultUa, desktopSite)
            applyDesktopUserAgentMetadata(this, defaultUa, desktopSite)
        }
        setInitialScale(if (desktopSite) 100 else 0)

        val blocking = { host: String? ->
            AdBlocker.isActive(adBlockEnabledState.value, host, exceptionsState.value)
        }
        if (adBlockEnabledState.value) FilterLists.refresh(context)
        addJavascriptInterface(AdBridge { blocking(it) }, AdBridge.NAME)
        // Requests a site's service worker makes never reach the WebViewClient below.
        runCatching {
            ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest) = AdBlocker.intercept(
                    request,
                    adBlockEnabledState.value,
                    request.requestHeaders?.get("Referer")?.let(BrowserViewModel::hostOf),
                    exceptionsState.value,
                )
            })
        }
        val atDocumentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (atDocumentStart) {
            WebViewCompat.addDocumentStartJavaScript(this, AdScripts.PAGE, setOf("*"))
        }

        val tabUnder = TabUnderGuard()

        webViewClient = object : WebViewClient() {
            /** The site being opened; the WebView does not say which request a bad certificate is for. */
            @Volatile private var openingHost: String? = null
            private val now get() = android.os.SystemClock.uptimeMillis()

            private fun sniff(url: String?) {
                val before = MediaGrabber.sniffedCount(tabId)
                if (MediaGrabber.sniffNetwork(tabId, url) != null &&
                    MediaGrabber.sniffedCount(tabId) != before
                ) {
                    mainHandler.post { onMediaSniffed() }
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest,
            ): android.webkit.WebResourceResponse? {
                if (request.isForMainFrame) {
                    openingHost = request.url?.host
                    // Before the request can fail, so this never wipes its own error.
                    mainHandler.post { onPageError(null) }
                }
                sniff(request.url?.toString())
                return AdBlocker.intercept(
                    request,
                    adBlockEnabledState.value,
                    BrowserViewModel.hostOf(tabUrlProvider()),
                    exceptionsState.value,
                ) ?: super.shouldInterceptRequest(view, request)
            }

            override fun onLoadResource(view: WebView?, url: String?) {
                super.onLoadResource(view, url)
                sniff(url)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                onHistoryChanged(view, url)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                MediaGrabber.clearSniffed(tabId)
                mainHandler.post { onMediaSniffed() }
                // Also the daily chance to fetch newer filter lists.
                if (adBlockEnabledState.value) FilterLists.refresh(view.context)
                if (!atDocumentStart) view.evaluateJavascript(AdScripts.PAGE, null)
                if (desktopSiteState.value) {
                    view.evaluateJavascript(BrowserViewModel.DESKTOP_MODE_JS, null)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                onPageFinished(view, url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val u = request.url?.toString().orEmpty()
                val pageHost = BrowserViewModel.hostOf(view.url.orEmpty())
                // A site the user asked for may redirect within itself, whatever the lists say.
                val ownRedirect = request.isRedirect &&
                    openingHost?.let { FilterEngine.sameSite(request.url?.host.orEmpty(), it) } == true
                if (request.isForMainFrame && !ownRedirect && blocking(pageHost)) {
                    // An ad page is dropped, so the current page stays put.
                    val tapped = tappedLink(view)
                    if (AdBlocker.isAdPage(u, pageHost) ||
                        tabUnder.suspects(now) && AdBlocker.popup(u, pageHost, tapped) != AdBlocker.Popup.OPEN
                    ) {
                        onPopupBlocked(u)
                        return true
                    }
                }
                if (request.isForMainFrame) openingHost = request.url?.host
                // A site's link into its own app (TikTok does this unasked) is not a page: loading
                // it would replace the site with an "unknown URL scheme" error.
                val appOnly = request.url?.scheme?.lowercase() !in WEB_SCHEMES
                return u.startsWith("magnet:", ignoreCase = true) || openExternalLink(view, request) || appOnly
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onRendererGone(view)
                return true
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                onPageError(PageError.of(request.url?.toString().orEmpty(), error?.errorCode ?: ERROR_UNKNOWN))
            }

            /** Never opened anyway: a bad certificate is refused, and said so instead of a blank page. */
            override fun onReceivedSslError(
                view: WebView,
                handler: android.webkit.SslErrorHandler,
                error: android.net.http.SslError,
            ) {
                handler.cancel()
                if (Uri.parse(error.url).host == openingHost) onPageError(PageError.notPrivate(error.url))
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                onTitle(title)
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                // A window nobody tapped for is a popup ad.
                if (!isUserGesture && blocking(BrowserViewModel.hostOf(view.url.orEmpty()))) return false
                tabUnder.windowAsked(android.os.SystemClock.uptimeMillis())
                return onCreateWindow(view.url.orEmpty(), resultMsg)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean = onFileChooser(filePathCallback, fileChooserParams)

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                onEnterFullscreen(view, callback)
            }

            @Deprecated("Deprecated in Java")
            override fun onShowCustomView(
                view: View?,
                requestedOrientation: Int,
                callback: CustomViewCallback?,
            ) {
                onShowCustomView(view, callback)
            }

            override fun onHideCustomView() {
                onExitFullscreen()
            }

            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        }
        setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
        }
        setOnLongClickListener {
            handleChromeLongClick(this, onLinkContextMenu)
        }
        // Silence unused warning while keeping a stable tab identity for debugging.
        setTag(tabId)
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/**
 * Launching an intent the device may have no app for throws ActivityNotFoundException and
 * takes the app down with it; a browser with no share target is not a crash.
 */
internal fun Context.startActivitySafely(intent: Intent) {
    if (intent.resolveActivity(packageManager) == null) {
        Toast.makeText(this, "No app can open this", Toast.LENGTH_SHORT).show()
        return
    }
    if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(intent) }
        .onFailure { Toast.makeText(this, "No app can open this", Toast.LENGTH_SHORT).show() }
}

private fun urlsMatch(a: String, b: String): Boolean {
    val left = a.trim().trimEnd('/')
    val right = b.trim().trimEnd('/')
    return left.equals(right, ignoreCase = true)
}

/**
 * Client Hints (`sec-ch-ua-mobile`, platform) still advertise "mobile" even with a desktop UA
 * unless we override User-Agent metadata — that mismatch is a common cause of stuck desktop sites.
 */
private fun applyDesktopUserAgentMetadata(
    settings: WebSettings,
    mobileDefaultUa: String,
    desktopSite: Boolean,
) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
    val chromeVer = Regex("""Chrome/([\d.]+)""")
        .find(mobileDefaultUa)
        ?.groupValues
        ?.getOrNull(1)
        ?: "131.0.0.0"
    val major = chromeVer.substringBefore('.').ifBlank { "131" }
    val brandList = listOf(
        UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(chromeVer).build(),
        UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(major).setFullVersion(chromeVer).build(),
        UserAgentMetadata.BrandVersion.Builder().setBrand("Not-A.Brand").setMajorVersion("99").setFullVersion("99.0.0.0").build(),
    )
    val builder = UserAgentMetadata.Builder()
        .setBrandVersionList(brandList)
        .setFullVersion(chromeVer)
        .setPlatform(if (desktopSite) "Windows" else "Android")
        .setMobile(!desktopSite)
    if (desktopSite) {
        builder
            .setPlatformVersion("15.0.0")
            .setArchitecture("x86")
            .setBitness(64)
            .setModel("")
            .setWow64(false)
    } else {
        builder
            .setPlatformVersion("")
            .setArchitecture("")
            .setBitness(0)
            .setModel("")
    }
    runCatching { WebSettingsCompat.setUserAgentMetadata(settings, builder.build()) }
}

/**
 * Chrome-like long-press. A link or image gets our menu (Open in new tab / Copy / Download /
 * Share). Anything else returns false, so the WebView selects the text itself and shows the
 * system Copy / Paste / Select all / Share / Web search bar.
 */
private fun handleChromeLongClick(
    webView: WebView,
    onMenu: (LinkContextMenu) -> Unit,
): Boolean {
    val pageUrl = webView.url.orEmpty()
    val hit = webView.hitTestResult
    val isLinkHit = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.IMAGE_TYPE
    if (!isLinkHit) return false
    val msg = Handler(Looper.getMainLooper()).obtainMessage()
    webView.requestFocusNodeHref(msg)
    val data: Bundle = msg.data
    val href = data.getString("url")?.takeIf { it.isNotBlank() }
    val imageSrc = data.getString("src")?.takeIf { it.isNotBlank() }
    val linkText = data.getString("title")?.takeIf { it.isNotBlank() }
    val extra = hit.extra?.takeIf { it.isNotBlank() }

    val (url, isImage) = when (hit.type) {
        WebView.HitTestResult.SRC_ANCHOR_TYPE ->
            (href ?: extra) to false
        WebView.HitTestResult.IMAGE_TYPE ->
            (imageSrc ?: extra) to true
        WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
            val link = href ?: extra
            if (!link.isNullOrBlank()) {
                link to false
            } else {
                (imageSrc ?: extra) to true
            }
        }
        else -> null to false
    }
    if (url.isNullOrBlank()) return true
    if (url.startsWith("javascript:", ignoreCase = true)) return true
    val absolute = when {
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("blob:", ignoreCase = true) ||
            url.startsWith("data:", ignoreCase = true) -> url
        else -> runCatching { java.net.URI(pageUrl).resolve(url).toString() }.getOrNull() ?: return true
    }
    onMenu(
        LinkContextMenu(
            url = absolute,
            isImage = isImage,
            pageUrl = pageUrl,
            linkText = linkText,
        ),
    )
    return true
}

private const val PREVIEW_WIDTH = 360

/** How long a window that opens empty may take to say where it wants to go. */
private const val POPUP_ADDRESS_WAIT_MS = 5_000L

/**
 * JPEG snapshot of a tab for the switcher cards. Drawn small from the start (a WebView can only be
 * drawn on the main thread) and compressed off it.
 */
private suspend fun captureTabPreview(webView: WebView, dest: File): String? {
    if (webView.width <= 0 || webView.height <= 0) return null
    val scale = (PREVIEW_WIDTH / webView.width.toFloat()).coerceAtMost(1f)
    val bitmap = runCatching {
        Bitmap.createBitmap(
            (webView.width * scale).toInt().coerceAtLeast(1),
            (webView.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        ).also { small ->
            val canvas = Canvas(small)
            canvas.scale(scale, scale)
            // draw() starts at the scroll position; the visible part has to land at the origin.
            canvas.translate(-webView.scrollX.toFloat(), -webView.scrollY.toFloat())
            webView.draw(canvas)
        }
    }.getOrNull() ?: return null
    return withContext(Dispatchers.IO) {
        runCatching {
            dest.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 72, it) }
            dest.absolutePath
        }.getOrNull().also { bitmap.recycle() }
    }
}

/** Mutes the whole page, including media it adds later, where the WebView can. */
private fun setPageMuted(webView: WebView, muted: Boolean) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
        WebViewCompat.setAudioMuted(webView, muted)
    } else {
        webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.muted=$muted;});",
            null,
        )
    }
}

internal fun looksLikeUrl(input: String): Boolean {
    val t = input.trim()
    if (t.contains(' ') && !t.contains('.')) return false
    return t.startsWith("http://", true) ||
        t.startsWith("https://", true) ||
        t.startsWith("www.", true) ||
        (t.contains('.') && !t.contains(' ') && t.substringAfterLast('.').length in 2..6)
}

internal fun fetchGoogleSuggestions(query: String): List<String> {
    return runCatching {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val url = URL("https://suggestqueries.google.com/complete/search?client=firefox&q=$encoded")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            readTimeout = 4_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "VGallery-Android")
        }
        try {
            if (connection.responseCode !in 200..299) return emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            if (arr.length() < 2) return emptyList()
            val suggestions = arr.optJSONArray(1) ?: return emptyList()
            buildList {
                for (i in 0 until suggestions.length()) {
                    suggestions.optString(i)?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(emptyList())
}

@Composable
private fun MediaGrabSheet(
    loading: Boolean,
    items: List<GrabbedMedia>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (items.isEmpty() && !loading) "No files detected" else "File(s) detected!",
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Bit-exact download — no recompress / no quality loss",
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp),
            ) {
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = Violet500)
                        }
                    }
                    items.isEmpty() -> {
                        Text(
                            text = "This button downloads MEGA links.",
                            color = TextSecondary,
                            fontSize = 14.sp,
                        )
                    }
                    else -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onSelectAll),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = selectedIds.isNotEmpty() && selectedIds.size == items.size,
                                onCheckedChange = { onSelectAll() },
                                colors = CheckboxDefaults.colors(checkedColor = Violet500),
                            )
                            Text(
                                text = "Select all (${selectedIds.size}/${items.size})",
                                color = TextPrimary,
                                fontSize = 13.sp,
                            )
                        }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp),
                        ) {
                            items(items, key = { it.id }) { item ->
                                val checked = item.id in selectedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggle(item.id) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { onToggle(item.id) },
                                        colors = CheckboxDefaults.colors(checkedColor = Violet500),
                                    )
                                    Icon(
                                        imageVector = when (item.kind) {
                                            GrabbedMedia.Kind.VIDEO,
                                            GrabbedMedia.Kind.MEGA_FILE,
                                            GrabbedMedia.Kind.MEGA_FOLDER,
                                            -> Icons.Outlined.Download
                                            GrabbedMedia.Kind.AUDIO -> Icons.Outlined.VolumeUp
                                            GrabbedMedia.Kind.IMAGE -> Icons.Filled.Star
                                            else -> Icons.Outlined.Save
                                        },
                                        contentDescription = null,
                                        tint = TextSecondary,
                                        modifier = Modifier
                                            .padding(end = 8.dp)
                                            .size(22.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.url,
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.title,
                                            color = TextPrimary,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = buildString {
                                                append(MediaGrabber.kindLabel(item.kind))
                                                append(" · ")
                                                append(item.qualityLabel)
                                                if (item.bytesHint > 0L) {
                                                    append(" · ")
                                                    append(formatDownloadSize(item.bytesHint))
                                                }
                                            },
                                            color = if (item.qualityScore >= 90) {
                                                Color(0xFF81C784)
                                            } else if (item.qualityScore < 50) {
                                                Color(0xFFFFB74D)
                                            } else {
                                                TextSecondary
                                            },
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDownload,
                enabled = !loading && selectedIds.isNotEmpty(),
            ) {
                Text("Download", color = Violet500)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun rememberUpdatedAdBlock(enabled: Boolean): androidx.compose.runtime.State<Boolean> {
    return androidx.compose.runtime.rememberUpdatedState(enabled)
}

@Composable
private fun rememberUpdatedAdBlockSet(value: Set<String>): androidx.compose.runtime.State<Set<String>> {
    return androidx.compose.runtime.rememberUpdatedState(value)
}

@Composable
private fun rememberUpdatedAdBlockHost(value: String): androidx.compose.runtime.State<String> {
    return androidx.compose.runtime.rememberUpdatedState(value)
}
