package com.vgallery.app.ui.teldrive

import android.net.Uri
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.TeleDriveThumb
import com.vgallery.app.player.PageState
import com.vgallery.app.ui.theme.IconButton
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.motionEnter
import com.vgallery.app.ui.theme.motionEnterSpec
import com.vgallery.app.ui.theme.motionExit
import com.vgallery.app.ui.theme.motionExitSpec
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.viewer.ImagePage
import com.vgallery.app.ui.viewer.VideoPage
import com.vgallery.app.ui.viewer.hapticTickConstant
import com.vgallery.app.ui.viewer.shouldTick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The in-app TeleDrive viewer: the local reels viewer (VerticalPager over VideoPage/ImagePage,
 * 3-player pool, tap/double-tap/swipe controls) over the entries the TeleDrive grid shows,
 * streaming each one from Telegram instead of a local file.
 *
 * An overlay of TeleDriveScreen, not a separate activity: [entries] is the grid's list in its
 * order, [startIndex] the tapped tile.
 */
@Composable
fun TeleDriveViewer(
    entries: List<DriveEntry>,
    startIndex: Int,
    onDismiss: () -> Unit,
    viewModel: TeleDriveViewerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    // The dialog's content fades/scales out before the dialog itself goes away.
    var closing by remember { mutableStateOf(false) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pages by viewModel.pages.collectAsStateWithLifecycle()

    // The grid's snapshot at open: a later index poll must not reshuffle the pages under the
    // user (the view model closes the viewer instead when the watched entry vanishes).
    val snapshotEntries = remember { entries }
    val snapshotStart = remember { startIndex }

    LaunchedEffect(Unit) { viewModel.start(snapshotEntries, snapshotStart) }

    // The overlay is gone (back, vanished entry, screen left): release the pooled players.
    DisposableEffect(viewModel) {
        onDispose { viewModel.close() }
    }

    val leave: () -> Unit = {
        if (!closing) {
            closing = true
            // Let the content fade out before the dialog is removed; the platform window
            // itself is never animated.
            scope.launch {
                delay(Motion.Fast.toLong())
                viewModel.onLeaving()
                onDismiss()
            }
        }
    }

    BackHandler { leave() }

    // Lifecycle-aware pause and screen keep-on, exactly like the local reels viewer.
    DisposableEffect(lifecycleOwner, view) {
        view.keepScreenOn = true
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onAppPaused()
                Lifecycle.Event.ON_STOP -> viewModel.onAppStopped()
                Lifecycle.Event.ON_START -> viewModel.onAppStarted()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.keepScreenOn = false
        }
    }

    val notice = uiState.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            onDismiss()
        }
    }

    // A full-screen dialog window: the viewer covers the whole screen (the app's bottom dock
    // included, which a plain child Box could not without changing MainScaffold) while the
    // grid stays composed underneath. Everything inside is the local viewer's UI.
    Dialog(
        onDismissRequest = leave,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // Open/close motion lives on the dialog's content, never on the platform window:
        // a short fade with a barely-there scale, the tile growing into the screen.
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val openProgress by animateFloatAsState(
            targetValue = if (shown && !closing) 1f else 0f,
            animationSpec = if (closing) motionExitSpec(Motion.Fast) else motionEnterSpec(Motion.Slow),
            label = "viewerOpen",
        )
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = openProgress
                    scaleX = 0.98f + 0.02f * openProgress
                    scaleY = scaleX
                }
                .background(Color.Black)
        ) {
            if (uiState.items.isNotEmpty()) {
                ViewerContent(uiState = uiState, pages = pages, viewModel = viewModel, view = view, scope = scope)
            }

            // Back button (hidden in immersive), like the local viewer.
            AnimatedVisibility(
                visible = uiState.showControls,
                enter = motionEnter(),
                exit = motionExit(),
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 4.dp)
                    .align(Alignment.TopStart),
            ) {
                IconButton(onClick = leave) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerContent(
    uiState: TeleDriveViewerUiState,
    pages: Map<Uri, PageState>,
    viewModel: TeleDriveViewerViewModel,
    view: View,
    scope: CoroutineScope,
) {
    val pagerState = rememberPagerState(
        initialPage = uiState.currentIndex,
        pageCount = { uiState.items.size },
    )
    val hapticsEnabled by rememberUpdatedState(uiState.settings.hapticFeedback)
    var lastSettledUri by remember { mutableStateOf<Uri?>(null) }

    // React to page changes: one haptic tick per settle on a different item, then hand the
    // window (current + neighbors) to the pool - the local viewer's settle logic.
    LaunchedEffect(pagerState.settledPage) {
        val page = pagerState.settledPage
        val settledUri = uiState.items.getOrNull(page)?.uri
        if (settledUri != null && shouldTick(lastSettledUri, settledUri, hapticsEnabled)) {
            view.performHapticFeedback(hapticTickConstant())
        }
        lastSettledUri = settledUri
        viewModel.onPageSettled(page)
    }

    Box(Modifier.fillMaxSize()) {
        VerticalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            key = { uiState.items[it].uri.toString() },
        ) { pageIndex ->
            val mediaItem = uiState.items[pageIndex]
            val isCurrentPage = pagerState.settledPage == pageIndex

            if (mediaItem.isVideo) {
                VideoPage(
                    mediaItem = mediaItem,
                    pageState = pages[mediaItem.uri],
                    onRetry = { viewModel.retry() },
                    isCurrentPage = isCurrentPage,
                    isPlaying = uiState.isPlaying,
                    isMuted = uiState.isMuted,
                    showControls = uiState.showControls,
                    showFileName = uiState.settings.showFileName,
                    aspectRatioMode = uiState.settings.aspectRatioMode,
                    onTap = { viewModel.onVideoTap() },
                    onDoubleTapLeft = { viewModel.seekBackward() },
                    onDoubleTapRight = { viewModel.seekForward() },
                    onMuteToggle = { viewModel.toggleMute() },
                    onSeekTo = { position -> viewModel.seekTo(position) },
                    onSliderDragStart = { viewModel.onSliderDragStart() },
                    onSliderDragEnd = { position -> viewModel.onSliderDragEnd(position) },
                    onControlsTimeout = { viewModel.onControlsTimeout() },
                    seekSkipSeconds = uiState.settings.videoSeekSkipSeconds,
                    // Its instant preview is the entry's cached Telegram thumbnail.
                    previewModel = mediaItem.uri.host?.let { TeleDriveThumb(it) },
                )
            } else {
                ImagePage(
                    mediaItem = mediaItem,
                    isCurrentPage = isCurrentPage,
                    showControls = uiState.showControls,
                    showFileName = uiState.settings.showFileName,
                    autoAdvance = uiState.settings.autoAdvanceImages,
                    autoAdvanceDelay = uiState.settings.autoAdvanceDelaySeconds,
                    aspectRatioMode = uiState.settings.aspectRatioMode,
                    onTap = { viewModel.onImageTap() },
                    onAutoAdvance = {
                        if (pageIndex < uiState.items.size - 1) {
                            scope.launch { pagerState.animateScrollToPage(pageIndex + 1) }
                        }
                    },
                )
            }
        }

        // Media counter (hidden in immersive), like the local viewer.
        AnimatedVisibility(
            visible = uiState.showControls,
            enter = motionEnter(),
            exit = motionExit(),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 12.dp, end = 16.dp),
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = Color.Black.copy(alpha = 0.5f),
                ) {
                    Crossfade(
                        targetState = uiState.currentIndex,
                        animationSpec = motionSpec(Motion.Fast),
                        label = "viewerCounter",
                    ) { index ->
                        Text(
                            text = "${index + 1} / ${uiState.items.size}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
