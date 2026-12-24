package com.vgallery.app.ui.main

import androidx.compose.ui.semantics.Role
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import com.vgallery.app.data.download.DownloadNotifier
import com.vgallery.app.data.gallery.HomeTab
import com.vgallery.app.ui.browser.BrowserScreen
import com.vgallery.app.ui.downloads.DownloadsScreen
import com.vgallery.app.ui.gallery.DeviceGalleryScreen
import com.vgallery.app.ui.teldrive.TeleDriveScreen
import com.vgallery.app.ui.teldrive.TeleDriveViewModel
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.glassDock
import com.vgallery.app.ui.theme.motionEnabled
import com.vgallery.app.ui.theme.motionEnterSpec
import com.vgallery.app.ui.theme.motionExitSpec
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.theme.pressScale

/** Top-level home destinations shown as icon-only bottom navigation. */
enum class MainDestination {
    /** Device photos and videos, split by the inner Photos | Videos row. */
    LOCAL,
    TELEDRIVE,
    BROWSER,
    DOWNLOADS,
}

private data class DestSpec(
    val dest: MainDestination,
    val outlined: ImageVector,
    val filled: ImageVector,
    val label: String,
)

private val Destinations = listOf(
    DestSpec(MainDestination.LOCAL, Icons.Outlined.Image, Icons.Filled.Image, "Local"),
    DestSpec(MainDestination.TELEDRIVE, Icons.Outlined.Cloud, Icons.Filled.Cloud, "TeleDrive"),
    DestSpec(MainDestination.BROWSER, Icons.Outlined.Language, Icons.Filled.Language, "Browser"),
    DestSpec(MainDestination.DOWNLOADS, Icons.Outlined.Download, Icons.Filled.Download, "Downloads"),
)

/**
 * Home shell: compact glass bottom dock for Local / Browser / Downloads.
 *
 * Browser and Downloads stay in composition after the first visit so the WebView
 * (and download UI) are not destroyed when switching to Local. The open
 * site remains until the app process is killed.
 */
@Composable
fun MainScaffold(
    onSettingsClick: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(MainDestination.LOCAL) }
    val saveableStateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // Inner Photos | Videos choice for the Local page, kept here so it survives
    // leaving the page and coming back.
    var homeTab by rememberSaveable { mutableStateOf(HomeTab.PHOTOS) }
    var showBottomBar by rememberSaveable { mutableStateOf(true) }
    var browserKeptAlive by rememberSaveable { mutableStateOf(false) }
    var downloadsKeptAlive by rememberSaveable { mutableStateOf(false) }
    var pendingBrowserUrl by remember { mutableStateOf<String?>(null) }
    val openDownloadsTick by DownloadNotifier.openDownloadsSignal.collectAsStateWithLifecycle()
    // The signal is a counter, not an event: remember the last one acted on, so coming back
    // to Home does not re-open Downloads for a tap that was already handled.
    var lastOpenDownloadsTick by rememberSaveable { mutableIntStateOf(0) }
    // Shared with the TeleDrive page: syncing from Local writes into the same index.
    val teleDriveViewModel: TeleDriveViewModel = hiltViewModel()

    LaunchedEffect(openDownloadsTick) {
        if (openDownloadsTick > lastOpenDownloadsTick) {
            lastOpenDownloadsTick = openDownloadsTick
            destination = MainDestination.DOWNLOADS
            showBottomBar = true
        }
    }

    LaunchedEffect(destination) {
        when (destination) {
            MainDestination.BROWSER -> {
                browserKeptAlive = true
                showBottomBar = true
            }
            MainDestination.DOWNLOADS -> {
                downloadsKeptAlive = true
                showBottomBar = true
            }
            else -> Unit
        }
    }

    Scaffold(
        containerColor = Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            // The dock slides away with the viewer chrome and back in with it.
            AnimatedVisibility(
                visible = showBottomBar,
                enter = fadeIn(motionEnterSpec(Motion.Standard)) +
                    slideInVertically(motionEnterSpec(Motion.Standard)) { it / 2 },
                exit = fadeOut(motionExitSpec(Motion.Standard)) +
                    slideOutVertically(motionExitSpec(Motion.Standard)) { it / 2 },
            ) {
                VGalleryBottomBar(
                    selected = destination,
                    onSelect = {
                        showBottomBar = true
                        destination = it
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
            // Local gallery and TeleDrive cross over with a fade and a short directional
            // slide (destination order decides the direction). Browser and Downloads are not
            // part of it: they stay composed in the kept-alive layers below.
            val motion = motionEnabled()
            val enterSpec: FiniteAnimationSpec<Float> =
                if (motion) Motion.enter() else snap()
            val exitSpec: FiniteAnimationSpec<Float> =
                if (motion) Motion.exit() else snap()
            val enterOffsetSpec: FiniteAnimationSpec<IntOffset> =
                if (motion) Motion.enter() else snap()
            val exitOffsetSpec: FiniteAnimationSpec<IntOffset> =
                if (motion) Motion.exit() else snap()
            AnimatedContent(
                targetState = destination,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val enter = fadeIn(enterSpec) +
                        slideInHorizontally(enterOffsetSpec) { if (forward) it / 12 else -it / 12 }
                    val exit = fadeOut(exitSpec) +
                        slideOutHorizontally(exitOffsetSpec) { if (forward) -it / 12 else it / 12 }
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                },
                modifier = Modifier.fillMaxSize(),
                label = "mainDestination",
            ) { dest ->
                // Local gallery — composed only while selected (lighter than WebView).
                // Photos vs Videos is an inner row, not a separate dock destination.
                // Each destination keeps its rememberSaveable state (scroll offset, open folder,
                // Photos/Videos tab) while it is out of composition, so coming back resumes
                // where the user left instead of at the top.
                saveableStateHolder.SaveableStateProvider(dest) {
                when (dest) {
                    MainDestination.LOCAL -> DeviceGalleryScreen(
                        onBack = {},
                        onSettingsClick = onSettingsClick,
                        isHome = true,
                        homeTab = homeTab,
                        onHomeTabChange = { homeTab = it },
                        onViewerChromeVisible = { showBottomBar = it },
                        onSyncToTeleDrive = { uris, folder -> teleDriveViewModel.uploadUris(uris, folder) },
                    )
                    MainDestination.TELEDRIVE -> TeleDriveScreen(
                        onBack = {},
                        onViewerChromeVisible = { showBottomBar = it },
                        onOpenSettings = onSettingsClick,
                    )
                    else -> Unit
                }
                }
            }

            // Floating transfer pill: uploads and syncs show over whichever tab is open.
            val syncProgress by teleDriveViewModel.progress.collectAsStateWithLifecycle()
            com.vgallery.app.ui.teldrive.SyncProgressOverlay(
                // Hidden while a full-screen viewer is open (the bottom bar is hidden then too).
                progress = if (showBottomBar) syncProgress else null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            )

            // Keep one Browser instance alive under/over other tabs.
            if (browserKeptAlive) {
                KeptAliveLayer(visible = destination == MainDestination.BROWSER) {
                    BrowserScreen(
                        onOpenDownloads = { destination = MainDestination.DOWNLOADS },
                        isActive = destination == MainDestination.BROWSER,
                        pendingOpenUrl = pendingBrowserUrl,
                        onPendingOpenUrlConsumed = { pendingBrowserUrl = null },
                    )
                }
            }

            if (downloadsKeptAlive) {
                KeptAliveLayer(visible = destination == MainDestination.DOWNLOADS) {
                    DownloadsScreen(
                        isActive = destination == MainDestination.DOWNLOADS,
                        onOpenUrl = { url ->
                            pendingBrowserUrl = url
                            browserKeptAlive = true
                            destination = MainDestination.BROWSER
                        },
                    )
                }
            }
        }
    }
}

