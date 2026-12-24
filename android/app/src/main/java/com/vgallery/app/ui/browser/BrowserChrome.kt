package com.vgallery.app.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.Button
import com.vgallery.app.ui.theme.IconButton
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.SoftShape
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.motionSpec
import kotlinx.coroutines.flow.StateFlow

/** Pages kept loaded at once. Older tabs keep their history and load again when opened. */
internal const val MAX_LIVE_TABS = 5

/** The least recently used of [lastUsed] (tab id to time) beyond [limit]; never the open tab. */
internal fun tabsToUnload(lastUsed: Map<String, Long>, activeId: String, limit: Int = MAX_LIVE_TABS): List<String> =
    lastUsed.entries.filter { it.key != activeId }
        .sortedByDescending { it.value }
        .drop((limit - 1).coerceAtLeast(0))
        .map { it.key }

/**
 * Whether the address bar is out of the way after a finger drag. Pulling down always brings it
 * back; it only leaves when the page itself moved and is long enough to scroll without it.
 */
internal fun toolbarHiddenAfterDrag(
    hidden: Boolean,
    fingerDy: Float,
    pageScrolledBy: Int,
    longPage: Boolean,
    threshold: Float,
): Boolean = when {
    fingerDy > threshold -> false
    fingerDy < -threshold && pageScrolledBy > 0 && longPage -> true
    else -> hidden
}

/** A WebView that reports what pull-to-refresh and the hiding address bar need to know. */
internal class BrowserWebView(context: Context) : WebView(context) {
    /**
     * True once this gesture pulled the page itself past its top. A scrolling box, map or menu
     * inside the page uses up its own drags, so those never count as a pull to refresh.
     */
    var pulledPastTop = false

    /** Called when one finger lifts: how far it moved, how far the page did, is the page long. */
    var onDragEnd: (fingerDy: Float, pageScrolledBy: Int, longPage: Boolean) -> Unit = { _, _, _ -> }

    private var downY = 0f
    private var downScroll = 0
    private var oneFinger = false

    @SuppressLint("ClickableViewAccessibility") // Only watches; WebView handles the touch.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                downScroll = scrollY
                oneFinger = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> oneFinger = false
            // On lift, not while dragging: resizing the page under a finger makes it jump.
            MotionEvent.ACTION_UP -> if (oneFinger) {
                onDragEnd(event.y - downY, scrollY - downScroll, computeVerticalScrollRange() > height * 3 / 2)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) pulledPastTop = true
    }
}

/** Why a page is not on screen, in words, with the address Retry should load. */
internal data class PageError(val url: String, val title: String, val detail: String) {
    companion object {
        fun of(url: String, code: Int): PageError {
            val site = BrowserViewModel.hostOf(url).ifBlank { "This site" }
            return when (code) {
                WebViewClient.ERROR_HOST_LOOKUP -> PageError(
                    url, "Site not found", "Check your internet connection and the address $site.",
                )
                WebViewClient.ERROR_TIMEOUT -> PageError(
                    url, "The site took too long", "$site did not answer in time.",
                )
                WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO -> PageError(
                    url, "Could not connect", "$site refused or dropped the connection. Check your internet connection.",
                )
                WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> notPrivate(url)
                WebViewClient.ERROR_REDIRECT_LOOP -> PageError(
                    url, "Too many redirects", "$site keeps redirecting. Deleting its cookies may help.",
                )
                else -> PageError(url, "This page did not load", "Something went wrong while opening $site.")
            }
        }

        fun notPrivate(url: String): PageError {
            val site = BrowserViewModel.hostOf(url).ifBlank { "this site" }
            return PageError(
                url,
                "Connection is not private",
                "The security certificate of $site is not valid, so the page was not opened.",
            )
        }

        fun crashed(url: String) = PageError(
            url, "This page keeps crashing", "It was stopped so the browser stays usable.",
        )
    }
}

@Composable
internal fun PageErrorScreen(error: PageError, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.CloudOff, null, tint = TextMuted, modifier = Modifier.size(40.dp))
        Text(error.title, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Text(error.detail, color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        Button(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) { Text("Retry") }
    }
}

/** The line under the address bar. Reads the progress itself, so a load redraws only this. */
@Composable
internal fun LoadProgressLine(progress: StateFlow<Int>, visible: Boolean) {
    // The line keeps its 2dp when idle, so the page below never moves.
    Box(Modifier.fillMaxWidth().height(2.dp)) {
        if (!visible) return@Box
        val percent by progress.collectAsState()
        // WebView progress arrives in coarse steps; a short tween makes the line glide.
        val shown by animateFloatAsState(
            targetValue = percent / 100f,
            animationSpec = motionSpec(Motion.Fast),
            label = "browserLoadProgress",
        )
        LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
        )
    }
}

/** "3/12", or "0/0" when the text is not on the page; nothing until something is typed. */
internal fun findCountLabel(query: String, active: Int, count: Int): String = when {
    query.isBlank() -> ""
    count <= 0 -> "0/0"
    else -> "${active + 1}/$count"
}

@Composable
internal fun FindInPageBar(
    webView: WebView?,
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    var active by remember { mutableStateOf(0) }
    var count by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    DisposableEffect(webView) {
        webView?.setFindListener { index, total, _ ->
            active = index
            count = total
        }
        onDispose {
            webView?.setFindListener(null)
            webView?.clearMatches()
        }
    }
    LaunchedEffect(webView, query) {
        if (query.isBlank()) {
            count = 0
            webView?.clearMatches()
        } else {
            webView?.findAllAsync(query)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(SoftShape)
            .background(SurfaceElevated)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = TextPrimary, fontSize = 15.sp),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { webView?.findNext(true) }),
            modifier = Modifier.weight(1f).focusRequester(focus),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text("Find in page", color = TextMuted, fontSize = 15.sp)
                    inner()
                }
            },
        )
        Text(
            findCountLabel(query, active, count),
            color = TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        IconButton(onClick = { webView?.findNext(false) }, enabled = count > 0) {
            Icon(Icons.Outlined.KeyboardArrowUp, "Previous match", tint = TextSecondary)
        }
        IconButton(onClick = { webView?.findNext(true) }, enabled = count > 0) {
            Icon(Icons.Outlined.KeyboardArrowDown, "Next match", tint = TextSecondary)
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, "Close find in page", tint = TextSecondary)
        }
    }
}
