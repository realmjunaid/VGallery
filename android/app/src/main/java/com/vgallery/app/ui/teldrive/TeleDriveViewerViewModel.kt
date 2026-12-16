package com.vgallery.app.ui.teldrive

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.model.MediaItem
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.data.preferences.AppSettings
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.data.telegram.buildTeleDrivePlayer
import com.vgallery.app.player.PageState
import com.vgallery.app.player.PlaybackFailure
import com.vgallery.app.player.ReelPlayerPool
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One open TeleDrive viewer: its pages and the playback/tap state shared by every control. */
data class TeleDriveViewerUiState(
    val items: List<MediaItem> = emptyList(),
    val currentIndex: Int = 0,
    val isPlaying: Boolean = true,
    val isMuted: Boolean = false,
    val showControls: Boolean = false,
    val settings: AppSettings = AppSettings(),
    /** Set when the viewer must close with a message (the entry vanished from the index). */
    val notice: String? = null,
)

/**
 * The TeleDrive viewer's playback brain, mirroring [com.vgallery.app.ui.viewer.ReelsViewerViewModel]:
 * a 3-player pool over [buildTeleDrivePlayer] (every page streams from Telegram through
 * TeleDriveDataSource), the 3-state tap logic, and the same lifecycle calls. The pool lives only
 * while the viewer is open: [start] creates it, [close] releases it.
 */
