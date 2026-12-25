package com.vgallery.app.ui.browser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.download.BrowserBookmark
import com.vgallery.app.data.download.BrowserHistoryEntry
import com.vgallery.app.data.download.BrowserHomeShortcut
import com.vgallery.app.data.download.SavedPage
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadFileNames
import com.vgallery.app.data.download.DownloadRepository
import com.vgallery.app.data.download.DownloadRequest
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.GalleryAlbumCrawler
import com.vgallery.app.data.download.MegaNzPublic
import com.vgallery.app.data.download.PendingDownloadConfirm
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import com.vgallery.app.data.download.SocialDownloader
import com.vgallery.app.data.download.SocialOption
import com.vgallery.app.data.download.SocialVideo
import com.vgallery.app.data.download.isSocialVideoPage
import com.vgallery.app.data.download.isSocialVideoUrl
import javax.inject.Inject

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = BrowserViewModel.DEFAULT_HOME_URL,
    val title: String = "New tab",
    val muted: Boolean = false,
    /** Absolute path to a JPEG preview captured for the tab switcher, if any. */
    val previewPath: String? = null,
    /** Shown as a desktop site. Kept per tab, so switching tabs never mixes the two up. */
    val desktop: Boolean = false,
    /** Load now although it is not on screen (a link opened behind the current page). */
    val loadInBackground: Boolean = false,
)

/** Tabs just closed, with their old positions, while Undo is still offered. */
data class ClosedTabs(
    val tabs: List<IndexedValue<BrowserTab>>,
    /** The tab that was on screen, when it is one of [tabs]. */
    val activeTabId: String? = null,
    /** The blank tab that took over because every tab was closed. */
    val placeholderId: String? = null,
)

/** [current] with the [closed] tabs back where they were. */
internal fun reopenTabs(current: List<BrowserTab>, closed: ClosedTabs): List<BrowserTab> {
    val tabs = current
        .filterNot { it.id == closed.placeholderId && BrowserViewModel.isNewTabPage(it.url) }
        .toMutableList()
    closed.tabs.sortedBy { it.index }.forEach { (index, tab) ->
        tabs.add(index.coerceAtMost(tabs.size), tab)
    }
    return tabs
}

data class BrowserUiState(
    val tabs: List<BrowserTab>,
    val activeTabId: String,
    val addressBar: String = BrowserViewModel.DEFAULT_HOME_URL,
    val pageTitle: String = "",
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isLoading: Boolean = false,
    val adBlockEnabled: Boolean = true,
    val showTabSwitcher: Boolean = false,
    val closedTabs: ClosedTabs? = null,
    val pendingLoadUrl: String? = null,
    /** Short one-shot status line (bookmark saved, etc.). */
    val statusToast: String? = null,
    val downloadQueuedMessage: String? = null,
    val pendingDownload: PendingDownloadConfirm? = null,
    val showFindInPage: Boolean = false,
    val findQuery: String = "",
    val showBookmarks: Boolean = false,
    val bookmarks: List<BrowserBookmark> = emptyList(),
    /** New-tab page shortcut tiles (editable). */
    val homeShortcuts: List<BrowserHomeShortcut> = emptyList(),
    val showHistory: Boolean = false,
    val history: List<BrowserHistoryEntry> = emptyList(),
    val showClearDataDialog: Boolean = false,
    val readerMode: Boolean = false,
    val adBlockExceptions: Set<String> = emptySet(),
    val activeDownloadCount: Int = 0,
    val showSavedPages: Boolean = false,
    val savedPages: List<SavedPage> = emptyList(),
    val popupHosts: Set<String> = emptySet(),
    val showPopupSitesManager: Boolean = false,
    val popupSession: BrowserPopupSession? = null,
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val showSearchEnginePicker: Boolean = false,
) {
    val desktopSite: Boolean get() = tabs.any { it.id == activeTabId && it.desktop }
}

