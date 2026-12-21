package com.vgallery.app.ui.browser

import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.SurfaceCard
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.RectangleShape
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
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.compose.foundation.Image
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.input.ImeAction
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
import com.vgallery.app.data.download.GalleryAlbumCrawler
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

/** Chrome-style long-press target for links / images / selected text / paste / the current page. */
internal data class LinkContextMenu(
    val url: String = "",
    val isImage: Boolean = false,
    val pageUrl: String = "",
    val linkText: String? = null,
    val selectedText: String? = null,
    /** True when the long-press landed on an editable field and the clipboard has text. */
    val allowPaste: Boolean = false,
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
    var linkContextMenu by remember { mutableStateOf<LinkContextMenu?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var addressFocused by remember { mutableStateOf(false) }
    var googleSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var videoFullscreenView by remember { mutableStateOf<View?>(null) }
    var videoFullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var grabSheetVisible by remember { mutableStateOf(false) }
    var grabLoading by remember { mutableStateOf(false) }
    var grabItems by remember { mutableStateOf<List<GrabbedMedia>>(emptyList()) }
    var grabSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var grabSniffEpoch by remember { mutableStateOf(0) }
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
    val addressFocus = remember { FocusRequester() }

    fun runMediaGrab() {
        val wv = webView
        if (wv == null || BrowserViewModel.isNewTabPage(uiState.addressBar)) {
            viewModel.showStatusToast("Open a page first")
            return
        }
        // Multi-file gallery posts → album crawler (not DOM sniff of thumbs/ads).
        val pageUrl = uiState.addressBar.trim()
        if (GalleryAlbumCrawler.isGalleryAlbumUrl(pageUrl)) {
            grabSheetVisible = false
            grabLoading = false
            viewModel.enqueueGalleryAlbum(pageUrl)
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
            val originals = merged.filter { it.qualityScore >= 70 }
            grabSelected = (if (originals.isNotEmpty()) originals else merged).map { it.id }.toSet()
            grabLoading = false
            grabSniffEpoch++
            if (merged.isEmpty()) {
                viewModel.showStatusToast("No media found on this page")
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
        }
    }

    LaunchedEffect(uiState.statusToast) {
        val message = uiState.statusToast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
        viewModel.clearStatusToast()
    }

    // Capture page previews when the tab switcher opens.
    LaunchedEffect(uiState.showTabSwitcher) {
        if (!uiState.showTabSwitcher) return@LaunchedEffect
        val dir = File(context.cacheDir, "tab_previews").also { it.mkdirs() }
        tabWebViews.forEach { (tabId, wv) ->
            val path = captureTabPreview(wv, File(dir, "$tabId.jpg"))
            if (path != null) viewModel.setTabPreview(tabId, path)
        }
    }

    // Google suggest while typing in the omnibox.
    LaunchedEffect(uiState.addressBar, addressFocused) {
        val q = uiState.addressBar.trim()
        if (!addressFocused || q.length < 2 || BrowserViewModel.isNewTabPage(q) || looksLikeUrl(q)) {
            googleSuggestions = emptyList()
            return@LaunchedEffect
        }
        googleSuggestions = withContext(Dispatchers.IO) { fetchGoogleSuggestions(q) }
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
        webView?.clearMatches()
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

    LaunchedEffect(uiState.findQuery, uiState.showFindInPage) {
        val wv = webView ?: return@LaunchedEffect
        if (!uiState.showFindInPage) {
            wv.clearMatches()
            return@LaunchedEffect
        }
        if (uiState.findQuery.isNotBlank()) {
            wv.findAllAsync(uiState.findQuery)
        } else {
            wv.clearMatches()
        }
    }

    LaunchedEffect(uiState.readerMode) {
        val wv = webView ?: return@LaunchedEffect
        if (uiState.readerMode) {
            wv.evaluateJavascript(READER_MODE_JS, null)
        }
    }

    LaunchedEffect(uiState.tabs, uiState.activeTabId) {
        val muted = viewModel.isActiveTabMuted()
        webView?.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.muted=${muted};});",
            null,
        )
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
        wv.loadUrl(target)
        wv.post { syncNavigation(wv) }
    }

    fun goToAddress() {
        focusManager.clearFocus()
        viewModel.commitAddressAndLoad()
    }

    val showNtp = BrowserViewModel.isNewTabPage(uiState.addressBar)
    val displayHost = remember(uiState.addressBar, addressFocused, showNtp) {
        when {
            addressFocused -> if (BrowserViewModel.isNewTabPage(uiState.addressBar)) "" else uiState.addressBar
            showNtp -> ""
            else -> chromeDisplayUrl(uiState.addressBar)
        }
    }
    val isSecure = uiState.addressBar.startsWith("https://", ignoreCase = true)
    val tabCount = uiState.tabs.size.coerceAtMost(99)

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChromeBar)
                    .statusBarsPadding(),
            ) {
                // Chrome top chrome: Home | omnibox | tab count | ⋮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { viewModel.goHome() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Home,
                            contentDescription = "Home",
                            tint = TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RectangleShape)
                            .background(SurfaceElevated),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!showNtp && !addressFocused) {
                                Icon(
                                    imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = TextSecondary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            BasicTextField(
                                value = if (addressFocused) {
                                    if (BrowserViewModel.isNewTabPage(uiState.addressBar)) {
                                        ""
                                    } else {
                                        uiState.addressBar
                                    }
                                } else {
                                    displayHost
                                },
                                onValueChange = {
                                    if (!addressFocused) addressFocused = true
                                    viewModel.onAddressBarChange(it)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(addressFocus)
                                    .onFocusChanged { focus ->
                                        addressFocused = focus.isFocused
                                    },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Normal,
                                ),
                                cursorBrush = SolidColor(ChromeBlue),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { goToAddress() }),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (
                                            (addressFocused &&
                                                (uiState.addressBar.isBlank() ||
                                                    BrowserViewModel.isNewTabPage(uiState.addressBar))) ||
                                            (!addressFocused && showNtp)
                                        ) {
                                            Text(
                                                "Search Google or type URL",
                                                color = TextMuted,
                                                fontSize = 15.sp,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                        // Unfocused omnibox: double-tap copies full URL; single tap focuses.
                        if (!addressFocused) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(uiState.addressBar) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                val url = uiState.addressBar.trim()
                                                if (url.isBlank() ||
                                                    BrowserViewModel.isNewTabPage(url)
                                                ) {
                                                    return@detectTapGestures
                                                }
                                                val cm = context.getSystemService(
                                                    Context.CLIPBOARD_SERVICE,
                                                ) as ClipboardManager
                                                cm.setPrimaryClip(
                                                    ClipData.newPlainText("url", url),
                                                )
                                                Toast.makeText(
                                                    context,
                                                    "URL copied",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            },
                                            onTap = {
                                                addressFocused = true
                                                addressFocus.requestFocus()
                                            },
                                        )
                                    },
                            )
                        }
                    }
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(
                            onClick = { runMediaGrab() },
                            modifier = Modifier.size(40.dp),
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
                                    .background(Color(0xFFE53935), RectangleShape),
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
                            .size(40.dp)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                            ) { viewModel.openTabSwitcher() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(1.6.dp, TextPrimary, RectangleShape),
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
                            onBookmark = {
                                menuExpanded = false
                                viewModel.addBookmarkCurrent()
                            },
                            onQuickDownload = {
                                menuExpanded = false
                                onOpenDownloads()
                            },
                            onReload = {
                                menuExpanded = false
                                val wv = webView ?: return@ChromeOverflowMenu
                                if (uiState.isLoading) wv.stopLoading() else wv.reload()
                            },
                            onNewTab = {
                                menuExpanded = false
                                viewModel.newTab()
                            },
                            onShare = {
                                menuExpanded = false
                                context.startActivitySafely(
                                    Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, viewModel.currentPageUrl())
                                    },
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .clip(RectangleShape)
                            .background(SurfaceElevated)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
                        BasicTextField(
                            value = uiState.findQuery,
                            onValueChange = viewModel::setFindQuery,
                            singleLine = true,
                            textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
                            cursorBrush = SolidColor(ChromeBlue),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                            decorationBox = { inner ->
                                Box {
                                    if (uiState.findQuery.isBlank()) {
                                        Text("Find in page", color = TextMuted, fontSize = 14.sp)
                                    }
                                    inner()
                                }
                            },
                        )
                        IconButton(onClick = { webView?.findNext(false) }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Previous", tint = TextSecondary)
                        }
                        IconButton(onClick = { webView?.findNext(true) }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Next", tint = TextSecondary)
                        }
                        IconButton(onClick = {
                            viewModel.setFindInPage(false)
                            webView?.clearMatches()
                        }) {
                            Icon(Icons.Outlined.Close, "Close find", tint = TextSecondary)
                        }
                    }
                }
                if (uiState.isLoading && !showNtp) {
                    // WebView progress arrives in coarse steps; a short tween makes the
                    // hairline glide instead of ticking.
                    val animatedLoadProgress by animateFloatAsState(
                        targetValue = uiState.loadProgress / 100f,
                        animationSpec = motionSpec(Motion.Fast),
                        label = "browserLoadProgress",
                    )
                    LinearProgressIndicator(
                        progress = { animatedLoadProgress },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = ChromeBlue,
                        trackColor = Color.Transparent,
                    )
                } else {
                    Spacer(Modifier.height(2.dp))
                }
                OmniboxSuggestions(
                    visible = addressFocused,
                    query = if (BrowserViewModel.isNewTabPage(uiState.addressBar)) "" else uiState.addressBar,
                    history = uiState.history,
                    googleSuggestions = googleSuggestions,
                    onPick = { value ->
                        addressFocused = false
                        focusManager.clearFocus()
                        viewModel.onAddressBarChange(value)
                        viewModel.commitAddressAndLoad()
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // One retained WebView per tab inside a single host — tab switches only
            // toggle visibility (Chrome-style). Compose never destroys off-screen tabs.
            BrowserTabHost(
                modifier = Modifier.fillMaxSize(),
                tabs = uiState.tabs,
                activeTabId = uiState.activeTabId,
                browserActive = isActive,
                desktopSite = uiState.desktopSite,
                adBlockEnabled = uiState.adBlockEnabled,
                adBlockExceptions = uiState.adBlockExceptions,
                pullToRefreshEnabled = !showNtp,
                tabWebViews = tabWebViews,
                onActiveWebView = { wv ->
                    webView = wv
                    if (wv != null) syncNavigation(wv)
                },
                onPageFinished = { tabId, wv, url ->
                    viewModel.onTabNavigated(tabId, url, wv.title)
                    if (tabId == uiState.activeTabId) {
                        if (!BrowserViewModel.isNewTabPage(url)) {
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
                    if (viewModel.shouldOpenInPopup(parentUrl)) {
                        pendingWindowMessage = resultMsg
                        viewModel.openPopupSession()
                        true
                    } else {
                        val child = WebView(context)
                        child.settings.javaScriptEnabled = true
                        child.webViewClient = object : WebViewClient() {
                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail,
                            ): Boolean {
                                discardDeadWebView(view)
                                return true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val u = request.url.toString()
                                if (u.isNotBlank() && u != "about:blank") {
                                    viewModel.newTabWithUrl(u)
                                }
                                return true
                            }
                        }
                        (resultMsg.obj as? WebView.WebViewTransport)?.webView = child
                        resultMsg.sendToTarget()
                        // This throwaway WebView exists only to carry the URL the popup asked
                        // for into a real tab; the tab owns a WebView of its own now, so this
                        // one is torn down instead of leaking its renderer for the session.
                        child.post {
                            runCatching {
                                child.stopLoading()
                                child.loadUrl("about:blank")
                                child.destroy()
                            }
                        }
                        true
                    }
                },
                onEnterFullscreen = ::enterVideoFullscreen,
                onExitFullscreen = ::clearVideoFullscreenUi,
                onFileChooser = chooseFiles,
                onRendererCrash = { reloading ->
                    viewModel.showStatusToast(
                        if (reloading) "The page crashed and was reloaded"
                        else "This page keeps crashing",
                    )
                },
            )
            if (showNtp) {
                ChromeNewTabPage(
                    shortcuts = uiState.homeShortcuts,
                    onSearch = { query ->
                        viewModel.onAddressBarChange(query)
                        viewModel.commitAddressAndLoad()
                    },
                    onOpenUrl = viewModel::openShortcut,
                    onAddShortcut = viewModel::addHomeShortcut,
                    onRemoveShortcut = viewModel::removeHomeShortcut,
                    onFocusOmnibox = {
                        addressFocused = true
                        addressFocus.requestFocus()
                    },
                )
            }
        }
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
            AlertDialog(
                onDismissRequest = { linkContextMenu = null },
                title = {
                    Text(
                        text = menu.selectedText?.takeIf { it.isNotBlank() }
                            ?: menu.linkText?.takeIf { it.isNotBlank() }
                            ?: menu.url.takeIf { it.isNotBlank() }
                            ?: if (menu.allowPaste) "Paste" else "Page",
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 14.sp,
                    )
                },
                text = {
                    Column {
                        if (menu.allowPaste) {
                            TextButton(
                                onClick = {
                                    val target = popupWebView
                                        ?.takeIf { uiState.popupSession != null }
                                        ?: webView
                                    if (target != null) {
                                        pasteClipboardIntoFocusedField(target)
                                        Toast.makeText(context, "Pasted", Toast.LENGTH_SHORT).show()
                                    }
                                    linkContextMenu = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Paste", modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (!menu.selectedText.isNullOrBlank()) {
                            TextButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("text", menu.selectedText))
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                    linkContextMenu = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Copy", modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (menu.url.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    // Keep popup open — only open the link in a background tab.
                                    viewModel.newTabWithUrl(menu.url, switchToTab = uiState.popupSession == null)
                                    linkContextMenu = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Open in new tab", modifier = Modifier.fillMaxWidth())
                            }
                            TextButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("link", menu.url))
                                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                                    linkContextMenu = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (menu.isImage) "Copy image address" else "Copy link",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (!menu.isImage && !menu.linkText.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("text", menu.linkText))
                                        Toast.makeText(context, "Link text copied", Toast.LENGTH_SHORT).show()
                                        linkContextMenu = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Copy link text", modifier = Modifier.fillMaxWidth())
                                }
                            }
                            TextButton(
                                onClick = {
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
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (menu.isImage) "Download image" else "Download link",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            TextButton(
                                onClick = {
                                    context.startActivitySafely(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, menu.url)
                                        },
                                    )
                                    linkContextMenu = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Share link", modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { linkContextMenu = null }) {
                        Text("Cancel")
                    }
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
                            .clip(RectangleShape)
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
                            .clip(RectangleShape)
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
                .clip(RectangleShape)
                .background(Black)
                .border(0.5.dp, OmniboxStroke, RectangleShape),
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
                            .clip(RectangleShape)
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
                .clip(RectangleShape)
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
                                .clip(RectangleShape)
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

private fun formatDownloadSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

@Composable
private fun OmniboxSuggestions(
    visible: Boolean,
    query: String,
    history: List<com.vgallery.app.data.download.BrowserHistoryEntry>,
    googleSuggestions: List<String>,
    onPick: (String) -> Unit,
) {
    if (!visible) return
    val q = query.trim()
    if (q.isEmpty()) return
    val historyMatches = remember(history, q) {
        history.asSequence()
            .filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
            }
            .take(5)
            .toList()
    }
    val searchRows = remember(googleSuggestions, q) {
        googleSuggestions
            .filter { it.isNotBlank() && !it.equals(q, ignoreCase = true) }
            .take(5)
    }
    if (historyMatches.isEmpty() && searchRows.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceCard)
            .padding(vertical = 4.dp),
    ) {
        historyMatches.forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(entry.url) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(12.dp))
                Box(modifier = Modifier.weight(1f)) {
                    androidx.compose.foundation.layout.Column {
                    Text(
                        text = entry.title.ifBlank { BrowserViewModel.hostLabel(entry.url) },
                        color = TextPrimary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = entry.url,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    }
                }
            }
        }
        searchRows.forEach { suggestion ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(suggestion) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = suggestion,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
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
                    .size(40.dp)
                    .clip(RectangleShape)
                    .background(ChromeBlue)
                    .clickable(onClick = onNewTab),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "New tab", tint = MaterialTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(RectangleShape)
                    .background(SurfaceElevated)
                    .border(1.4.dp, TextPrimary, RectangleShape)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tabs.size.coerceAtMost(99).toString(),
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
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
                .clip(RectangleShape)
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
                        .clip(RectangleShape)
                        .background(SurfaceCard)
                        .border(
                            width = if (selected) 2.dp else Dp.Hairline,
                            color = if (selected) ChromeBlue else TextPrimary.copy(alpha = 0.08f),
                            shape = RectangleShape,
                        )
                        .clickable { onSelect(tab.id) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RectangleShape)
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
                            modifier = Modifier.size(28.dp),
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
                        val previewBitmap = remember(tab.previewPath) {
                            tab.previewPath
                                ?.takeIf { File(it).isFile }
                                ?.let { path ->
                                    runCatching {
                                        android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap()
                                    }.getOrNull()
                                }
                        }
                        when {
                            previewBitmap != null -> {
                                Image(
                                    bitmap = previewBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            isNtp -> {
                                Column(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("Google", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.height(10.dp))
                                    Box(
                                        modifier = Modifier
                                            .width(120.dp)
                                            .height(22.dp)
                                            .clip(RectangleShape)
                                            .background(SurfaceElevated),
                                    )
                                }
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
    onSearch: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onAddShortcut: (url: String, title: String?) -> Unit,
    onRemoveShortcut: (id: String) -> Unit,
    onFocusOmnibox: () -> Unit,
) {
    var ntpQuery by remember { mutableStateOf("") }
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
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        Text(
            text = "Google",
            color = TextPrimary,
            fontSize = 42.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.5).sp,
        )
        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RectangleShape)
                .background(SurfaceElevated)
                .clickable(onClick = onFocusOmnibox)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = TextMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = ntpQuery,
                onValueChange = { ntpQuery = it },
                singleLine = true,
                textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(ChromeBlue),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (ntpQuery.isNotBlank()) onSearch(ntpQuery)
                    },
                ),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box {
                        if (ntpQuery.isBlank()) {
                            Text("Search Google or type URL", color = TextMuted, fontSize = 16.sp)
                        }
                        inner()
                    }
                },
            )
        }
        Spacer(Modifier.weight(1f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RectangleShape)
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
                .clip(RectangleShape)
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
                                .clip(RectangleShape),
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
    onBookmark: () -> Unit,
    onQuickDownload: () -> Unit,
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
        // Chrome quick-action row: Back · Forward · Star · Download · Reload
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChromeMenuRoundIcon(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                enabled = canGoBack,
                onClick = onBack,
            )
            ChromeMenuRoundIcon(
                icon = Icons.AutoMirrored.Outlined.ArrowForward,
                enabled = canGoForward,
                onClick = onForward,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Outlined.BookmarkBorder,
                enabled = true,
                onClick = onBookmark,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Outlined.Download,
                enabled = true,
                onClick = onQuickDownload,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Outlined.Refresh,
                enabled = true,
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
            text = { Text("Delete browsing data", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = TextPrimary) },
            onClick = onClearData,
        )
        DropdownMenuItem(
            text = {
                Text(if (desktopSite) "Desktop site ✓" else "Desktop site", color = TextPrimary)
            },
            leadingIcon = {
                Icon(
                    if (desktopSite) Icons.Outlined.Computer else Icons.Outlined.Computer,
                    null,
                    tint = TextPrimary,
                )
            },
            onClick = onDesktopToggle,
        )
        HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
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
        HorizontalDivider(color = TextPrimary.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("Share…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Share, null, tint = TextPrimary) },
            onClick = onShare,
        )
        DropdownMenuItem(
            text = { Text("Find in page", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextPrimary) },
            onClick = onFind,
        )
        DropdownMenuItem(
            text = { Text("Print…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Print, null, tint = TextPrimary) },
            onClick = onPrint,
        )
        DropdownMenuItem(
            text = { Text("Save page", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Save, null, tint = TextPrimary) },
            onClick = onSavePage,
        )
        DropdownMenuItem(
            text = { Text(if (readerMode) "Reader mode ✓" else "Reader mode", color = TextPrimary) },
            onClick = onReader,
        )
        DropdownMenuItem(
            text = { Text("Search engine: $searchEngineLabel", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextPrimary) },
            onClick = onSearchEngine,
        )
        DropdownMenuItem(
            text = { Text(if (muted) "Unmute tab" else "Mute tab", color = TextPrimary) },
            leadingIcon = {
                Icon(if (muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp, null, tint = TextPrimary)
            },
            onClick = onMute,
        )
        DropdownMenuItem(
            text = {
                Text(if (adBlockEnabled) "Ad block ✓" else "Ad block", color = TextPrimary)
            },
            leadingIcon = { Icon(Icons.Outlined.Block, null, tint = TextPrimary) },
            onClick = onAdBlockToggle,
        )
        DropdownMenuItem(
            text = {
                Text(
                    if (adBlockException) "Allow ads on this site ✓" else "Allow ads on this site",
                    color = TextPrimary,
                )
            },
            onClick = onAdBlockException,
        )
        DropdownMenuItem(
            text = {
                Text(
                    if (popupForSite) "Use popup on this site ✓" else "Use popup on this site",
                    color = TextPrimary,
                )
            },
            leadingIcon = { Icon(Icons.Outlined.WebAsset, null, tint = TextPrimary) },
            onClick = onPopupToggle,
        )
        DropdownMenuItem(
            text = { Text("Popup sites…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null, tint = TextPrimary) },
            onClick = onPopupSites,
        )
        DropdownMenuItem(
            text = { Text("Open in Chrome", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, null, tint = TextPrimary) },
            onClick = onOpenExternal,
        )
    }
}

@Composable
private fun ChromeMenuRoundIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(44.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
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
 * Holds every tab's WebView in one Android host. Tab switches only flip visibility —
 * WebViews are never destroyed/recreated (so pages do not reload like Chrome).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserTabHost(
    modifier: Modifier = Modifier,
    tabs: List<BrowserTab>,
    activeTabId: String,
    browserActive: Boolean,
    desktopSite: Boolean,
    adBlockEnabled: Boolean,
    adBlockExceptions: Set<String>,
    pullToRefreshEnabled: Boolean,
    tabWebViews: MutableMap<String, WebView>,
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
) {
    val crashGuard = remember { RendererCrashGuard() }
    // Tabs whose page must not be loaded again after it kept crashing.
    val crashedTabs = remember { mutableSetOf<String>() }
    val onFileChooserState = rememberUpdatedState(onFileChooser)
    val onRendererCrashState = rememberUpdatedState(onRendererCrash)
    val adBlockEnabledState = rememberUpdatedAdBlock(adBlockEnabled)
    val exceptionsState = rememberUpdatedAdBlockSet(adBlockExceptions)
    val desktopSiteState = rememberUpdatedAdBlock(desktopSite)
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
                override fun canChildScrollUp(): Boolean {
                    val active = tabWebViews[activeTabIdState.value] ?: return false
                    return active.canScrollVertically(-1)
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

            // Destroy WebViews for closed tabs only.
            tabWebViews.keys.filter { it !in ids }.toList().forEach { closedId ->
                val doomed = tabWebViews.remove(closedId) ?: return@forEach
                MediaGrabber.clearSniffed(closedId)
                doomed.stopLoading()
                (doomed.parent as? ViewGroup)?.removeView(doomed)
                doomed.destroy()
            }

            currentTabs.forEach { tab ->
                val existing = tabWebViews[tab.id]
                val wv = existing ?: createTabWebView(
                    context = refresh.context,
                    tabId = tab.id,
                    desktopSiteState = desktopSiteState,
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
                    onEnterFullscreen = { v, cb -> enterFsState.value(v, cb) },
                    onExitFullscreen = { exitFsState.value() },
                    onFileChooser = { cb, params -> onFileChooserState.value(cb, params) },
                    onRendererGone = { dead ->
                        // Dropping it from the map makes this block run again and build a new one.
                        val reload = crashGuard.shouldReload(tab.id, SystemClock.elapsedRealtime())
                        if (!reload) crashedTabs += tab.id
                        if (tabWebViews[tab.id] === dead) tabWebViews.remove(tab.id)
                        discardDeadWebView(dead)
                        onRendererCrashState.value(reload)
                    },
                ).also { created ->
                    tabWebViews[tab.id] = created
                    // First paint only — never reload when returning to this tab.
                    val target = BrowserViewModel.normalizeUrl(tab.url)
                    val keptCrashing = crashedTabs.remove(tab.id)
                    if (!keptCrashing && !BrowserViewModel.isNewTabPage(target) &&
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
                // Keep off-screen tabs alive & warm — visibility only, no destroy/reload.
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
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean =
        { _, _ -> false },
): WebView {
    val desktopSite = desktopSiteState.value
    val mainHandler = Handler(Looper.getMainLooper())
    return WebView(context).apply {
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

        webViewClient = object : WebViewClient() {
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
                return u.startsWith("magnet:", ignoreCase = true) || openExternalLink(view, request)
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
                super.onReceivedError(view, request, error)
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
            ): Boolean = onCreateWindow(view.url.orEmpty(), resultMsg)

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
private fun Context.startActivitySafely(intent: Intent) {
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
 * Returns false so the system WebView ActionMode (Paste / Select / Cut) can run on text fields.
 * Otherwise shows our Chrome-style link / paste menu.
 */
private fun handleChromeLongClick(
    webView: WebView,
    onMenu: (LinkContextMenu) -> Unit,
): Boolean {
    if (webView.hitTestResult.type == WebView.HitTestResult.EDIT_TEXT_TYPE) {
        // Native paste/select for <input> / <textarea>.
        return false
    }
    showChromeLinkContextMenu(webView, onMenu)
    return true
}

/** Insert clipboard text at the caret of the focused page field. */
private fun pasteClipboardIntoFocusedField(webView: WebView) {
    val cm = webView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val text = cm.primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(webView.context)
        ?.toString()
        ?.takeIf { it.isNotEmpty() }
        ?: return
    val quoted = org.json.JSONObject.quote(text)
    webView.evaluateJavascript(
        """
        (function(t){
          try {
            var el = document.activeElement;
            if (!el) return false;
            var tag = (el.tagName || '').toLowerCase();
            var editable = tag === 'input' || tag === 'textarea' || !!el.isContentEditable;
            if (!editable) return false;
            if (typeof el.setRangeText === 'function') {
              el.setRangeText(t, el.selectionStart || 0, el.selectionEnd || 0, 'end');
            } else if (el.isContentEditable) {
              document.execCommand('insertText', false, t);
            } else {
              var start = el.selectionStart || 0, end = el.selectionEnd || 0, v = el.value || '';
              el.value = v.slice(0, start) + t + v.slice(end);
              try { el.selectionStart = el.selectionEnd = start + t.length; } catch (e) {}
            }
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
            return true;
          } catch (e) { return false; }
        })($quoted)
        """.trimIndent(),
        null,
    )
}

private fun clipboardHasText(context: Context): Boolean {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return false
    if (clip.itemCount <= 0) return false
    return !clip.getItemAt(0).coerceToText(context).isNullOrEmpty()
}

/**
 * Chrome-like long-press: resolve href/src via [WebView.requestFocusNodeHref], then surface
 * Open in new tab / Copy link / Paste / Download / Share. Plain text selection → Copy.
 */
private fun showChromeLinkContextMenu(
    webView: WebView,
    onMenu: (LinkContextMenu) -> Unit,
) {
    val pageUrl = webView.url.orEmpty()
    val hit = webView.hitTestResult
    val msg = Handler(Looper.getMainLooper()).obtainMessage()
    webView.requestFocusNodeHref(msg)
    val data: Bundle = msg.data
    val href = data.getString("url")?.takeIf { it.isNotBlank() }
    val imageSrc = data.getString("src")?.takeIf { it.isNotBlank() }
    val linkText = data.getString("title")?.takeIf { it.isNotBlank() }
    val extra = hit.extra?.takeIf { it.isNotBlank() }
    val canPaste = clipboardHasText(webView.context)

    val isLinkHit = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.IMAGE_TYPE

    if (!isLinkHit) {
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var el = document.activeElement;
                var tag = el ? (el.tagName || '').toLowerCase() : '';
                var editable = !!el && (tag === 'input' || tag === 'textarea' || !!el.isContentEditable);
                var selected = '';
                try { selected = window.getSelection().toString() || ''; } catch (e) {}
                return JSON.stringify({ editable: editable, selected: selected });
              } catch (e) { return '{"editable":false,"selected":""}'; }
            })()
            """.trimIndent(),
        ) { raw ->
            val json = raw
                ?.trim()
                ?.removeSurrounding("\"")
                ?.replace("\\\"", "\"")
                ?.replace("\\\\", "\\")
                ?.takeIf { it.isNotBlank() && it != "null" }
            val parsed = runCatching { org.json.JSONObject(json ?: "{}") }.getOrNull()
            val editable = parsed?.optBoolean("editable") == true
            val selected = parsed?.optString("selected").orEmpty().takeIf { it.isNotBlank() }
            when {
                editable && canPaste ->
                    onMenu(LinkContextMenu(pageUrl = pageUrl, allowPaste = true, selectedText = selected))
                !selected.isNullOrBlank() ->
                    onMenu(LinkContextMenu(pageUrl = pageUrl, selectedText = selected, allowPaste = false))
                else -> {
                    val current = pageUrl.takeIf { it.isNotBlank() && it != "about:blank" }
                        ?: return@evaluateJavascript
                    onMenu(LinkContextMenu(url = current, pageUrl = pageUrl))
                }
            }
        }
        return
    }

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
    if (url.isNullOrBlank()) return
    if (url.startsWith("javascript:", ignoreCase = true)) return
    val absolute = when {
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("blob:", ignoreCase = true) ||
            url.startsWith("data:", ignoreCase = true) -> url
        else -> runCatching { java.net.URI(pageUrl).resolve(url).toString() }.getOrNull() ?: return
    }
    onMenu(
        LinkContextMenu(
            url = absolute,
            isImage = isImage,
            pageUrl = pageUrl,
            linkText = linkText,
        ),
    )
}

/** Scaled JPEG snapshot of a tab WebView for the Chrome-style switcher cards. */
private fun captureTabPreview(webView: WebView, dest: File): String? {
    val w = webView.width
    val h = webView.height
    if (w <= 0 || h <= 0) return null
    return runCatching {
        val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        webView.draw(canvas)
        val targetW = 360
        val scaled = if (full.width > targetW) {
            val targetH = (full.height * (targetW.toFloat() / full.width)).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(full, targetW, targetH, true).also {
                if (it !== full) full.recycle()
            }
        } else {
            full
        }
        dest.outputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
        }
        scaled.recycle()
        dest.absolutePath
    }.getOrNull()
}

private fun looksLikeUrl(input: String): Boolean {
    val t = input.trim()
    if (t.contains(' ') && !t.contains('.')) return false
    return t.startsWith("http://", true) ||
        t.startsWith("https://", true) ||
        t.startsWith("www.", true) ||
        (t.contains('.') && !t.contains(' ') && t.substringAfterLast('.').length in 2..6)
}

private fun fetchGoogleSuggestions(query: String): List<String> {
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
                            text = "No video, audio, photos, or MEGA links found on this page.",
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
