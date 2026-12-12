package com.vgallery.app.ui.browser

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.ValueCallback
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.runtime.key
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.WebAsset
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.vgallery.app.data.download.SavedPage
import java.io.File
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.glassDock
import com.vgallery.app.ui.theme.glassPanel
import kotlin.math.roundToInt

private val ChromeBar = Color(0xE6141418)
private val OmniboxFill = Color.White.copy(alpha = 0.08f)
private val OmniboxStroke = Color.White.copy(alpha = 0.14f)
private val ChromeBlue = Color(0xFF8AB4F8)

/** Chrome-style long-press target for links / images / selected text / the current page. */
private data class LinkContextMenu(
    val url: String = "",
    val isImage: Boolean = false,
    val pageUrl: String = "",
    val linkText: String? = null,
    val selectedText: String? = null,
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
    val addressFocus = remember { FocusRequester() }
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

    // Pause JS timers while another bottom tab is visible; resume without reloading.
    LaunchedEffect(isActive, webView) {
        val wv = webView ?: return@LaunchedEffect
        if (isActive) wv.onResume() else wv.onPause()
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
            viewModel.promptDownload(
                url = url,
                suggestedFileName = null,
                mimeType = "application/x-bittorrent",
                userAgent = null,
                contentDisposition = null,
                cookies = null,
                referer = null,
            )
            onOpenDownloads()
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
    BackHandler(enabled = uiState.popupSession != null) {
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
        enabled = uiState.canGoBack &&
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
    LaunchedEffect(uiState.pendingLoadUrl, uiState.activeTabId, webView) {
        if (uiState.pendingLoadUrl == null) return@LaunchedEffect
        val wv = webView ?: return@LaunchedEffect
        val url = viewModel.consumePendingLoad() ?: return@LaunchedEffect
        viewModel.exitReaderMode()
        applyDesktopMode(wv)
        wv.loadUrl(url)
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
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF303134))
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!showNtp && !addressFocused) {
                            Icon(
                                imageVector = if (isSecure) Icons.Filled.Lock else Icons.Filled.Info,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        BasicTextField(
                            value = if (addressFocused) {
                                if (BrowserViewModel.isNewTabPage(uiState.addressBar)) "" else uiState.addressBar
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
                                .size(20.dp)
                                .border(1.6.dp, TextPrimary, RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tabCount.toString(),
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = TextPrimary)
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
                                context.startActivity(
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
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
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
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF303134))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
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
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous", tint = TextSecondary)
                        }
                        IconButton(onClick = { webView?.findNext(true) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next", tint = TextSecondary)
                        }
                        IconButton(onClick = {
                            viewModel.setFindInPage(false)
                            webView?.clearMatches()
                        }) {
                            Icon(Icons.Filled.Close, "Close find", tint = TextSecondary)
                        }
                    }
                }
                if (uiState.isLoading && !showNtp) {
                    LinearProgressIndicator(
                        progress = { uiState.loadProgress / 100f },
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
            // One WebView per browser tab — switching only changes visibility, never reload.
            uiState.tabs.forEach { tab ->
                key(tab.id) {
                    val tabActive = tab.id == uiState.activeTabId
                    BrowserWebView(
                        modifier = Modifier.fillMaxSize(),
                        tabActive = tabActive && isActive,
                        desktopSite = uiState.desktopSite,
                        adBlockEnabled = uiState.adBlockEnabled,
                        onWebViewReady = { wv ->
                            tabWebViews[tab.id] = wv
                            if (tabActive) {
                                webView = wv
                                syncNavigation(wv)
                            }
                            if (wv.url.isNullOrBlank()) {
                                wv.loadUrl(BrowserViewModel.normalizeUrl(tab.url))
                            }
                        },
                        onPageFinished = { wv, url ->
                            viewModel.onTabNavigated(tab.id, url, wv.title)
                            if (tab.id == uiState.activeTabId) {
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
                            }
                        },
                        onHistoryChanged = { wv, url ->
                            viewModel.onTabNavigated(tab.id, url, wv.title)
                            if (tab.id == uiState.activeTabId) {
                                viewModel.exitReaderMode()
                                syncNavigation(wv)
                            }
                        },
                        onProgress = { progress ->
                            if (tab.id == uiState.activeTabId) viewModel.onProgressChanged(progress)
                        },
                        onTitle = { title ->
                            viewModel.onTabNavigated(tab.id, tabWebViews[tab.id]?.url, title)
                            if (tab.id == uiState.activeTabId) viewModel.onTitleChanged(title)
                        },
                        adBlockExceptions = uiState.adBlockExceptions,
                        pageHost = BrowserViewModel.hostOf(tab.url),
                        onDownload = { url, userAgent, contentDisposition, mimeType, contentLength ->
                            val pageUrl = tabWebViews[tab.id]?.url ?: viewModel.currentPageUrl()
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
                        onCreateWindow = { parentUrl, resultMsg ->
                            if (viewModel.shouldOpenInPopup(parentUrl)) {
                                pendingWindowMessage = resultMsg
                                viewModel.openPopupSession()
                                true
                            } else {
                                val child = WebView(context)
                                child.settings.javaScriptEnabled = true
                                child.webViewClient = object : WebViewClient() {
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
                                true
                            }
                        },
                        onDisposed = {
                            val removed = tabWebViews.remove(tab.id)
                            if (webView === removed) {
                                webView = tabWebViews[uiState.activeTabId]
                            }
                        },
                    )
                }
            }
            if (showNtp) {
                ChromeNewTabPage(
                    bookmarks = uiState.bookmarks,
                    onSearch = { query ->
                        viewModel.onAddressBarChange(query)
                        viewModel.commitAddressAndLoad()
                    },
                    onOpenUrl = viewModel::openShortcut,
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

        linkContextMenu?.let { menu ->
            AlertDialog(
                onDismissRequest = { linkContextMenu = null },
                title = {
                    Text(
                        text = menu.selectedText?.takeIf { it.isNotBlank() }
                            ?: menu.linkText?.takeIf { it.isNotBlank() }
                            ?: menu.url,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 14.sp,
                    )
                },
                text = {
                    Column {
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
                                    context.startActivity(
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
                            .clip(RoundedCornerShape(12.dp))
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
                            Icon(Icons.Filled.Close, "Remove", tint = TextSecondary)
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
                            .clip(RoundedCornerShape(12.dp))
                            .background(OmniboxFill)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(host, color = TextPrimary, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onRemove(host) }) {
                            Icon(Icons.Filled.Close, "Remove", tint = TextSecondary)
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
                .clip(RoundedCornerShape(10.dp))
                .background(Black)
                .border(0.5.dp, OmniboxStroke, RoundedCornerShape(10.dp)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChromeNavIcon(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = "Back",
                    enabled = session.canGoBack,
                    onClick = onBack,
                )
                ChromeNavIcon(
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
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
                        Icons.AutoMirrored.Filled.OpenInNew,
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
                        Icons.Filled.Close,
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
                            setSupportMultipleWindows(true)
                            javaScriptCanOpenWindowsAutomatically = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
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
                                return false
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(
                                view: WebView,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message,
                            ): Boolean {
                                // Nested popups load inside this same popup WebView.
                                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                                transport.webView = view
                                resultMsg.sendToTarget()
                                return true
                            }
                        }
                        setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                            onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
                        }
                        setOnLongClickListener {
                            showChromeLinkContextMenu(this, onLinkContextMenu)
                            true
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
                            .clip(RoundedCornerShape(12.dp))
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
                            Icon(Icons.Filled.Close, "Remove", tint = TextSecondary)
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
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF303134))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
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
                    Icon(Icons.Filled.Close, "Clear search", tint = TextMuted, modifier = Modifier.size(16.dp))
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
                                .clip(RoundedCornerShape(12.dp))
                                .background(OmniboxFill)
                                .clickable { onOpen(entry.url) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.History,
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
                                Icon(Icons.Filled.Close, "Remove", tint = TextSecondary)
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
            .background(Color(0xFF292A2D))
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
                    imageVector = Icons.Filled.History,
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
                Icon(Icons.Filled.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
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
            .background(Color(0xFF202124))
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(ChromeBlue)
                    .clickable(onClick = onNewTab),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Add, contentDescription = "New tab", tint = Color(0xFF202124))
            }
            Spacer(Modifier.width(10.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF3C4043))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .padding(4.dp)
                        .size(28.dp)
                        .border(1.4.dp, TextPrimary, RoundedCornerShape(5.dp))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tabs.size.coerceAtMost(99).toString(),
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.GridView, contentDescription = "Grid", tint = TextPrimary, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { switcherMenu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = TextPrimary)
                }
                DropdownMenu(
                    expanded = switcherMenu,
                    onDismissRequest = { switcherMenu = false },
                    modifier = Modifier.background(Color(0xFF292A2D)),
                ) {
                    DropdownMenuItem(
                        text = { Text("New tab", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Filled.Add, null, tint = TextPrimary) },
                        onClick = {
                            switcherMenu = false
                            onNewTab()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Close all tabs", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Filled.Close, null, tint = TextPrimary) },
                        onClick = {
                            switcherMenu = false
                            onCloseAll()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete browsing data", color = TextPrimary) },
                        leadingIcon = { Icon(Icons.Filled.DeleteOutline, null, tint = TextPrimary) },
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
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF303134))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp))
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
            items(filtered, key = { it.id }) { tab ->
                val selected = tab.id == activeTabId
                val isNtp = BrowserViewModel.isNewTabPage(tab.url)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF292A2D))
                        .border(
                            width = if (selected) 2.dp else Dp.Hairline,
                            color = if (selected) ChromeBlue else Color.White.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(12.dp),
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
                                .clip(CircleShape)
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
                                Icons.Filled.Close,
                                contentDescription = "Close tab",
                                tint = TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.78f)
                            .background(if (isNtp) Color(0xFF202124) else Color(0xFF1A1B1E)),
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
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(Color(0xFF303134)),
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

@Composable
private fun ChromeNewTabPage(
    bookmarks: List<com.vgallery.app.data.download.BrowserBookmark>,
    onSearch: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onFocusOmnibox: () -> Unit,
) {
    var ntpQuery by remember { mutableStateOf("") }
    val shortcuts = remember(bookmarks) {
        val fromBookmarks = bookmarks.take(7).map { it.title.ifBlank { BrowserViewModel.hostLabel(it.url) } to it.url }
        val defaults = listOf(
            "YouTube" to "https://www.youtube.com/",
            "Google" to "https://www.google.com/",
            "Wikipedia" to "https://www.wikipedia.org/",
            "Reddit" to "https://www.reddit.com/",
        )
        (fromBookmarks + defaults)
            .distinctBy { it.second.lowercase() }
            .take(7)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF202124))
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        Text(
            text = "Google",
            color = Color.White,
            fontSize = 42.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.5).sp,
        )
        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF303134))
                .clickable(onClick = onFocusOmnibox)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, tint = TextMuted, modifier = Modifier.size(20.dp))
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
            Icon(Icons.Filled.Search, null, tint = TextMuted, modifier = Modifier.size(22.dp))
        }
        // No AI Mode / Incognito — intentionally omitted.
        Spacer(Modifier.weight(1f))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF292A2D))
                .padding(vertical = 16.dp, horizontal = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                shortcuts.take(4).forEach { (label, url) ->
                    NtpShortcut(
                        label = label,
                        onClick = { onOpenUrl(url) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                shortcuts.drop(4).take(3).forEach { (label, url) ->
                    NtpShortcut(
                        label = label,
                        onClick = { onOpenUrl(url) },
                    )
                }
                NtpShortcut(
                    label = "Add new",
                    onClick = onFocusOmnibox,
                    isAdd = true,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NtpShortcut(
    label: String,
    onClick: () -> Unit,
    isAdd: Boolean = false,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(72.dp)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color(0xFF3C4043)),
            contentAlignment = Alignment.Center,
        ) {
            if (isAdd) {
                Icon(Icons.Filled.Add, null, tint = TextPrimary, modifier = Modifier.size(22.dp))
            } else {
                Text(
                    text = label.take(1).uppercase(),
                    color = ChromeBlue,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                )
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
            .background(Color(0xFF292A2D))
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
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                enabled = canGoBack,
                onClick = onBack,
            )
            ChromeMenuRoundIcon(
                icon = Icons.AutoMirrored.Filled.ArrowForward,
                enabled = canGoForward,
                onClick = onForward,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Filled.BookmarkBorder,
                enabled = true,
                onClick = onBookmark,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Filled.Download,
                enabled = true,
                onClick = onQuickDownload,
            )
            ChromeMenuRoundIcon(
                icon = Icons.Filled.Refresh,
                enabled = true,
                onClick = onReload,
            )
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("New tab", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Add, null, tint = TextPrimary) },
            onClick = onNewTab,
        )
        // No Incognito / AI Mode.
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("History", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.History, null, tint = TextPrimary) },
            onClick = onHistory,
        )
        DropdownMenuItem(
            text = { Text("Delete browsing data", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.DeleteOutline, null, tint = TextPrimary) },
            onClick = onClearData,
        )
        DropdownMenuItem(
            text = {
                Text(if (desktopSite) "Desktop site ✓" else "Desktop site", color = TextPrimary)
            },
            leadingIcon = {
                Icon(
                    if (desktopSite) Icons.Filled.Computer else Icons.Outlined.Computer,
                    null,
                    tint = TextPrimary,
                )
            },
            onClick = onDesktopToggle,
        )
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("Downloads", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Download, null, tint = TextPrimary) },
            onClick = onDownloads,
        )
        DropdownMenuItem(
            text = { Text("Bookmarks", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Star, null, tint = TextPrimary) },
            onClick = onBookmarks,
        )
        DropdownMenuItem(
            text = { Text("Saved pages", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Save, null, tint = TextPrimary) },
            onClick = onSavedPages,
        )
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        DropdownMenuItem(
            text = { Text("Share…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Share, null, tint = TextPrimary) },
            onClick = onShare,
        )
        DropdownMenuItem(
            text = { Text("Find in page", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = TextPrimary) },
            onClick = onFind,
        )
        DropdownMenuItem(
            text = { Text("Print…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Print, null, tint = TextPrimary) },
            onClick = onPrint,
        )
        DropdownMenuItem(
            text = { Text("Save page", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Save, null, tint = TextPrimary) },
            onClick = onSavePage,
        )
        DropdownMenuItem(
            text = { Text(if (readerMode) "Reader mode ✓" else "Reader mode", color = TextPrimary) },
            onClick = onReader,
        )
        DropdownMenuItem(
            text = { Text(if (muted) "Unmute tab" else "Mute tab", color = TextPrimary) },
            leadingIcon = {
                Icon(if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, null, tint = TextPrimary)
            },
            onClick = onMute,
        )
        DropdownMenuItem(
            text = {
                Text(if (adBlockEnabled) "Ad block ✓" else "Ad block", color = TextPrimary)
            },
            leadingIcon = { Icon(Icons.Filled.Block, null, tint = TextPrimary) },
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
            leadingIcon = { Icon(Icons.Filled.WebAsset, null, tint = TextPrimary) },
            onClick = onPopupToggle,
        )
        DropdownMenuItem(
            text = { Text("Popup sites…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null, tint = TextPrimary) },
            onClick = onPopupSites,
        )
        DropdownMenuItem(
            text = { Text("Open in Chrome", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null, tint = TextPrimary) },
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserWebView(
    modifier: Modifier = Modifier,
    tabActive: Boolean = true,
    desktopSite: Boolean,
    adBlockEnabled: Boolean,
    adBlockExceptions: Set<String> = emptySet(),
    pageHost: String = "",
    onWebViewReady: (WebView) -> Unit,
    onPageFinished: (WebView, String?) -> Unit,
    onHistoryChanged: (WebView, String?) -> Unit = { _, _ -> },
    onProgress: (Int) -> Unit,
    onTitle: (String?) -> Unit,
    onDownload: (
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) -> Unit,
    onLinkContextMenu: (LinkContextMenu) -> Unit = {},
    onCreateWindow: (parentUrl: String, resultMsg: Message) -> Boolean = { _, _ -> false },
    onDisposed: () -> Unit = {},
) {
    val defaultMobileUa = remember { mutableStateOf<String?>(null) }
    val adBlockEnabledState = rememberUpdatedAdBlock(adBlockEnabled)
    val exceptionsState = rememberUpdatedAdBlockSet(adBlockExceptions)
    val pageHostState = rememberUpdatedAdBlockHost(pageHost)
    val desktopSiteState = rememberUpdatedAdBlock(desktopSite)
    val tabActiveState = rememberUpdatedAdBlock(tabActive)

    AndroidView(
        modifier = modifier.background(Black),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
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
                    mediaPlaybackRequiresUserGesture = true
                    textZoom = 100
                    layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    val defaultUa = WebSettings.getDefaultUserAgent(ctx)
                    defaultMobileUa.value = defaultUa
                    userAgentString = BrowserViewModel.userAgentFor(defaultUa, desktopSiteState.value)
                    applyDesktopUserAgentMetadata(this, defaultUa, desktopSiteState.value)
                }
                setInitialScale(if (desktopSiteState.value) 100 else 0)

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest,
                    ): android.webkit.WebResourceResponse? {
                        return AdBlocker.intercept(
                            request,
                            adBlockEnabledState.value,
                            pageHostState.value,
                            exceptionsState.value,
                        ) ?: super.shouldInterceptRequest(view, request)
                    }

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        onHistoryChanged(view, url)
                    }

                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        // Early inject so SPA shells see a desktop viewport before first paint.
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
                        if (u.startsWith("magnet:", ignoreCase = true)) {
                            onDownload(u, settings.userAgentString, null, "application/x-bittorrent", -1L)
                            return true
                        }
                        return false
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest?,
                        error: android.webkit.WebResourceError?,
                    ) {
                        // Only surface main-frame failures; subresource noise used to look like “page errors”.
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
                }
                setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                    onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
                }
                setOnLongClickListener {
                    showChromeLinkContextMenu(this, onLinkContextMenu)
                    true
                }
                visibility = if (tabActiveState.value) View.VISIBLE else View.INVISIBLE
                onWebViewReady(this)
            }
        },
        update = { wv ->
            // Keep inactive tab WebViews alive (INVISIBLE) — never destroy on switch.
            val active = tabActiveState.value
            wv.visibility = if (active) View.VISIBLE else View.INVISIBLE
            if (active) wv.onResume() else wv.onPause()
            // Do NOT change user-agent here — mid-session UA swaps break back/forward history.
        },
        onRelease = { wv ->
            onDisposed()
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        },
    )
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
 * Chrome-like long-press: resolve href/src via [WebView.requestFocusNodeHref], then surface
 * Open in new tab / Copy link / Copy link text / Download / Share. Plain text selection → Copy.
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

    val isLinkHit = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.IMAGE_TYPE

    if (!isLinkHit) {
        webView.evaluateJavascript(
            "(function(){try{return window.getSelection().toString();}catch(e){return '';}})()",
        ) { raw ->
            val selected = raw
                ?.trim()
                ?.removeSurrounding("\"")
                ?.replace("\\n", "\n")
                ?.replace("\\\"", "\"")
                ?.replace("\\\\", "\\")
                ?.takeIf { it.isNotBlank() && it != "null" }
            if (!selected.isNullOrBlank()) {
                onMenu(LinkContextMenu(pageUrl = pageUrl, selectedText = selected))
            } else {
                val current = pageUrl.takeIf { it.isNotBlank() && it != "about:blank" } ?: return@evaluateJavascript
                onMenu(LinkContextMenu(url = current, pageUrl = pageUrl))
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