data class BrowserPopupSession(
    val url: String = "",
    val title: String = "",
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

private fun initialBrowserState(): BrowserUiState {
    val tab = BrowserTab()
    return BrowserUiState(
        tabs = listOf(tab),
        activeTabId = tab.id,
        addressBar = tab.url,
        pageTitle = tab.title,
        pendingLoadUrl = tab.url,
    )
}

private const val RUNNING_KEY = "browser_running"

/**
 * Puts last session's tabs before the ones open now. The browser starts on a new tab; only an app
 * that Android dropped from memory while the user was away ([returning]) goes back to its page.
 */
internal fun BrowserUiState.withLastSession(
    saved: SavedSession,
    returning: Boolean,
    wantsDesktop: (String) -> Boolean,
): BrowserUiState {
    val restored = saved.tabs.map {
        BrowserTab(
            url = it.url,
            title = it.title.ifBlank { BrowserViewModel.hostLabel(it.url) },
            muted = it.muted,
            desktop = wantsDesktop(it.url),
        )
    }
    val untouched = tabs.size == 1 && BrowserViewModel.isNewTabPage(tabs[0].url)
    val active = restored.getOrNull(saved.activeIndex)
    if (!returning || !untouched || active == null) return copy(tabs = restored + tabs)
    return copy(
        tabs = restored,
        activeTabId = active.id,
        addressBar = active.url,
        pageTitle = active.title,
        // The active tab's WebView is created with tab.url; nothing else to load.
        pendingLoadUrl = null,
    )
}

@OptIn(FlowPreview::class)
@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val social: SocialDownloader,
    private val downloadRepository: DownloadRepository,
    private val preferences: AppPreferences,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val _uiState = MutableStateFlow(initialBrowserState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    /** Apart from [uiState]: it ticks many times per load, and only the progress line needs it. */
    private val _loadProgress = MutableStateFlow(0)
    val loadProgress: StateFlow<Int> = _loadProgress.asStateFlow()

    /** Sites the user switched to desktop, kept in step with the saved preference. */
    private var desktopHosts: Set<String> = emptySet()

    private fun wantsDesktop(url: String) = desktopPreferredFor(url, desktopHosts)

    init {
        viewModelScope.launch {
            preferences.desktopSiteHosts.collect { desktopHosts = it }
        }
        viewModelScope.launch {
            preferences.browserAdBlockEnabled.collect { enabled ->
                _uiState.update { it.copy(adBlockEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            preferences.adBlockExceptions.collect { hosts ->
                _uiState.update { it.copy(adBlockExceptions = hosts) }
            }
        }
        viewModelScope.launch {
            // Every saved preference re-emits all of them; decode only a list that changed, and
            // off the main thread.
            preferences.browserBookmarksJson.distinctUntilChanged()
                .map(::decodeBookmarks).flowOn(Dispatchers.Default)
                .collect { list -> _uiState.update { it.copy(bookmarks = list) } }
        }
        viewModelScope.launch {
            preferences.browserHomeShortcutsJson.distinctUntilChanged().collect { json ->
                if (json == null) {
                    val seeded = defaultHomeShortcuts()
                    preferences.setBrowserHomeShortcutsJson(encodeHomeShortcuts(seeded))
                    _uiState.update { it.copy(homeShortcuts = seeded) }
                } else {
                    _uiState.update { it.copy(homeShortcuts = decodeHomeShortcuts(json)) }
                }
            }
        }
        viewModelScope.launch {
            preferences.browserHistoryJson.distinctUntilChanged()
                .map(::decodeHistory).flowOn(Dispatchers.Default)
                .collect { list -> _uiState.update { it.copy(history = list) } }
        }
        viewModelScope.launch {
            preferences.browserSavedPagesJson.distinctUntilChanged()
                .map(::decodeSavedPages).flowOn(Dispatchers.Default)
                .collect { list -> _uiState.update { it.copy(savedPages = list) } }
        }
        viewModelScope.launch {
            preferences.popupSiteHosts.collect { hosts ->
                _uiState.update { it.copy(popupHosts = hosts) }
            }
        }
        viewModelScope.launch {
            downloadRepository.items.collect { items ->
                val active = items.count {
                    it.status == DownloadStatus.QUEUED ||
                        it.status == DownloadStatus.RUNNING ||
                        it.status == DownloadStatus.PAUSED
                }
                _uiState.update { it.copy(activeDownloadCount = active) }
            }
        }
        viewModelScope.launch {
            preferences.browserSearchEngine.collect { id ->
                val engine = SearchEngine.fromId(id)
                activeSearchEngine = engine
                _uiState.update { it.copy(searchEngine = engine) }
            }
        }
        // Set only when Android itself dropped the app from memory; closing the app clears it.
        val returning = savedState.get<Boolean>(RUNNING_KEY) == true
        savedState[RUNNING_KEY] = true
        // Bring back last session's tabs.
        viewModelScope.launch {
            val saved = SavedSession.parse(preferences.browserSessionJson.first())
            if (saved != null) {
                desktopHosts = preferences.desktopSiteHosts.first()
                _uiState.update { it.withLastSession(saved, returning, ::wantsDesktop) }
            }
            // Save the open tabs whenever they settle, so a restart (or a killed app) keeps them.
            _uiState
                .map { state -> sessionOf(state) }
                .distinctUntilChanged()
                .debounce(SESSION_SAVE_DEBOUNCE_MS)
                .collect { session ->
                    preferences.setBrowserSessionJson(session?.toJson().orEmpty())
                }
        }
        // Desktop UA is applied only when the user toggles it or commits a new address —
        // auto-flipping UA on every in-page navigation breaks WebView history / back.
    }

    private fun sessionOf(state: BrowserUiState): SavedSession? {
        val tabs = state.tabs.filter { SavedSession.isRestorable(it.url) }
        if (tabs.isEmpty()) return null
        val active = tabs.indexOfFirst { it.id == state.activeTabId }
        return SavedSession(tabs.map { SavedTab(it.url, it.title, it.muted) }, active)
    }

    fun setSearchEngine(engine: SearchEngine) {
        activeSearchEngine = engine
        _uiState.update { it.copy(searchEngine = engine, showSearchEnginePicker = false) }
        viewModelScope.launch { preferences.setBrowserSearchEngine(engine.id) }
    }

    fun setShowSearchEnginePicker(show: Boolean) {
        _uiState.update { it.copy(showSearchEnginePicker = show) }
    }

    /** Apply remembered desktop preference for a host without mutating mid-navigation state. */
    fun desktopPreferredFor(url: String, hosts: Set<String>): Boolean {
        val host = hostOf(url)
        return host.isNotBlank() && hosts.any { host == it || host.endsWith(".$it") }
    }

    fun onAddressBarChange(value: String) {
        _uiState.update { it.copy(addressBar = value) }
    }

    fun resolveLoadUrl(): String = normalizeUrl(_uiState.value.addressBar)

    fun commitAddressAndLoad() {
        val url = resolveLoadUrl()
        viewModelScope.launch {
            val hosts = preferences.desktopSiteHosts.first()
            val desktop = desktopPreferredFor(url, hosts)
            _uiState.update { state ->
                state.copy(
                    addressBar = url,
                    pendingLoadUrl = url,
                    readerMode = false,
                    tabs = state.tabs.map { tab ->
                        if (tab.id == state.activeTabId) tab.copy(url = url, desktop = desktop) else tab
                    },
                )
            }
        }
    }

    fun onUserNavigated(url: String?) {
        val display = url?.takeIf { it.isNotBlank() && url != "about:blank" } ?: return
        _uiState.update { state ->
            state.copy(
                addressBar = display,
                readerMode = false,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(url = display) else tab
                },
            )
        }
    }

    /** Record a finished page visit (Chrome-style: same URL bubbles to top). */
    fun recordHistoryVisit(url: String?, title: String?) {
        val u = url?.trim()?.takeIf { it.isNotBlank() } ?: return
        if (u == "about:blank" || u.startsWith("about:") || u.startsWith("data:")) return
        val now = System.currentTimeMillis()
        val label = title?.trim()?.takeIf { it.isNotBlank() } ?: hostLabel(u)
        val existingId = _uiState.value.history.firstOrNull { it.url == u }?.id
        val entry = BrowserHistoryEntry(
            id = existingId ?: UUID.randomUUID().toString(),
            title = label,
            url = u,
            visitedAt = now,
        )
        val next = (listOf(entry) + _uiState.value.history.filterNot { it.url == u })
            .take(MAX_HISTORY)
        persistHistory(next)
    }

    fun onAddressCommitted(url: String?) {
        val display = url?.takeIf { it.isNotBlank() } ?: return
        _uiState.update { state ->
            state.copy(
                addressBar = display,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(url = display) else tab
                },
            )
        }
    }

    fun onTitleChanged(title: String?) {
        _uiState.update { state ->
            val onNtp = isNewTabPage(state.addressBar)
            val t = when {
                onNtp -> "New tab"
                else -> title?.trim().orEmpty().ifBlank {
                    hostLabel(state.tabs.firstOrNull { it.id == state.activeTabId }?.url.orEmpty())
                }
            }
            state.copy(
                pageTitle = t,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(title = t) else tab
                },
            )
        }
    }

    fun onLoadingChanged(loading: Boolean) {
        _loadProgress.value = if (loading) _loadProgress.value.coerceAtLeast(1) else 0
        _uiState.update { it.copy(isLoading = loading) }
    }

    fun onProgressChanged(progress: Int) {
        _loadProgress.value = progress.coerceIn(0, 100)
        _uiState.update { it.copy(isLoading = progress < 100) }
    }

    fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {
        _uiState.update { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    fun setDesktopSite(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { if (it.id == state.activeTabId) it.copy(desktop = enabled) else it },
            )
        }
        persistDesktopHost(enabled)
    }

    fun toggleDesktopForCurrentHost() {
        val enabled = !_uiState.value.desktopSite
        setDesktopSite(enabled)
    }

    private fun persistDesktopHost(enabled: Boolean) {
        val host = hostOf(_uiState.value.addressBar)
        if (host.isBlank()) return
        viewModelScope.launch {
            // first(), not collect: this is a one-shot edit, and a collector would stay
            // subscribed to DataStore for the life of the ViewModel.
            val existing = preferences.desktopSiteHosts.first()
            val next = if (enabled) {
                existing + host
            } else {
                existing.filterNot { host == it || host.endsWith(".$it") }.toSet()
            }
            preferences.setDesktopSiteHosts(next)
        }
    }

    fun toggleAdBlock() {
        val next = !_uiState.value.adBlockEnabled
        _uiState.update {
            it.copy(
                adBlockEnabled = next,
                statusToast = if (next) "Ad blocker on" else "Ad blocker off",
            )
        }
        viewModelScope.launch { preferences.setBrowserAdBlockEnabled(next) }
    }

    /** Background tab navigated — update that tab's url/title without stealing the omnibox. */
    fun onTabNavigated(tabId: String, url: String?, title: String?) {
        val display = url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: return
        val label = title?.trim()?.takeIf { it.isNotBlank() }
        _uiState.update { state ->
            val isActive = tabId == state.activeTabId
            state.copy(
                addressBar = if (isActive) display else state.addressBar,
                pageTitle = if (isActive) (label ?: state.pageTitle) else state.pageTitle,
                tabs = state.tabs.map { tab ->
                    if (tab.id != tabId) tab
                    else tab.copy(
                        url = display,
                        title = label ?: tab.title,
                    )
                },
            )
        }
    }

    fun toggleAdBlockExceptionForCurrentHost() {
        val host = hostOf(_uiState.value.addressBar)
        if (host.isBlank()) return
        viewModelScope.launch {
            // first(), not collect: one edit, not a subscription that outlives it.
            val existing = preferences.adBlockExceptions.first()
            val next = if (existing.any { host == it || host.endsWith(".$it") }) {
                existing.filterNot { host == it || host.endsWith(".$it") }.toSet()
            } else {
                existing + host
            }
            preferences.setAdBlockExceptions(next)
        }
    }

    fun currentHostHasAdBlockException(): Boolean {
        val host = hostOf(_uiState.value.addressBar)
        val ex = _uiState.value.adBlockExceptions
        return host.isNotBlank() && ex.any { host == it || host.endsWith(".$it") }
    }

    fun currentPageUrl(): String = _uiState.value.addressBar

    fun consumePendingLoad(): String? {
        val url = _uiState.value.pendingLoadUrl ?: return null
        _uiState.update { it.copy(pendingLoadUrl = null) }
        return url
    }

    fun openTabSwitcher() {
        _uiState.update { it.copy(showTabSwitcher = true) }
    }

    fun closeTabSwitcher() {
        _uiState.update { it.copy(showTabSwitcher = false) }
    }

    fun newTab() {
        val tab = BrowserTab()
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs + tab,
                activeTabId = tab.id,
                addressBar = tab.url,
                pageTitle = tab.title,
                canGoBack = false,
                canGoForward = false,
                pendingLoadUrl = tab.url,
                showTabSwitcher = false,
                showFindInPage = false,
                readerMode = false,
            )
        }
    }

    /** Close every tab and open a fresh new-tab page (Chrome “Close all tabs”). */
    fun closeAllTabs() = closeTabs(_uiState.value.tabs.map { it.id }.toSet())

    fun goHome() {
        onAddressBarChange(DEFAULT_HOME_URL)
        commitAddressAndLoad()
    }

    fun openShortcut(url: String) {
        onAddressBarChange(url)
        commitAddressAndLoad()
    }

    /** Pin a site on the new-tab page (max [MAX_HOME_SHORTCUTS]). */
    fun addHomeShortcut(rawUrl: String, titleHint: String? = null) {
        val url = normalizeUrl(rawUrl.trim())
        if (isNewTabPage(url) || !url.startsWith("http", ignoreCase = true)) {
            _uiState.update { it.copy(statusToast = "Enter a valid website URL") }
            return
        }
        val existing = _uiState.value.homeShortcuts
        if (existing.any { it.url.equals(url, ignoreCase = true) }) {
            _uiState.update { it.copy(statusToast = "Shortcut already added") }
            return
        }
        if (existing.size >= MAX_HOME_SHORTCUTS) {
            _uiState.update { it.copy(statusToast = "Maximum $MAX_HOME_SHORTCUTS shortcuts") }
            return
        }
        val title = titleHint?.trim()?.takeIf { it.isNotBlank() } ?: hostLabel(url)
        val next = existing + BrowserHomeShortcut(
            id = UUID.randomUUID().toString(),
            title = title,
            url = url,
        )
        persistHomeShortcuts(next)
        _uiState.update { it.copy(statusToast = "Shortcut added") }
    }

    fun removeHomeShortcut(id: String) {
        val next = _uiState.value.homeShortcuts.filterNot { it.id == id }
        persistHomeShortcuts(next)
        _uiState.update { it.copy(statusToast = "Shortcut removed") }
    }

    private fun persistHomeShortcuts(list: List<BrowserHomeShortcut>) {
        _uiState.update { it.copy(homeShortcuts = list) }
        viewModelScope.launch {
            preferences.setBrowserHomeShortcutsJson(encodeHomeShortcuts(list))
        }
    }

    fun selectTab(id: String) {
        val state = _uiState.value
        val tab = state.tabs.find { it.id == id } ?: return
        if (tab.id == state.activeTabId) {
            _uiState.update { it.copy(showTabSwitcher = false) }
            return
        }
        // Do NOT set pendingLoadUrl — each tab keeps its own WebView so switching
        // must not reload. Address/title come from the tab model (updated as it navigates).
        _uiState.update {
            it.copy(
                activeTabId = tab.id,
                addressBar = tab.url,
                pageTitle = tab.title,
                canGoBack = false,
                canGoForward = false,
                pendingLoadUrl = null,
                showTabSwitcher = false,
                showFindInPage = false,
                readerMode = false,
            )
        }
    }

    fun closeTab(id: String) = closeTabs(setOf(id))

    private fun closeTabs(ids: Set<String>) {
        val state = _uiState.value
        val closing = state.tabs.withIndex().filter { it.value.id in ids }
        if (closing.isEmpty()) return
        // Only the latest close can be undone.
        state.closedTabs?.let(::deletePreviews)
        val remaining = state.tabs.filterNot { it.id in ids }
        val blank = if (remaining.isEmpty()) BrowserTab() else null
        val wasActive = state.activeTabId in ids
        val next = when {
            blank != null -> blank
            wasActive -> remaining[(closing.first().index - 1).coerceAtLeast(0)]
            else -> remaining.first { it.id == state.activeTabId }
        }
        val closed = ClosedTabs(
            tabs = closing,
            activeTabId = state.activeTabId.takeIf { wasActive },
            placeholderId = blank?.id,
        )
        // Switching to an existing tab must not force loadUrl — its WebView stays alive.
        _uiState.update {
            it.copy(
                tabs = blank?.let(::listOf) ?: remaining,
                activeTabId = next.id,
                addressBar = next.url,
                pageTitle = next.title,
                pendingLoadUrl = null,
                showTabSwitcher = blank == null && it.showTabSwitcher,
                readerMode = it.readerMode && !wasActive,
                // A blank tab is not worth an Undo.
                closedTabs = closed.takeIf { closing.any { tab -> !isNewTabPage(tab.value.url) } },
            )
        }
    }

    fun undoCloseTabs() {
        _uiState.update { state ->
            val closed = state.closedTabs ?: return@update state
            val tabs = reopenTabs(state.tabs, closed)
            val active = tabs.firstOrNull { it.id == (closed.activeTabId ?: state.activeTabId) } ?: tabs.first()
            state.copy(
                tabs = tabs,
                activeTabId = active.id,
                addressBar = active.url,
                pageTitle = active.title,
                pendingLoadUrl = null,
                closedTabs = null,
            )
        }
    }

    /** The Undo offer for [closed] is over. */
    fun forgetClosedTabs(closed: ClosedTabs) {
        if (_uiState.value.closedTabs !== closed) return
        deletePreviews(closed)
        _uiState.update { it.copy(closedTabs = null) }
    }

    private fun deletePreviews(closed: ClosedTabs) {
        closed.tabs.forEach { (_, tab) -> tab.previewPath?.let { runCatching { File(it).delete() } } }
    }

    fun setTabPreview(tabId: String, previewPath: String?) {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id != tabId) tab
                    else {
                        if (tab.previewPath != null && tab.previewPath != previewPath) {
                            runCatching { File(tab.previewPath).delete() }
                        }
                        tab.copy(previewPath = previewPath)
                    }
                },
            )
        }
    }

    fun toggleMuteActiveTab() {
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(muted = !tab.muted) else tab
                },
            )
        }
    }

    fun isActiveTabMuted(): Boolean =
        _uiState.value.tabs.firstOrNull { it.id == _uiState.value.activeTabId }?.muted == true

    fun toggleReaderMode() {
        _uiState.update { it.copy(readerMode = !it.readerMode) }
    }

    fun exitReaderMode() {
        if (_uiState.value.readerMode) {
            _uiState.update { it.copy(readerMode = false) }
        }
    }

    fun setFindInPage(show: Boolean) {
        _uiState.update { it.copy(showFindInPage = show, findQuery = if (show) it.findQuery else "") }
    }

    fun setFindQuery(query: String) {
        _uiState.update { it.copy(findQuery = query) }
    }

    fun setShowBookmarks(show: Boolean) {
        _uiState.update { it.copy(showBookmarks = show) }
    }

    fun setShowSavedPages(show: Boolean) {
        _uiState.update { it.copy(showSavedPages = show) }
    }

    fun setShowHistory(show: Boolean) {
        _uiState.update { it.copy(showHistory = show) }
    }

    fun setShowPopupSitesManager(show: Boolean) {
        _uiState.update { it.copy(showPopupSitesManager = show) }
    }

    fun setShowClearDataDialog(show: Boolean) {
        _uiState.update { it.copy(showClearDataDialog = show) }
    }

    fun openHistoryEntry(url: String) {
        _uiState.update { state ->
            state.copy(
                addressBar = url,
                pendingLoadUrl = url,
                showHistory = false,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(url = url, desktop = wantsDesktop(url)) else tab
                },
            )
        }
    }

    fun removeHistoryEntry(id: String) {
        persistHistory(_uiState.value.history.filterNot { it.id == id })
    }

    fun clearHistoryOnly() {
        persistHistory(emptyList())
    }

    fun isCurrentBookmarked(): Boolean =
        _uiState.value.let { state -> state.bookmarks.any { it.url == state.addressBar } }

    /** The star: saves the page, or removes it when it is already saved. */
    fun toggleBookmarkCurrent() {
        val state = _uiState.value
        val url = state.addressBar
        if (url.isBlank() || isNewTabPage(url)) return
        if (state.bookmarks.any { it.url == url }) {
            persistBookmarks(state.bookmarks.filterNot { it.url == url })
            _uiState.update { it.copy(statusToast = "Bookmark removed") }
            return
        }
        val bookmark = BrowserBookmark(
            id = UUID.randomUUID().toString(),
            title = state.pageTitle.ifBlank { hostLabel(url) },
            url = url,
        )
        val next = (listOf(bookmark) + state.bookmarks.filterNot { it.url == url }).take(100)
        persistBookmarks(next)
        _uiState.update { it.copy(statusToast = "Bookmark saved") }
    }

    fun clearStatusToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun showStatusToast(message: String) {
        _uiState.update { it.copy(statusToast = message) }
    }

    fun removeBookmark(id: String) {
        persistBookmarks(_uiState.value.bookmarks.filterNot { it.id == id })
    }

    fun openBookmark(url: String) {
        _uiState.update { state ->
            state.copy(
                addressBar = url,
                pendingLoadUrl = url,
                showBookmarks = false,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(url = url, desktop = wantsDesktop(url)) else tab
                },
            )
        }
    }

    fun savePage(title: String, url: String, archivePath: String?) {
        if (url.isBlank()) return
        val page = SavedPage(
            id = UUID.randomUUID().toString(),
            title = title.ifBlank { hostLabel(url) },
            url = url,
            archivePath = archivePath?.takeIf { it.isNotBlank() },
        )
        val next = (listOf(page) + _uiState.value.savedPages.filterNot { it.url == url })
            .take(MAX_SAVED_PAGES)
        persistSavedPages(next)
        _uiState.update { it.copy(statusToast = "Page saved") }
    }

    fun removeSavedPage(id: String) {
        val removed = _uiState.value.savedPages.find { it.id == id }
        removed?.archivePath?.let { path -> runCatching { File(path).delete() } }
        persistSavedPages(_uiState.value.savedPages.filterNot { it.id == id })
    }

    fun openSavedPage(page: SavedPage) {
        val archive = page.archivePath
        val loadUrl = if (archive != null && File(archive).isFile) {
            Uri.fromFile(File(archive)).toString()
        } else {
            page.url
        }
        _uiState.update { state ->
            state.copy(
                addressBar = loadUrl,
                pendingLoadUrl = loadUrl,
                showSavedPages = false,
                tabs = state.tabs.map { tab ->
                    if (tab.id == state.activeTabId) tab.copy(url = loadUrl) else tab
                },
            )
        }
    }

    private fun persistSavedPages(list: List<SavedPage>) {
        _uiState.update { it.copy(savedPages = list) }
        viewModelScope.launch {
            preferences.setBrowserSavedPagesJson(encodeSavedPages(list))
        }
    }

    fun hostInPopupList(host: String, hosts: Set<String> = _uiState.value.popupHosts): Boolean =
        host.isNotBlank() && hosts.any { host == it || host.endsWith(".$it") }

    fun shouldOpenInPopup(parentUrl: String, linkUrl: String? = null): Boolean {
        val hosts = _uiState.value.popupHosts
        if (hostInPopupList(hostOf(parentUrl), hosts)) return true
        val linkHost = linkUrl?.let { hostOf(it) }.orEmpty()
        return hostInPopupList(linkHost, hosts)
    }

    fun currentHostUsesPopup(): Boolean =
        hostInPopupList(hostOf(_uiState.value.addressBar))

    fun togglePopupForCurrentHost() {
        val host = hostOf(_uiState.value.addressBar)
        if (host.isBlank()) return
        viewModelScope.launch {
            // first(), not collect: one edit, not a subscription that outlives it.
            val existing = preferences.popupSiteHosts.first()
            val next = if (hostInPopupList(host, existing)) {
                existing.filterNot { host == it || host.endsWith(".$it") }.toSet()
            } else {
                existing + host
            }
            preferences.setPopupSiteHosts(next)
        }
    }

    fun removePopupHost(host: String) {
        viewModelScope.launch {
            val existing = preferences.popupSiteHosts.first()
            preferences.setPopupSiteHosts(existing - host)
        }
    }

    fun openPopupSession() {
        _uiState.update {
            it.copy(popupSession = BrowserPopupSession(canGoBack = false, canGoForward = false))
        }
    }

    fun closePopupSession() {
        _uiState.update { it.copy(popupSession = null) }
    }

    fun updatePopupSession(
        url: String? = null,
        title: String? = null,
        canGoBack: Boolean? = null,
        canGoForward: Boolean? = null,
    ) {
        _uiState.update { state ->
            val current = state.popupSession ?: return@update state
            state.copy(
                popupSession = current.copy(
                    url = url ?: current.url,
                    title = title ?: current.title,
                    canGoBack = canGoBack ?: current.canGoBack,
                    canGoForward = canGoForward ?: current.canGoForward,
                ),
            )
        }
    }

    /**
     * @param switchToTab when false (e.g. open-from-popup), the new tab is created in the
     * background and the current page / popup stay as they are.
     */
    fun newTabWithUrl(url: String, switchToTab: Boolean = true) {
        val normalized = normalizeUrl(url)
        val tab = BrowserTab(
            url = normalized,
            title = hostLabel(normalized),
            desktop = wantsDesktop(normalized),
            loadInBackground = !switchToTab,
        )
        _uiState.update { state ->
            if (!switchToTab) {
                state.copy(
                    tabs = state.tabs + tab,
                    showTabSwitcher = false,
                )
            } else {
                state.copy(
                    tabs = state.tabs + tab,
                    activeTabId = tab.id,
                    addressBar = normalized,
                    pageTitle = tab.title,
                    canGoBack = false,
                    canGoForward = false,
                    // The tab's WebView is created with tab.url; a pending load would be a second one.
                    pendingLoadUrl = null,
                    showTabSwitcher = false,
                    showFindInPage = false,
                    readerMode = false,
                )
            }
        }
    }

    private fun persistBookmarks(list: List<BrowserBookmark>) {
        _uiState.update { it.copy(bookmarks = list) }
        viewModelScope.launch {
            preferences.setBrowserBookmarksJson(encodeBookmarks(list))
        }
    }

    private fun persistHistory(list: List<BrowserHistoryEntry>) {
        _uiState.update { it.copy(history = list) }
        viewModelScope.launch {
            preferences.setBrowserHistoryJson(encodeHistory(list))
        }
    }

    fun promptDownload(
        url: String,
        suggestedFileName: String?,
        mimeType: String?,
        userAgent: String?,
        contentDisposition: String?,
        cookies: String?,
        referer: String? = null,
        contentLength: Long = -1L,
    ) {
        if (url.trim().startsWith("magnet:", ignoreCase = true)) {
            _uiState.update {
                it.copy(downloadQueuedMessage = "Torrent / magnet links are not supported")
            }
            return
        }
        val fileName = DownloadFileNames.resolve(
            url = url,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            suggested = suggestedFileName,
        )
        _uiState.update {
            it.copy(
                pendingDownload = PendingDownloadConfirm(
                    url = url,
                    fileName = fileName,
                    mimeType = mimeType,
                    contentLength = contentLength,
                    userAgent = userAgent,
                    cookies = cookies,
                    referer = referer?.takeIf { r -> r.isNotBlank() } ?: _uiState.value.addressBar,
                ),
            )
        }
    }

    fun confirmPendingDownload(fileNameOverride: String? = null, allowDuplicate: Boolean = false) {
        val pending = _uiState.value.pendingDownload ?: return
        downloadRepository.enqueue(
            DownloadRequest(
                url = pending.url,
                fileName = fileNameOverride?.takeIf { it.isNotBlank() } ?: pending.fileName,
                mimeType = pending.mimeType,
                userAgent = pending.userAgent,
                cookies = pending.cookies,
                referer = pending.referer,
            ),
            allowDuplicate = allowDuplicate,
        )
        _uiState.update {
            it.copy(
                pendingDownload = null,
                downloadQueuedMessage = "Download added",
            )
        }
    }

    fun dismissPendingDownload() {
        _uiState.update { it.copy(pendingDownload = null) }
    }

    fun onDownloadRequestedWithCookies(
        url: String,
        suggestedFileName: String?,
        mimeType: String?,
        userAgent: String?,
        contentDisposition: String?,
        cookies: String?,
        referer: String? = null,
        contentLength: Long = -1L,
    ) {
        promptDownload(
            url = url,
            suggestedFileName = suggestedFileName,
            mimeType = mimeType,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            cookies = cookies,
            referer = referer,
            contentLength = contentLength,
        )
    }

    /**
     * Multi-file gallery / creator post: crawl originals into Downloads/VGallery/<title>/.
     * Used when the browser Grab button is pressed on a supported album URL.
     */
    fun enqueueGalleryAlbum(rawUrl: String) {
        val url = rawUrl.trim()
        if (url.isEmpty() || !GalleryAlbumCrawler.isGalleryAlbumUrl(url)) {
            showStatusToast("Not a gallery album link")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(statusToast = "Grabbing gallery album…")
            }
            try {
                val pageUrl = GalleryAlbumCrawler.normalizeGalleryUrl(url) ?: url
                val cookies = GalleryAlbumCrawler.mergeCookiesFor(url, pageUrl)
                var folder = ""
                var queued = 0
                val album = withContext(Dispatchers.IO) {
                    GalleryAlbumCrawler.crawl(
                        galleryUrl = url,
                        cookies = cookies,
                        userAgent = null,
                        onProgress = { phase, _, _ ->
                            _uiState.update { it.copy(statusToast = phase) }
                        },
                        onMeta = { title, _ -> folder = title },
                        onFile = { file ->
                            if (!GalleryAlbumCrawler.isArchiveUrlOrName(file.mediaUrl) &&
                                !GalleryAlbumCrawler.isArchiveUrlOrName(file.fileName)
                            ) {
                                val ext = file.fileName.substringAfterLast('.', "")
                                val fileCookies = GalleryAlbumCrawler.mergeCookiesFor(
                                    pageUrl,
                                    file.mediaUrl,
                                    file.pageUrl,
                                )
                                downloadRepository.enqueue(
                                    DownloadRequest(
                                        url = file.mediaUrl,
                                        fileName = file.fileName,
                                        mimeType = file.mimeType.ifBlank {
                                            GalleryAlbumCrawler.mimeForExt(ext)
                                        },
                                        cookies = fileCookies,
                                        referer = file.pageUrl,
                                        category = GalleryAlbumCrawler.categoryForExt(ext),
                                        subfolder = folder.ifBlank { "gallery" },
                                    ),
                                    allowDuplicate = false,
                                )
                                queued++
                            }
                        },
                    )
                }
                if (folder.isBlank()) folder = album.title
                if (queued == 0 && album.files.isEmpty()) {
                    showStatusToast("No media found on this post")
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        downloadQueuedMessage =
                            "Queued $queued files → ${folder.ifBlank { album.title }}",
                        statusToast = null,
                    )
                }
            } catch (e: Exception) {
                showStatusToast("Gallery failed: ${e.message ?: "error"}")
            }
        }
    }

    /**
     * Enqueues selected Media Grabber items as original/raw downloads (no recompress).
     * MEGA file/folder public links are expanded and decrypted via [MegaNzPublic].
     */
    fun enqueueGrabbedMedia(
        items: List<GrabbedMedia>,
        userAgent: String?,
        cookies: String?,
        referer: String?,
    ) {
        if (items.isEmpty()) {
            showStatusToast("Select at least one file")
            return
        }
        viewModelScope.launch {
            var queued = 0
            var megaFiles = 0
            for (item in items) {
                if (GalleryAlbumCrawler.isArchiveUrlOrName(item.url) ||
                    GalleryAlbumCrawler.isArchiveUrlOrName(item.title)
                ) {
                    continue
                }
                when (item.kind) {
                    GrabbedMedia.Kind.MEGA_FILE, GrabbedMedia.Kind.MEGA_FOLDER -> {
                        val resolved = withContext(Dispatchers.IO) {
                            runCatching { MegaNzPublic.resolve(item.url) }
                        }
                        resolved.onSuccess { files ->
                            files.forEach { file ->
                                downloadRepository.enqueue(
                                    DownloadRequest(
                                        url = file.downloadUrl,
                                        fileName = file.name,
                                        mimeType = MegaNzPublic.guessMime(file.name),
                                        userAgent = userAgent,
                                        cookies = cookies,
                                        referer = referer ?: item.url,
                                        category = guessGrabCategory(file.name),
                                        megaKeyB64 = MegaNzPublic.fileKeyToB64(file.fileKey),
                                        contentLength = file.size,
                                    ),
                                    allowDuplicate = false,
                                )
                                megaFiles++
                                queued++
                            }
                        }.onFailure { err ->
                            _uiState.update {
                                it.copy(
                                    statusToast = "MEGA: ${err.message ?: "failed"}",
                                )
                            }
                        }
                    }
                    else -> {
                        // Exact URL bytes → Downloads/VGallery (never Images/Video collections
                        // that OEMs sometimes re-encode). Mime is metadata only.
                        downloadRepository.enqueue(
                            DownloadRequest(
                                url = item.url,
                                fileName = item.title.takeIf { it.isNotBlank() && !it.contains('/') },
                                mimeType = mimeForGrab(item),
                                userAgent = userAgent,
                                cookies = cookies,
                                referer = referer,
                                category = when (item.kind) {
                                    GrabbedMedia.Kind.VIDEO -> DownloadCategory.VIDEO
                                    GrabbedMedia.Kind.AUDIO -> DownloadCategory.AUDIO
                                    GrabbedMedia.Kind.IMAGE -> DownloadCategory.IMAGE
                                    else -> null
                                },
                                contentLength = item.bytesHint,
                            ),
                            allowDuplicate = false,
                        )
                        queued++
                    }
                }
            }
            _uiState.update {
                it.copy(
                    downloadQueuedMessage = when {
                        megaFiles > 0 && queued == megaFiles ->
                            "Queued $megaFiles MEGA file${if (megaFiles == 1) "" else "s"} (original)"
                        queued > 0 ->
                            "Queued $queued download${if (queued == 1) "" else "s"} (original quality)"
                        else -> "Nothing queued"
                    },
                )
            }
        }
    }

    suspend fun inspectSocial(url: String): SocialVideo = social.inspect(url)

    /** Called as the user browses, so the quality list is ready when they ask for it. */
    fun readAheadSocial(url: String) {
        if (isSocialVideoPage(url)) social.prefetch(url) else if (isSocialVideoUrl(url)) social.warmUp()
    }

    fun enqueueSocial(url: String, video: SocialVideo, option: SocialOption) {
        val name = video.title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60)
        val extension = if (option.isAudio) option.format.substringAfter(':') else "mp4"
        downloadRepository.enqueue(
            DownloadRequest(
                url = url,
                fileName = "$name.$extension",
                category = if (option.isAudio) DownloadCategory.AUDIO else DownloadCategory.VIDEO,
                contentLength = option.sizeBytes,
                format = option.format,
            ),
            // The same video may be wanted again in another quality or as audio.
            allowDuplicate = true,
        )
    }

    private fun mimeForGrab(item: GrabbedMedia): String? {
        val path = item.url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
            path.endsWith(".webm") -> "video/webm"
            path.endsWith(".mkv") -> "video/x-matroska"
            path.endsWith(".mov") -> "video/quicktime"
            path.endsWith(".mp3") -> "audio/mpeg"
            path.endsWith(".m4a") -> "audio/mp4"
            path.endsWith(".flac") -> "audio/flac"
            path.endsWith(".wav") -> "audio/wav"
            path.endsWith(".png") -> "image/png"
            path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
            path.endsWith(".webp") -> "image/webp"
            path.endsWith(".gif") -> "image/gif"
            path.endsWith(".heic") -> "image/heic"
            path.endsWith(".bmp") -> "image/bmp"
            path.endsWith(".tif") || path.endsWith(".tiff") -> "image/tiff"
            item.kind == GrabbedMedia.Kind.VIDEO -> "video/*"
            item.kind == GrabbedMedia.Kind.AUDIO -> "audio/*"
            item.kind == GrabbedMedia.Kind.IMAGE -> "image/*"
            else -> "application/octet-stream"
        }
    }

    private fun guessGrabCategory(name: String): DownloadCategory? {
        val n = name.lowercase()
        return when {
            n.endsWith(".mp4") || n.endsWith(".webm") || n.endsWith(".mkv") ||
                n.endsWith(".mov") || n.endsWith(".m4v") -> DownloadCategory.VIDEO
            n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".flac") ||
                n.endsWith(".wav") || n.endsWith(".aac") || n.endsWith(".ogg") -> DownloadCategory.AUDIO
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") ||
                n.endsWith(".webp") || n.endsWith(".gif") || n.endsWith(".heic") -> DownloadCategory.IMAGE
            else -> null
        }
    }

    fun clearDownloadQueuedMessage() {
        _uiState.update { it.copy(downloadQueuedMessage = null) }
    }

    /**
     * Chrome-style selective clear. Cache wipe needs a live [android.webkit.WebView]
     * and is done by the caller via [onClearCache].
     */
    fun clearBrowsingData(
        clearHistory: Boolean,
        clearCookies: Boolean,
        clearCache: Boolean,
        onClearCache: () -> Unit = {},
    ) {
        if (clearHistory) persistHistory(emptyList())
        if (clearCookies) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            }
        }
        if (clearCache) onClearCache()
        val parts = buildList {
            if (clearHistory) add("history")
            if (clearCookies) add("cookies")
            if (clearCache) add("cache")
        }
        _uiState.update {
            it.copy(
                showClearDataDialog = false,
                downloadQueuedMessage = if (parts.isEmpty()) {
                    "Nothing selected"
                } else {
                    "Cleared ${parts.joinToString(", ")}"
                },
            )
        }
    }

    companion object {
        /** Blank new-tab page (Compose NTP) — avoids Google’s AI / Incognito chrome. */
        const val DEFAULT_HOME_URL = "about:blank"
        private const val MAX_HISTORY = 200
        private const val MAX_SAVED_PAGES = 50
        const val MAX_HOME_SHORTCUTS = 7
        private const val SESSION_SAVE_DEBOUNCE_MS = 1_000L

        fun defaultHomeShortcuts(): List<BrowserHomeShortcut> = listOf(
            BrowserHomeShortcut("def-yt", "YouTube", "https://www.youtube.com/"),
            BrowserHomeShortcut("def-google", "Google", "https://www.google.com/"),
            BrowserHomeShortcut("def-wiki", "Wikipedia", "https://www.wikipedia.org/"),
            BrowserHomeShortcut("def-reddit", "Reddit", "https://www.reddit.com/"),
        )

        fun encodeHomeShortcuts(list: List<BrowserHomeShortcut>): String {
            val arr = JSONArray()
            list.forEach { s ->
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("url", s.url),
                )
            }
            return arr.toString()
        }

        fun decodeHomeShortcuts(json: String): List<BrowserHomeShortcut> = runCatching {
            val arr = JSONArray(json.ifBlank { "[]" })
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        BrowserHomeShortcut(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title").ifBlank { hostLabel(o.optString("url")) },
                            url = o.optString("url"),
                        ),
                    )
                }
            }.filter { it.url.isNotBlank() }.take(MAX_HOME_SHORTCUTS)
        }.getOrElse { emptyList() }

        /** Google's favicon CDN — crisp logos for NTP tiles. */
        fun faviconUrl(pageUrl: String, sizePx: Int = 128): String? {
            val host = hostOf(pageUrl).ifBlank {
                runCatching { Uri.parse(pageUrl).host }.getOrNull().orEmpty()
            }.ifBlank { return null }
            return "https://www.google.com/s2/favicons?domain=$host&sz=$sizePx"
        }

        fun isNewTabPage(url: String?): Boolean {
            val u = url?.trim().orEmpty()
            if (u.isEmpty()) return true
            val lower = u.lowercase()
            return lower == "about:blank" ||
                lower == "chrome://newtab" ||
                lower == "chrome://new-tab-page" ||
                lower.startsWith("about:blank#")
        }

        /** The engine plain-text queries go to; kept in step with the saved preference. */
        @Volatile
        var activeSearchEngine: SearchEngine = SearchEngine.GOOGLE

        fun normalizeUrl(input: String, engine: SearchEngine = activeSearchEngine): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty() || isNewTabPage(trimmed)) return DEFAULT_HOME_URL
            if (trimmed.contains(' ') && !trimmed.contains("://")) {
                return engine.searchUrl(trimmed)
            }
            if (!trimmed.contains("://") && !trimmed.contains('.') && trimmed.any { it.isLetter() }) {
                return engine.searchUrl(trimmed)
            }
            return if (trimmed.contains("://")) trimmed else "https://$trimmed"
        }

        /**
         * Desktop Chrome UA with the same Chrome version as the system WebView,
         * so sites that gate on version don't hang on a stale "Chrome/131".
         */
        fun desktopUserAgent(mobileDefault: String): String {
            val chromeVer = Regex("""Chrome/([\d.]+)""")
                .find(mobileDefault)
                ?.groupValues
                ?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
                ?: "131.0.0.0"
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$chromeVer Safari/537.36"
        }

        fun userAgentFor(webViewDefault: String, desktopSite: Boolean): String =
            if (desktopSite) desktopUserAgent(webViewDefault) else webViewDefault

        /** Forces a desktop viewport + spoofs mobile-only navigator signals that break many sites. */
        val DESKTOP_MODE_JS: String = """
            (function(){
              try {
                var w = 1280;
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) {
                  meta = document.createElement('meta');
                  meta.setAttribute('name','viewport');
                  (document.head || document.documentElement).appendChild(meta);
                }
                meta.setAttribute('content','width='+w+', initial-scale=1, maximum-scale=5, user-scalable=yes');
                try { Object.defineProperty(navigator,'maxTouchPoints',{configurable:true,get:function(){return 0;}}); } catch(e){}
                try { Object.defineProperty(navigator,'platform',{configurable:true,get:function(){return 'Win32';}}); } catch(e){}
                try {
                  if (window.matchMedia) {
                    var orig = window.matchMedia.bind(window);
                    window.matchMedia = function(q){
                      try {
                        if (/pointer:\s*coarse/i.test(q) || /hover:\s*none/i.test(q)) {
                          return {matches:false, media:q, onchange:null, addListener:function(){}, removeListener:function(){}, addEventListener:function(){}, removeEventListener:function(){}, dispatchEvent:function(){return false;}};
                        }
                        if (/pointer:\s*fine/i.test(q) || /hover:\s*hover/i.test(q)) {
                          return {matches:true, media:q, onchange:null, addListener:function(){}, removeListener:function(){}, addEventListener:function(){}, removeEventListener:function(){}, dispatchEvent:function(){return false;}};
                        }
                      } catch(e){}
                      return orig(q);
                    };
                  }
                } catch(e){}
                document.documentElement.style.setProperty('--vg-desktop','1');
              } catch(e){}
            })();
        """.trimIndent()

        val MOBILE_VIEWPORT_JS: String = """
            (function(){
              try {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) {
                  meta = document.createElement('meta');
                  meta.setAttribute('name','viewport');
                  (document.head || document.documentElement).appendChild(meta);
                }
                meta.setAttribute('content','width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes');
              } catch(e){}
            })();
        """.trimIndent()

        fun hostLabel(url: String): String =
            hostOf(url).ifBlank { "New tab" }

        fun hostOf(url: String): String =
            runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                .orEmpty()

        fun encodeBookmarks(list: List<BrowserBookmark>): String {
            val arr = JSONArray()
            list.forEach { b ->
                arr.put(
                    JSONObject()
                        .put("id", b.id)
                        .put("title", b.title)
                        .put("url", b.url)
                        .put("createdAt", b.createdAt),
                )
            }
            return arr.toString()
        }

        fun decodeBookmarks(json: String): List<BrowserBookmark> = runCatching {
            val arr = JSONArray(json.ifBlank { "[]" })
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        BrowserBookmark(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title", "Bookmark"),
                            url = o.optString("url"),
                            createdAt = o.optLong("createdAt", 0L),
                        ),
                    )
                }
            }.filter { it.url.isNotBlank() }
        }.getOrElse { emptyList() }

        fun encodeHistory(list: List<BrowserHistoryEntry>): String {
            val arr = JSONArray()
            list.forEach { h ->
                arr.put(
                    JSONObject()
                        .put("id", h.id)
                        .put("title", h.title)
                        .put("url", h.url)
                        .put("visitedAt", h.visitedAt),
                )
            }
            return arr.toString()
        }

        fun decodeHistory(json: String): List<BrowserHistoryEntry> = runCatching {
            val arr = JSONArray(json.ifBlank { "[]" })
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        BrowserHistoryEntry(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title", "Page"),
                            url = o.optString("url"),
                            visitedAt = o.optLong("visitedAt", 0L),
                        ),
                    )
                }
            }.filter { it.url.isNotBlank() }
        }.getOrElse { emptyList() }

        fun encodeSavedPages(list: List<SavedPage>): String {
            val arr = JSONArray()
            list.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("title", p.title)
                        .put("url", p.url)
                        .put("savedAt", p.savedAt)
                        .put("archivePath", p.archivePath.orEmpty()),
                )
            }
            return arr.toString()
        }

        fun decodeSavedPages(json: String): List<SavedPage> = runCatching {
            val arr = JSONArray(json.ifBlank { "[]" })
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SavedPage(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title", "Saved page"),
                            url = o.optString("url"),
                            savedAt = o.optLong("savedAt", 0L),
                            archivePath = o.optString("archivePath").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }.filter { it.url.isNotBlank() }
        }.getOrElse { emptyList() }
    }
}