@HiltViewModel
class TeleDriveViewerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TeleDriveRepository,
    private val appPreferences: AppPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TeleDriveViewerUiState())
    val uiState: StateFlow<TeleDriveViewerUiState> = _uiState.asStateFlow()

    /** Per-page player state, keyed by item URI (forwarded from the current pool). */
    private val _pages = MutableStateFlow<Map<Uri, PageState>>(emptyMap())
    val pages: StateFlow<Map<Uri, PageState>> = _pages.asStateFlow()

    private var pool: ReelPlayerPool? = null
    private var poolPagesJob: Job? = null
    private var indexJob: Job? = null

    /** True between [start] and [close]: the pool is alive and the index is watched. */
    private var opened = false

    /** The index the open session started on, so an identical re-[start] never resets the pager. */
    private var sessionStart = -1

    init {
        viewModelScope.launch {
            appPreferences.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
                pool?.setLoop(settings.loopVideos)
            }
        }
        viewModelScope.launch {
            // A failure on the current page means nothing is playing, whatever the tap state was.
            _pages.collect { pages ->
                val uri = currentUri() ?: return@collect
                if (pages[uri]?.failure != null && _uiState.value.isPlaying) {
                    _uiState.update { it.copy(isPlaying = false) }
                }
            }
        }
    }

    private fun currentUri(): Uri? {
        val state = _uiState.value
        return state.items.getOrNull(state.currentIndex)?.takeIf { it.isVideo }?.uri
    }

    /** The current page's playback failure, if any. */
    fun currentFailure(): PlaybackFailure? = currentUri()?.let { _pages.value[it]?.failure }

    /**
     * Opens the viewer on [entries] - the grid's list, in the grid's order - at [startIndex].
     * Reopening afterwards (the ViewModel outlives the overlay) starts from a fresh pool.
     */
    fun start(entries: List<DriveEntry>, startIndex: Int) {
        val items = teldriveViewerItems(entries).map { it.toMediaItem() }
        if (items.isEmpty()) {
            _uiState.update { it.copy(items = emptyList(), notice = "That file is no longer in TeleDrive") }
            return
        }
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        if (opened && sessionStart == safeIndex && _uiState.value.items == items) return
        if (opened) close()
        opened = true
        sessionStart = safeIndex
        _uiState.update {
            it.copy(
                items = items,
                currentIndex = safeIndex,
                isPlaying = true,
                isMuted = false,
                showControls = false,
                notice = null,
            )
        }
        ensurePool()
        onPageSettled(safeIndex)
        watchIndex()
    }

    /** Releases the pooled players (and stops watching the index). Idempotent. */
    fun close() {
        if (!opened) return
        opened = false
        sessionStart = -1
        indexJob?.cancel()
        indexJob = null
        pool?.pause()
        pool?.trimToCurrent()
        poolPagesJob?.cancel()
        poolPagesJob = null
        pool?.release()
        pool = null
        _pages.value = emptyMap()
        // Drop the pages: the next open composes its pager from scratch at the new start index
        // (a kept list would keep rememberPagerState's first page).
        _uiState.update {
            it.copy(items = emptyList(), currentIndex = 0, isPlaying = false, showControls = false, notice = null)
        }
    }

    private fun ensurePool(): ReelPlayerPool {
        pool?.let { return it }
        val created = ReelPlayerPool(
            context = context,
            maxPlayers = VIEWER_PLAYER_COUNT,
            playerFactory = { buildTeleDrivePlayer(context, repository) },
        )
        // The settings collector may have run long before this pool existed (the viewer is
        // opened later), so apply the current values now instead of waiting for a change.
        created.setLoop(_uiState.value.settings.loopVideos)
        created.setMuted(_uiState.value.isMuted)
        poolPagesJob = viewModelScope.launch {
            created.pages.collect { _pages.value = it }
        }
        pool = created
        return created
    }

    /** Closes the viewer (with a message) as soon as the page being watched leaves the index. */
    private fun watchIndex() {
        indexJob?.cancel()
        indexJob = viewModelScope.launch {
            repository.index.collect { index ->
                val state = _uiState.value
                val item = state.items.getOrNull(state.currentIndex) ?: return@collect
                val entryId = item.uri.host ?: return@collect
                val alive = index.entries.any { it.id == entryId && !it.deleted }
                if (!alive && state.notice == null) {
                    _uiState.update { it.copy(notice = "That file is no longer in TeleDrive") }
                }
            }
        }
    }

    fun onPageSettled(index: Int) {
        val items = _uiState.value.items
        if (index < 0 || index >= items.size) return

        _uiState.update { it.copy(currentIndex = index) }

        val item = items[index]
        pool?.setWindow(items, index, playCurrent = item.isVideo)
        if (item.isVideo) {
            // Always start in State A (Immersive): playing, controls hidden
            _uiState.update { it.copy(isPlaying = currentFailure() == null, showControls = false) }
        } else {
            // Images start with controls hidden (immersive)
            _uiState.update { it.copy(isPlaying = false, showControls = false) }
        }
    }

    // ─── 3-State Tap Logic (Video) ─────────────────────────────────────
    //
    //   State A (Immersive):  isPlaying=true,  showControls=false
    //   State B (Controls):   isPlaying=true,  showControls=true
    //   State C (Paused):     isPlaying=false, showControls=true
    //
    //   A → tap → B (show controls)
    //   B → tap → C (pause video)
    //   C → tap → A (resume + hide controls)
    //
    fun onVideoTap() {
        val current = _uiState.value
        if (currentFailure() != null) {
            // Nothing can play until Retry: taps only show or hide the controls.
            _uiState.update { it.copy(isPlaying = false, showControls = !it.showControls) }
            return
        }
        when {
            // State A → B: Show controls, keep playing
            !current.showControls && current.isPlaying -> {
                _uiState.update { it.copy(showControls = true) }
            }
            // State B → C: Pause
            current.showControls && current.isPlaying -> {
                pool?.pause()
                _uiState.update { it.copy(isPlaying = false) }
            }
            // State C → A: Resume + hide controls
            current.showControls && !current.isPlaying -> {
                pool?.play()
                _uiState.update { it.copy(isPlaying = true, showControls = false) }
            }
            // Fallback (shouldn't happen): show controls
            else -> {
                _uiState.update { it.copy(showControls = true) }
            }
        }
    }

    // ─── Image Tap Logic ───────────────────────────────────────────────
    fun onImageTap() {
        _uiState.update { it.copy(showControls = !it.showControls) }
    }

    // ─── Auto-hide timeout (called after 3s delay) ─────────────────────
    fun onControlsTimeout() {
        val current = _uiState.value
        // Only auto-hide if video is still playing (State B → A); never while paused (State C).
        if (current.isPlaying && current.showControls) {
            _uiState.update { it.copy(showControls = false) }
        }
    }

    // ─── Lifecycle: App backgrounded ───────────────────────────────────
    fun onAppPaused() {
        val current = _uiState.value
        val currentItem = current.items.getOrNull(current.currentIndex)
        if (currentItem?.isVideo == true) {
            pool?.pause()
            _uiState.update { it.copy(isPlaying = false, showControls = true) }
        }
    }

    fun toggleMute() {
        val newMuted = !_uiState.value.isMuted
        pool?.setMuted(newMuted)
        _uiState.update { it.copy(isMuted = newMuted) }
    }

    fun seekForward() = pool?.seekBy(seekSkipMs())

    fun seekBackward() = pool?.seekBy(-seekSkipMs())

    private fun seekSkipMs(): Long =
        _uiState.value.settings.videoSeekSkipSeconds.coerceAtLeast(1) * 1_000L

    fun seekTo(positionMs: Long) = pool?.seekTo(positionMs)

    /** Pause while the slider is dragged so seeking is smooth. */
    fun onSliderDragStart() = pool?.pause()

    /** Seek to the dropped position and resume if the video was playing before the drag. */
    fun onSliderDragEnd(positionMs: Long) {
        pool?.seekTo(positionMs)
        if (_uiState.value.isPlaying) pool?.play()
    }

    /** The failure overlay's Retry: a fresh attempt on the current page, back in State A. */
    fun retry() {
        val uri = currentUri() ?: return
        pool?.retry(uri)
        _uiState.update { it.copy(isPlaying = true, showControls = false) }
    }

    /** `ON_STOP`: free the neighbors' decoders while the app is in the background. */
    fun onAppStopped() = pool?.trimToCurrent()

    /** `ON_START`: prepare the neighbors again. */
    fun onAppStarted() = pool?.restoreNeighbors()

    /** Back from the viewer: stop playback now and free the neighbors before the overlay goes. */
    fun onLeaving() {
        pool?.pause()
        pool?.trimToCurrent()
    }

    override fun onCleared() {
        super.onCleared()
        close()
    }

    companion object {
        /** Current page, next, previous - the same 3-player window as the local viewer. */
        const val VIEWER_PLAYER_COUNT = 3
    }
}

/** The viewer's own MediaItem: everything comes from TeleDrive, keyed by its teldrive:// URI. */
private fun TeleDriveViewerItem.toMediaItem(): MediaItem = MediaItem(
    uri = Uri.parse(uri),
    name = name,
    mimeType = mimeType,
    size = size,
    dateModified = dateModified,
    isVideo = isVideo,
    supportsThumbnail = false,
)