/**
 * Leaves [content] composed while hidden: alpha 0 + parked off-screen so it
 * neither paints nor steals touches from the active tab.
 *
 * Becoming visible fades in (the parking offset jumps back at once, so the fade
 * happens on screen); hiding parks it immediately - it is off-screen before its
 * alpha could be seen.
 */
@Composable
private fun KeptAliveLayer(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = motionSpec(Motion.Standard),
        label = "keptAliveAlpha",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (visible) 1f else 0f)
            .graphicsLayer {
                this.alpha = alpha
                translationX = if (visible) 0f else 100_000f
            },
    ) {
        content()
    }
}

@Composable
internal fun VGalleryBottomBar(
    selected: MainDestination,
    onSelect: (MainDestination) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassDock()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Destinations.forEach { spec ->
                val isSelected = selected == spec.dest
                val interactionSource = remember { MutableInteractionSource() }
                val tint by animateColorAsState(
                    targetValue = if (isSelected) Violet500 else TextMuted,
                    animationSpec = motionSpec(Motion.Standard),
                    label = "dockTint",
                )
                val indicatorAlpha by animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0f,
                    animationSpec = motionSpec(Motion.Standard),
                    label = "dockIndicator",
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.06f else 1f,
                    animationSpec = motionSpec(Motion.Standard),
                    label = "dockIconScale",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .pressScale(interactionSource, pressedScale = 0.94f)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            indication = null,
                            interactionSource = interactionSource,
                        ) { onSelect(spec.dest) },
                    contentAlignment = Alignment.Center,
                ) {
                    // A thin line on the top edge marks the current place: square, flat and
                    // legible in every theme, with no filled block behind the icon.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .width(28.dp)
                            .height(2.dp)
                            .graphicsLayer { alpha = indicatorAlpha }
                            .background(Violet500),
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // The outlined icon becomes the filled one through a crossfade.
                        Crossfade(
                            targetState = isSelected,
                            animationSpec = motionSpec(Motion.Fast),
                            modifier = Modifier.graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            },
                            label = "dockIcon",
                        ) { active ->
                            Icon(
                                imageVector = if (active) spec.filled else spec.outlined,
                                contentDescription = spec.label,
                                tint = tint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = spec.label,
                            // The icon already names the tab for screen readers: do not read it twice.
                            modifier = Modifier.clearAndSetSemantics {},
                            color = tint,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
