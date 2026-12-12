package com.vgallery.app.ui.browser

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary

/** Chrome-mobile style colors tuned to the gallery dark theme. */
private val ChromeBar = Color(0xFF202124)
private val OmniboxFill = Color(0xFF303134)
private val OmniboxStroke = Color(0xFF3C4043)
private val ChromeBlue = Color(0xFF8AB4F8)

@Composable
fun BrowserScreen(
    onOpenDownloads: () -> Unit = {},
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var addressFocused by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }

    LaunchedEffect(uiState.downloadQueuedMessage) {
        val message = uiState.downloadQueuedMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = "Downloads",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            onOpenDownloads()
        }
        viewModel.clearDownloadQueuedMessage()
    }

    fun syncNavigation(wv: WebView) {
        viewModel.onNavigationStateChanged(wv.canGoBack(), wv.canGoForward())
    }

    fun applyUserAgent(wv: WebView, desktopSite: Boolean = uiState.desktopSite) {
        val defaultUa = WebSettings.getDefaultUserAgent(wv.context)
        wv.settings.userAgentString = BrowserViewModel.userAgentFor(defaultUa, desktopSite)
    }

    fun goToAddress() {
        focusManager.clearFocus()
        webView?.loadUrl(viewModel.resolveLoadUrl())
    }

    val displayHost = remember(uiState.addressBar, addressFocused) {
        if (addressFocused) uiState.addressBar
        else chromeDisplayUrl(uiState.addressBar)
    }
    val isSecure = uiState.addressBar.startsWith("https://", ignoreCase = true)

    Scaffold(
        containerColor = Black,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChromeBar),
            ) {
                // Chrome omnibox row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(OmniboxFill)
                            .border(1.dp, OmniboxStroke, RoundedCornerShape(22.dp))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSecure) Icons.Filled.Lock else Icons.Filled.Info,
                            contentDescription = if (isSecure) "Secure" else "Site info",
                            tint = if (isSecure) TextSecondary else TextMuted,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = if (addressFocused) uiState.addressBar else displayHost,
                            onValueChange = {
                                if (!addressFocused) addressFocused = true
                                viewModel.onAddressBarChange(it)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(addressFocus)
                                .onFocusChanged { focus ->
                                    addressFocused = focus.isFocused
                                    if (focus.isFocused) {
                                        viewModel.onAddressBarChange(uiState.addressBar)
                                    }
                                },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            cursorBrush = SolidColor(ChromeBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { goToAddress() }),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (uiState.addressBar.isBlank()) {
                                        Text(
                                            "Search or type URL",
                                            color = TextMuted,
                                            fontSize = 15.sp,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        IconButton(
                            onClick = {
                                val wv = webView ?: return@IconButton
                                if (uiState.isLoading) wv.stopLoading() else wv.reload()
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (uiState.isLoading) {
                                    Icons.Filled.Close
                                } else {
                                    Icons.Filled.Refresh
                                },
                                contentDescription = if (uiState.isLoading) "Stop" else "Reload",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = "More options",
                                tint = TextPrimary,
                            )
                        }
                        ChromeOverflowMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            desktopSite = uiState.desktopSite,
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
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(viewModel.currentPageUrl())),
                                )
                            },
                            onDesktopToggle = {
                                menuExpanded = false
                                val wv = webView ?: return@ChromeOverflowMenu
                                val next = !uiState.desktopSite
                                viewModel.setDesktopSite(next)
                                applyUserAgent(wv, next)
                                wv.reload()
                            },
                            onDownloads = {
                                menuExpanded = false
                                onOpenDownloads()
                            },
                            onHome = {
                                menuExpanded = false
                                viewModel.onAddressBarChange(BrowserViewModel.DEFAULT_HOME_URL)
                                webView?.loadUrl(BrowserViewModel.DEFAULT_HOME_URL)
                            },
                        )
                    }
                }
                if (uiState.isLoading) {
                    LinearProgressIndicator(
                        progress = { uiState.loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = ChromeBlue,
                        trackColor = Color.Transparent,
                    )
                } else {
                    Spacer(Modifier.height(2.dp))
                }
            }
        },
        bottomBar = {
            // Chrome-style bottom toolbar
            Column(modifier = Modifier.background(ChromeBar)) {
                HorizontalDivider(color = OmniboxStroke, thickness = 0.5.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChromeNavIcon(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        label = "Back",
                        enabled = uiState.canGoBack,
                        onClick = {
                            webView?.goBack()
                            webView?.let(::syncNavigation)
                        },
                    )
                    ChromeNavIcon(
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        label = "Forward",
                        enabled = uiState.canGoForward,
                        onClick = {
                            webView?.goForward()
                            webView?.let(::syncNavigation)
                        },
                    )
                    ChromeNavIcon(
                        icon = Icons.Filled.Home,
                        label = "Home",
                        enabled = true,
                        onClick = {
                            viewModel.onAddressBarChange(BrowserViewModel.DEFAULT_HOME_URL)
                            webView?.loadUrl(BrowserViewModel.DEFAULT_HOME_URL)
                        },
                    )
                    // Single-tab chip (Chrome square with count)
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                            ) { /* single-tab browser */ },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .border(1.6.dp, TextPrimary, RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "1",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    ChromeNavIcon(
                        icon = Icons.Filled.Share,
                        label = "Share",
                        enabled = true,
                        onClick = {
                            context.startActivity(
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, viewModel.currentPageUrl())
                                },
                            )
                        },
                    )
                }
            }
        },
    ) { padding ->
        BrowserWebView(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            desktopSite = uiState.desktopSite,
            onWebViewReady = { wv ->
                webView = wv
                if (wv.url.isNullOrBlank()) {
                    wv.loadUrl(viewModel.resolveLoadUrl())
                }
                syncNavigation(wv)
            },
            onPageFinished = { wv, url ->
                viewModel.onAddressCommitted(url)
                viewModel.onTitleChanged(wv.title)
                syncNavigation(wv)
                viewModel.onLoadingChanged(false)
            },
            onProgress = viewModel::onProgressChanged,
            onTitle = viewModel::onTitleChanged,
            onDownload = { url, userAgent, contentDisposition, mimeType, _ ->
                val cookies = CookieManager.getInstance().getCookie(url)
                viewModel.onDownloadRequestedWithCookies(
                    url = url,
                    suggestedFileName = null,
                    mimeType = mimeType,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    cookies = cookies,
                )
            },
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
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) TextPrimary else TextMuted.copy(alpha = 0.35f),
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun ChromeOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    desktopSite: Boolean,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onDesktopToggle: () -> Unit,
    onDownloads: () -> Unit,
    onHome: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.background(SurfaceElevated),
    ) {
        DropdownMenuItem(
            text = { Text("New tab", color = TextPrimary) },
            leadingIcon = {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .border(1.5.dp, TextPrimary, RoundedCornerShape(3.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("1", color = TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            },
            onClick = onDismiss, // single-tab: no-op beyond dismiss
        )
        DropdownMenuItem(
            text = { Text("Downloads", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Download, null, tint = TextPrimary) },
            onClick = onDownloads,
        )
        DropdownMenuItem(
            text = { Text("Share…", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Share, null, tint = TextPrimary) },
            onClick = onShare,
        )
        DropdownMenuItem(
            text = { Text("Open in Chrome", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null, tint = TextPrimary) },
            onClick = onOpenExternal,
        )
        DropdownMenuItem(
            text = {
                Text(
                    if (desktopSite) "Desktop site ✓" else "Desktop site",
                    color = TextPrimary,
                )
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
        DropdownMenuItem(
            text = { Text("Home", color = TextPrimary) },
            leadingIcon = { Icon(Icons.Filled.Home, null, tint = TextPrimary) },
            onClick = onHome,
        )
    }
}

/** Chrome-style condensed URL: host only when not editing. */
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserWebView(
    modifier: Modifier = Modifier,
    desktopSite: Boolean,
    onWebViewReady: (WebView) -> Unit,
    onPageFinished: (WebView, String?) -> Unit,
    onProgress: (Int) -> Unit,
    onTitle: (String?) -> Unit,
    onDownload: (
        url: String,
        userAgent: String,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ) -> Unit,
) {
    val defaultMobileUa = remember { mutableStateOf<String?>(null) }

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
                    loadsImagesAutomatically = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    setSupportZoom(true)
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    val defaultUa = WebSettings.getDefaultUserAgent(ctx)
                    defaultMobileUa.value = defaultUa
                    userAgentString = BrowserViewModel.userAgentFor(defaultUa, desktopSite)
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        onPageFinished(view, url)
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgress(newProgress)
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        onTitle(title)
                    }
                }
                setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                    onDownload(url, userAgent, contentDisposition, mimeType, contentLength)
                }
                onWebViewReady(this)
            }
        },
        update = { wv ->
            val defaultUa = defaultMobileUa.value ?: WebSettings.getDefaultUserAgent(wv.context).also {
                defaultMobileUa.value = it
            }
            val desiredUa = BrowserViewModel.userAgentFor(defaultUa, desktopSite)
            if (wv.settings.userAgentString != desiredUa) {
                wv.settings.userAgentString = desiredUa
            }
        },
        onRelease = { wv ->
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        },
    )
}
