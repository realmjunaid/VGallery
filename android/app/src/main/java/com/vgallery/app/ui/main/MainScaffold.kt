package com.vgallery.app.ui.main

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Send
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.glassDock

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
    DestSpec(MainDestination.TELEDRIVE, Icons.Outlined.Send, Icons.Filled.Send, "TeleDrive"),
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
            if (showBottomBar) {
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
            // Local gallery — composed only while selected (lighter than WebView).
            // Photos vs Videos is an inner row, not a separate dock destination.
            when (destination) {
                MainDestination.LOCAL -> DeviceGalleryScreen(
                    onBack = {},
                    onSettingsClick = onSettingsClick,
                    isHome = true,
                    homeTab = homeTab,
                    onHomeTabChange = { homeTab = it },
                    onViewerChromeVisible = { showBottomBar = it },
                    onSyncToTeleDrive = { uris -> teleDriveViewModel.uploadUris(uris, "/") },
                )
                MainDestination.TELEDRIVE -> TeleDriveScreen(
                    onBack = {},
                    onOpenSettings = onSettingsClick,
                )
                else -> Unit
            }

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
 */
@Composable
private fun KeptAliveLayer(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (visible) 1f else 0f)
            .graphicsLayer {
                alpha = if (visible) 1f else 0f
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
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Destinations.forEach { spec ->
                val isSelected = selected == spec.dest
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 32.dp)
                        .background(
                            if (isSelected) Violet500.copy(alpha = 0.08f) else Color.Transparent,
                        )
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ) { onSelect(spec.dest) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isSelected) spec.filled else spec.outlined,
                        contentDescription = spec.label,
                        tint = if (isSelected) Violet500 else TextMuted,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}
