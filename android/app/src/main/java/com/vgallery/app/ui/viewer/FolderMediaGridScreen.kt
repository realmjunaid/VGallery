package com.vgallery.app.ui.viewer

import androidx.compose.material.icons.outlined.*
import com.vgallery.app.ui.theme.OutlinedButton
import com.vgallery.app.ui.theme.IconButton
import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.vgallery.app.data.model.MediaItem
import com.vgallery.app.data.repository.FolderLoadError
import com.vgallery.app.data.repository.displayMessage
import com.vgallery.app.ui.common.ContextMenuItem
import com.vgallery.app.ui.common.ContextMenuSheet
import com.vgallery.app.ui.common.FolderAccessLost
import com.vgallery.app.ui.common.PropertiesSheet
import com.vgallery.app.ui.common.shareUris
import com.vgallery.app.ui.theme.*
import com.vgallery.app.util.thumbnail.videoThumbnailRequest
import androidx.compose.foundation.lazy.grid.rememberLazyGridState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FolderMediaGridScreen(
    folderUri: Uri,
    returnedIndex: Int? = null,
    onBack: () -> Unit,
    onMediaClick: (Int, Boolean) -> Unit,
    onOpenOtherFolder: (Uri) -> Unit = {},
    /** "Sync to TeleDrive" from a long-press menu; disabled with a reason while null. */
    onSyncToTeleDrive: ((List<Uri>) -> Unit)? = null,
    viewModel: FolderGridViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val gridState = rememberLazyGridState()
    val currentOnOpenOtherFolder by rememberUpdatedState(onOpenOtherFolder)
    val context = LocalContext.current
    // The tile whose long-press menu is open, and the item whose details are showing.
    var menuItem by remember { mutableStateOf<MediaItem?>(null) }
    var infoItem by remember { mutableStateOf<MediaItem?>(null) }

    LaunchedEffect(folderUri) {
        viewModel.loadMedia(folderUri)
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is FolderEvent.OpenOtherFolder -> currentOnOpenOtherFolder(event.uri)
            }
        }
    }

    val isLandscapeMode = settings.landscapeVideoMode
    val displayedItems = remember(uiState.mediaItems, isLandscapeMode) {
        MediaIndexMapping.gridDisplayedItems(uiState.mediaItems, isLandscapeMode)
    }
    val loadError = uiState.error

    // Restore the place once per folder (and once per return from the viewer) instead of on
    // every list change: a delete or a refresh while scrolled down used to snap the grid
    // back to the saved index.
    var placeRestored by remember(folderUri, returnedIndex) { mutableStateOf(false) }
    LaunchedEffect(folderUri, returnedIndex, displayedItems.size) {
        if (placeRestored || displayedItems.isEmpty()) return@LaunchedEffect
        placeRestored = true
        val targetIndex = returnedIndex ?: viewModel.getSavedLastIndex(folderUri)
        val scrollIndex = if (isLandscapeMode) {
            val targetUri = uiState.mediaItems.getOrNull(targetIndex)?.uri
            val found = displayedItems.indexOfFirst { it.uri == targetUri }
            if (found >= 0) found else 0
        } else {
            targetIndex
        }
        if (scrollIndex in displayedItems.indices) {
            gridState.scrollToItem(scrollIndex)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { 
                    Column {
                        Text(
                            "Folder Media", 
                            maxLines = 1, 
                            overflow = TextOverflow.Ellipsis,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp
                        )
                        Text(
                            text = if (isLandscapeMode) "Landscape Mode (Videos Only)" else "Reels Mode (All Media)",
                            color = if (isLandscapeMode) Violet400 else Color.Gray,
                            fontSize = 11.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    // Quick Toggle for Landscape Video Mode vs Reels Mode
                    IconButton(
                        onClick = { viewModel.toggleLandscapeMode() }
                    ) {
                        Crossfade(
                            targetState = isLandscapeMode,
                            animationSpec = motionSpec(Motion.Fast),
                            label = "landscapeToggleIcon",
                        ) { landscape ->
                            Icon(
                                imageVector = if (landscape) Icons.Outlined.StayCurrentLandscape else Icons.Outlined.StayCurrentPortrait,
                                contentDescription = if (landscape) "Switch to Reels Mode" else "Switch to Landscape Mode",
                                tint = if (landscape) Violet400 else Color.White
                            )
                        }
                    }
                },
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF1E1E1E)
                )
            )
        },
        containerColor = Color.Black
    ) { paddingValues ->
        if (uiState.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Violet500)
            }
        } else if (loadError is FolderLoadError.AccessLost) {
            FolderAccessLost(
                folderUri = folderUri,
                onRePicked = { picked -> viewModel.onFolderRePicked(folderUri, picked) },
                modifier = Modifier.padding(paddingValues)
            )
        } else if (loadError is FolderLoadError.Failed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = loadError.displayMessage,
                        color = Color.White,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = { viewModel.retry(folderUri) }) {
                        Text("Retry")
                    }
                }
            }
        } else if (displayedItems.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Keyed by URI, so switching Reels/Landscape animates items out and in
                // instead of swapping the whole grid in one frame.
                itemsIndexed(displayedItems, key = { _, item -> item.uri }) { index, item ->
                    Box(
                        modifier = motionAnimateItem()
                            .aspectRatio(1f)
                            .background(Color.DarkGray)
                            .combinedClickable(
                                onClick = {
                                    onMediaClick(
                                        MediaIndexMapping.gridTapToFullIndex(uiState.mediaItems, isLandscapeMode, index),
                                        isLandscapeMode
                                    )
                                },
                                onLongClick = { menuItem = item }
                            )
                    ) {
                        if (item.isVideo) {
                            // Placeholder under the thumbnail: visible while it loads and if it fails.
                            Icon(
                                imageVector = Icons.Outlined.Movie,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(32.dp)
                            )
                            val request = remember(item.uri, item.size, item.dateModified, item.supportsThumbnail) {
                                videoThumbnailRequest(context, item, cacheOnly = false, crossfade = true)
                            }
                            AsyncImage(
                                model = request,
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AsyncImage(
                                model = coil3.request.ImageRequest.Builder(LocalContext.current)
                                    .data(item.uri)
                                    .size(300, 300)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (item.isVideo) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(20.dp)
                            )
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp).animateEntrance(),
                ) {
                    Text(
                        text = if (isLandscapeMode) "No videos found in this folder." else "No media found in this folder.",
                        color = Color.White,
                        fontSize = 15.sp
                    )
                    if (isLandscapeMode && uiState.mediaItems.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(onClick = { viewModel.toggleLandscapeMode() }) {
                            Text("Switch to Reels Mode to view images")
                        }
                    }
                }
            }
        }
    }

    // Long-press menu: the same actions the Windows app offers on a file, minus the ones that
    // belong to the device gallery's MediaStore rows (this grid holds SAF documents).
    menuItem?.let { item ->
        ContextMenuSheet(
            title = item.name,
            subtitle = listOf(
                if (item.isVideo) "Video" else "Photo",
                if (item.size > 0L) formatDocumentBytes(item.size) else null
            ).filterNotNull().joinToString(" · "),
            items = listOf(
                ContextMenuItem(
                    label = "Sync to TeleDrive",
                    icon = Icons.Outlined.CloudUpload,
                    enabled = onSyncToTeleDrive != null,
                    subtitle = if (onSyncToTeleDrive == null) "Connect Telegram in TeleDrive first" else null,
                    onClick = { onSyncToTeleDrive?.invoke(listOf(item.uri)) },
                ),
                ContextMenuItem(
                    label = "Share",
                    icon = Icons.Outlined.Share,
                    onClick = { shareUris(context, listOf(item.uri), listOf(item.mimeType)) },
                ),
                ContextMenuItem(
                    label = "Properties",
                    icon = Icons.Outlined.Info,
                    onClick = { infoItem = item },
                ),
            ),
            onDismissRequest = { menuItem = null },
        )
    }

    infoItem?.let { item ->
        PropertiesSheet(
            title = item.name,
            rows = listOf(
                "Type" to (if (item.isVideo) "Video" else "Photo"),
                "MIME type" to item.mimeType.ifBlank { "Unknown" },
                "Size" to if (item.size > 0L) formatDocumentBytes(item.size) else "Unknown",
                "Modified" to formatDocumentDate(item.dateModified),
                "Path" to item.uri.toString(),
            ),
            onDismissRequest = { infoItem = null },
        )
    }
}

/** "2.4 MB" style sizes for SAF documents, which carry their own byte counts. */
private fun formatDocumentBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
}

/** "12 May 2025, 14:30" for a SANE epoch-millisecond timestamp; "Unknown" when absent. */
private fun formatDocumentDate(epochMillis: Long): String {
    if (epochMillis <= 0L) return "Unknown"
    return try {
        java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(epochMillis))
    } catch (_: Exception) {
        "Unknown"
    }
}
