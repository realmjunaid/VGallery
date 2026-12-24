package com.vgallery.app.ui.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.vgallery.app.data.download.BrowserHistoryEntry
import com.vgallery.app.data.download.BrowserHomeShortcut
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.SoftShape
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URLDecoder

/** The words typed into a search engine, when [url] is one of its result pages. */
internal fun searchTermOf(url: String): String? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val engine = listOf("google.", "bing.com", "duckduckgo.com", "search.brave.com", "search.yahoo.com", "yandex.")
        .any { it in host }
    if (!engine) return null
    val name = if ("yahoo" in host) "p" else if ("yandex" in host) "text" else "q"
    val raw = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
        ?: return null
    return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}

private class Site(val label: String, val url: String)

/** The sites opened most, one tile per host; the home shortcuts until there is history. */
private fun topSites(history: List<BrowserHistoryEntry>, shortcuts: List<BrowserHomeShortcut>): List<Site> {
    val visited = history
        .filter { it.url.startsWith("http") && searchTermOf(it.url) == null }
        .groupBy { BrowserViewModel.hostLabel(it.url) }
        .entries.sortedByDescending { it.value.size }
        .take(8)
        .map { (host, entries) -> Site(entries.first().title.ifBlank { host }, entries.first().url) }
    return visited.ifEmpty { shortcuts.take(8).map { Site(it.title, it.url) } }
}

/** Chrome's address screen: opens over the page when the address bar is tapped. */
@Composable
internal fun OmniboxPanel(
    pageUrl: String,
    pageTitle: String,
    history: List<BrowserHistoryEntry>,
    shortcuts: List<BrowserHomeShortcut>,
    onGo: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    val focus = remember { FocusRequester() }
    val query = draft.text.trim()
    val fill = { text: String -> draft = TextFieldValue(text, TextRange(text.length)) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onGo)
        }
    }

    BackHandler(onBack = onDismiss)
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        suggestions = emptyList()
        if (query.length < 2 || looksLikeUrl(query)) return@LaunchedEffect
        delay(150)
        suggestions = withContext(Dispatchers.IO) { fetchGoogleSuggestions(query) }
    }

    Column(Modifier.fillMaxSize().background(Black).statusBarsPadding().imePadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .height(48.dp)
                .clip(SoftShape)
                .background(SurfaceElevated)
                .padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SiteIcon(BrowserViewModel.activeSearchEngine.searchUrl(""), 20)
            Spacer12()
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(Violet400),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (query.isNotEmpty()) onGo(query) }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (draft.text.isEmpty()) {
                            Text("Search or type web address", color = TextMuted, fontSize = 16.sp, maxLines = 1)
                        }
                        inner()
                    }
                },
            )
            if (draft.text.isEmpty()) {
                Action(Icons.Outlined.Mic, "Voice search") {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    runCatching { voice.launch(intent) }.onFailure {
                        Toast.makeText(context, "Voice search is not available", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                Action(Icons.Outlined.Close, "Clear") { fill("") }
            }
        }

        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (query.isEmpty()) {
                if (!BrowserViewModel.isNewTabPage(pageUrl) && pageUrl.isNotBlank()) {
                    CurrentPage(context, pageUrl, pageTitle, onOpen = { onGo(pageUrl) }, onEdit = { fill(pageUrl) })
                }
                val sites = remember(history, shortcuts) { topSites(history, shortcuts) }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 10.dp),
                ) {
                    sites.forEach { site -> SiteTile(site) { onGo(site.url) } }
                }
                val searches = remember(history) {
                    history.mapNotNull { searchTermOf(it.url) }.distinct().take(8)
                }
                if (searches.isNotEmpty()) {
                    Heading("Recent searches")
                    searches.forEach { term ->
                        SuggestionRow(Icons.Outlined.History, term, null, onFill = { fill(term) }) { onGo(term) }
                    }
                } else if (history.isNotEmpty()) {
                    Heading("Recent")
                    history.take(8).forEach { entry ->
                        SuggestionRow(Icons.Outlined.History, entry.title.ifBlank { entry.url }, entry.url, onFill = { fill(entry.url) }) {
                            onGo(entry.url)
                        }
                    }
                }
            } else {
                SuggestionRow(
                    if (looksLikeUrl(query)) Icons.Outlined.Public else Icons.Outlined.Search,
                    query,
                    null,
                    onFill = null,
                ) { onGo(query) }
                history.asSequence()
                    .filter { it.title.contains(query, ignoreCase = true) || it.url.contains(query, ignoreCase = true) }
                    .take(5)
                    .toList()
                    .forEach { entry ->
                        val term = searchTermOf(entry.url)
                        val target = term ?: entry.url
                        SuggestionRow(
                            Icons.Outlined.History,
                            term ?: entry.title.ifBlank { BrowserViewModel.hostLabel(entry.url) },
                            if (term == null) entry.url else null,
                            onFill = { fill(target) },
                        ) { onGo(target) }
                    }
                suggestions.filter { !it.equals(query, ignoreCase = true) }.take(6).forEach { suggestion ->
                    SuggestionRow(Icons.Outlined.Search, suggestion, null, onFill = { fill(suggestion) }) { onGo(suggestion) }
                }
            }
        }
    }
}

@Composable
private fun CurrentPage(
    context: Context,
    url: String,
    title: String,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(SoftShape)
            .background(SurfaceElevated)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SiteIcon(url, 24)
        Spacer12()
        Column(Modifier.weight(1f)) {
            Text(
                title.ifBlank { BrowserViewModel.hostLabel(url) },
                color = TextPrimary,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(url, color = Violet400, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Action(Icons.Outlined.Share, "Share") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
            runCatching { context.startActivity(Intent.createChooser(send, null)) }
        }
        Action(Icons.Outlined.ContentCopy, "Copy link") {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("url", url))
            Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
        }
        Action(Icons.Outlined.Edit, "Edit address", onEdit)
    }
}

@Composable
private fun SiteTile(site: Site, onClick: () -> Unit) {
    Column(
        Modifier.width(84.dp).clip(SoftShape).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(52.dp).clip(SoftShape).background(SurfaceElevated), contentAlignment = Alignment.Center) {
            SiteIcon(site.url, 24)
        }
        Text(
            site.label,
            color = TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/** The site's logo over its first letter, which stays when there is no logo. */
@Composable
private fun SiteIcon(url: String, size: Int) {
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        var loaded by remember(url) { mutableStateOf(false) }
        if (!loaded) {
            Text(
                BrowserViewModel.hostLabel(url).removePrefix("www.").take(1).uppercase(),
                color = TextSecondary,
                fontSize = (size * 0.6f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
        AsyncImage(
            model = BrowserViewModel.faviconUrl(url, 128),
            contentDescription = null,
            modifier = Modifier.size(size.dp).clip(SoftShape),
            onSuccess = { loaded = true },
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        color = TextSecondary,
        fontSize = 13.sp,
        modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 8.dp),
    )
}

@Composable
private fun SuggestionRow(
    icon: ImageVector,
    text: String,
    detail: String?,
    onFill: (() -> Unit)?,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(SoftShape)
            .background(SurfaceElevated)
            .clickable(onClick = onClick)
            .height(52.dp)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        Spacer12()
        Column(Modifier.weight(1f)) {
            Text(text, color = TextPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onFill != null) Action(Icons.Outlined.NorthWest, "Put in the address bar", onFill)
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, tint = TextSecondary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Spacer12() {
    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
}
