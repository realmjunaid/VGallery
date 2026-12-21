package com.vgallery.app.ui.gallery

import com.vgallery.app.ui.theme.SoftShape

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import com.vgallery.app.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.vgallery.app.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import com.vgallery.app.ui.theme.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.DrawableImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Precision
import com.vgallery.app.util.thumbnail.THUMB_PX
import com.vgallery.app.util.thumbnail.gridImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import com.vgallery.app.data.gallery.AlbumGroup
import com.vgallery.app.data.gallery.DeviceAlbum
import com.vgallery.app.data.gallery.DevicePhotoRow
import com.vgallery.app.data.gallery.HomeTab
import com.vgallery.app.data.gallery.autoplayDwellMs
import com.vgallery.app.data.gallery.autoplayGlideMs
import com.vgallery.app.data.gallery.formatBytes
import com.vgallery.app.data.gallery.filterAlbumsByName
import com.vgallery.app.data.gallery.homeSummary
import com.vgallery.app.data.gallery.formatMediaDate
import com.vgallery.app.data.gallery.formatResolution
import com.vgallery.app.data.gallery.hasDeviceGalleryPermission
import com.vgallery.app.data.gallery.groupAlbums
import com.vgallery.app.data.gallery.isTagAlbumKey
import com.vgallery.app.data.gallery.tagIdFromAlbumKey
import com.vgallery.app.ui.common.ContextMenuItem
import com.vgallery.app.ui.common.ContextMenuSheet
import com.vgallery.app.ui.common.PropertiesSheet
import com.vgallery.app.ui.common.shareUris
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.NewFolderDot
import com.vgallery.app.ui.theme.OnAccent
import com.vgallery.app.ui.theme.SurfaceCard
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.DarkViewerTheme
import com.vgallery.app.ui.theme.ViewerBackdrop
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.animateEntrance
import com.vgallery.app.ui.theme.motionEnter
import com.vgallery.app.ui.theme.motionExit
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.theme.pressScale

/**
 * Auto device gallery (Google Photos style): no manual folder pick.
 * Level 1 = folder-wise albums from MediaStore buckets.
 * Level 2 = photo grid of one album (vertical scroll). Tap a photo to open the
 * full view: a Drive-PDF style continuous vertical feed, every photo full-width.
 *
 * When [isHome] is true this is the app's home screen: no back button,
 * VGallery branding + settings action in the top bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceGalleryScreen(
    onBack: () -> Unit,
    onSettingsClick: () -> Unit = {},
    isHome: Boolean = false,
    homeTab: HomeTab = HomeTab.PHOTOS,
    /** Fires when the inner Photos | Videos row changes; lets the host keep the choice. */
    onHomeTabChange: (HomeTab) -> Unit = {},
    /** Full-view feed: false hides the app bottom tabs; double-tap restores them with chrome. */
    onViewerChromeVisible: (Boolean) -> Unit = {},
    /**
     * "Sync to TeleDrive" from a long-press menu. Wired by the shell once Telegram is connected;
     * while it is null the menu row is shown disabled, saying so. The Telegram code itself is
     * deliberately not referenced here, so this screen builds and runs without it.
     */
    onSyncToTeleDrive: ((List<Uri>, String) -> Unit)? = null,
    viewModel: DeviceGalleryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    // [homeTab] is the initial tab only: after that the inner row owns the choice,
    // so this must not re-run and override a tap on Videos/Photos.
    LaunchedEffect(Unit) {
        viewModel.selectTab(homeTab)
    }
    val context = LocalContext.current
    var viewerIndex by remember { mutableIntStateOf(-1) }
    // One continuous feed for everything: photos, GIFs, animated WebPs, videos.
    // Search narrows the open album; grid and viewer both show the same filtered list.
    val visiblePhotos = viewModel.visiblePhotos(uiState.photos, uiState.searchQuery)

    // Multi-select state: long-press folders on home, long-press photos in an album.
    var selectedFolders by remember { mutableStateOf(setOf<String>()) }
    var selectedPhotoIds by remember { mutableStateOf(setOf<Long>()) }
    // Home search (icon toggles the field): matches photos across every folder.
    var showHomeSearch by remember { mutableStateOf(false) }
    var homeQuery by remember { mutableStateOf("") }
    // Folder view mode: the default grid, or a line-by-line list that also shows name and size.
    var listMode by rememberSaveable { mutableStateOf(false) }
    // One grid state per home tab, owned here — not inside AlbumGrid. Opening a folder removes
    // that grid from composition; a state created inside it would be thrown away and Back would
    // land at the top. rememberSaveable also keeps the offset across rotation and process death.
    val photosAlbumGridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val videosAlbumGridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val albumGridState = if (uiState.selectedTab == HomeTab.VIDEOS) {
        videosAlbumGridState
    } else {
        photosAlbumGridState
    }
    // Search results are a different, shorter list. Sharing the tab's state would clamp it and
    // lose the place the user left the real folder grid.
    val searchAlbumGridState = remember(uiState.selectedTab) { LazyGridState() }
    // Per open folder, so a full-view overlay (and a rotation) does not throw the grid away.
    val folderGridState = rememberSaveable(uiState.selectedAlbum, saver = LazyGridState.Saver) {
        LazyGridState()
    }
    val folderListState = rememberSaveable(uiState.selectedAlbum, saver = LazyListState.Saver) {
        LazyListState()
    }
    // Shared delete targets (grid, folders, albums) with one confirm dialog.
    var deleteTargets by remember { mutableStateOf<List<DevicePhotoRow>?>(null) }
    var infoTargets by remember { mutableStateOf<List<DevicePhotoRow>?>(null) }
    var showTagPicker by remember { mutableStateOf(false) }
    // Long-press menus (media tile / folder card / tag card), and what the tag picker will tag.
    var mediaMenuTarget by remember { mutableStateOf<DevicePhotoRow?>(null) }
    var folderMenuTarget by remember { mutableStateOf<DeviceAlbum?>(null) }
    var tagMenuTarget by remember { mutableStateOf<TagAlbumCard?>(null) }
    var tagPickerTarget by remember { mutableStateOf<TagPickerTarget?>(null) }
    var folderProperties by remember { mutableStateOf<DeviceAlbum?>(null) }
    var tagProperties by remember { mutableStateOf<TagAlbumCard?>(null) }
    var folderTrashTarget by remember { mutableStateOf<DeviceAlbum?>(null) }

    val selectedAlbumTitle = remember(uiState.selectedAlbum, uiState.allTags) {
        val key = uiState.selectedAlbum
        when {
            key == null -> null
            isTagAlbumKey(key) ->
                uiState.allTags.find { it.id == tagIdFromAlbumKey(key) }?.name ?: "Tag"
            else -> key
        }
    }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun selectedAlbumRows(): List<DevicePhotoRow> =
        uiState.photos.filter { it.id in selectedPhotoIds }

    /** Whatever is currently selected: whole folders on home, single items inside a folder. */
    fun selectionRows(): List<DevicePhotoRow> =
        if (selectedFolders.isNotEmpty()) viewModel.photosInFolders(selectedFolders)
        else selectedAlbumRows()

    fun performDelete(targets: List<DevicePhotoRow>) {
        viewModel.moveToTrash(targets) { ok, msg ->
            toast(msg)
            if (ok) {
                selectedPhotoIds = emptySet()
                selectedFolders = emptySet()
                viewModel.refreshAfterDelete()
            }
        }
    }

    /**
     * The tag picker, opened from the selection bar or from a long-press menu. [mediaTargets] is
     * the exact set of files to tag; null means "tag whatever is selected" (folders or files).
     */
    /**
     * The tag picker, opened from the selection bar or from a long-press menu. Exactly one of
     * [mediaTargets] (files) or [folders] (folder names) is tagged; with neither it falls back to
     * the current selection.
     */
    fun openTagPicker(
        mediaTargets: List<DevicePhotoRow>? = null,
        folders: Set<String>? = null,
    ) {
        if (uiState.allTags.isEmpty()) {
            toast("Create a tag folder in Settings first")
            return
        }
        tagPickerTarget = TagPickerTarget(
            media = mediaTargets,
            folders = folders ?: if (mediaTargets == null) selectedFolders else emptySet(),
        )
        showTagPicker = true
    }

    fun addToTag(tagId: String, tagName: String) {
        val target = tagPickerTarget
        when {
            target?.media != null ->
                viewModel.addSelectionToTag(tagId = tagId, mediaUris = target.media.map { it.uri.toString() })
            !target?.folders.isNullOrEmpty() ->
                viewModel.addSelectionToTag(tagId = tagId, folderNames = target.folders)
            selectedFolders.isNotEmpty() ->
                viewModel.addSelectionToTag(tagId = tagId, folderNames = selectedFolders)
            else ->
                viewModel.addSelectionToTag(tagId = tagId, mediaUris = selectedAlbumRows().map { it.uri.toString() })
        }
        showTagPicker = false
        tagPickerTarget = null
        selectedFolders = emptySet()
        selectedPhotoIds = emptySet()
        toast("Added to \"$tagName\"")
    }

    /** Sync row for a menu: disabled with a reason until the shell wires the Telegram side. */
    fun syncItem(uris: List<Uri>, folder: String = "/") = ContextMenuItem(
        label = "Sync to TeleDrive",
        icon = Icons.Outlined.CloudUpload,
        enabled = onSyncToTeleDrive != null,
        subtitle = if (onSyncToTeleDrive == null) "Connect Telegram in TeleDrive first" else null,
        onClick = { onSyncToTeleDrive?.invoke(uris, folder) },
    )

    // (Move consent + folder-access launchers removed: move option is gone.)

    // Viewer source: album-filtered list normally, global search results from home search.
    var searchViewerPhotos by remember { mutableStateOf<List<DevicePhotoRow>?>(null) }
    val viewerPhotos = searchViewerPhotos ?: visiblePhotos

    // If a delete shrinks the list under the open viewer, close it instead of crashing.
    LaunchedEffect(viewerPhotos.size) {
        if (viewerIndex >= viewerPhotos.size) viewerIndex = -1
    }

    fun dismissViewer() {
        viewerIndex = -1
        searchViewerPhotos = null
        onViewerChromeVisible(true)
    }

    // Entering the full-view feed hides bottom tabs immediately (immersive).
    LaunchedEffect(viewerIndex) {
        if (viewerIndex >= 0) onViewerChromeVisible(false)
        else onViewerChromeVisible(true)
    }

    // System back: close viewer first, then clear selections, then back to albums.
    BackHandler(enabled = viewerIndex >= 0) {
        viewerIndex = -1
    }
    BackHandler(enabled = viewerIndex < 0 && selectedPhotoIds.isNotEmpty()) {
        selectedPhotoIds = emptySet()
    }
    BackHandler(enabled = viewerIndex < 0 && selectedPhotoIds.isEmpty() && selectedFolders.isNotEmpty()) {
        selectedFolders = emptySet()
    }
    BackHandler(enabled = viewerIndex < 0 && selectedPhotoIds.isEmpty() && selectedFolders.isEmpty() && uiState.selectedAlbum != null) {
        viewModel.backToAlbums()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // The result map can carry a partial grant — Android 13 lets one of the two granular
        // permissions be denied, and Android 14's "Select photos" grants only
        // READ_MEDIA_VISUAL_USER_SELECTED — so ask the device what it actually allowed instead of
        // reading the map, and show whatever it can read rather than nothing at all.
        viewModel.refresh(hasDeviceGalleryPermission(context))
    }

    LaunchedEffect(Unit) {
        val has = hasDeviceGalleryPermission(context)
        if (!has) {
            permissionLauncher.launch(viewModel.requiredPermissions())
        }
        viewModel.refresh(has)
    }

    // Coming back from system settings (or another app that changed the grant) re-checks:
    // a permission given while the app was in the background applies without a restart.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refresh(hasDeviceGalleryPermission(context))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Black,
            // Edge-to-edge: we pad the top chrome once; don't let Scaffold add a second status gap.
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            // A selection replaces the app bar instead of being stacked under it: two bars
            // pushed the grid down and left a big empty gap at the top.
            val foldersSelected = selectedFolders.isNotEmpty()
            val headerLine = TextPrimary.copy(alpha = 0.08f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Painted before the padding so it runs under the status bar: the page's own
                    // colour, separated from the grid by a hairline.
                    .background(Black)
                    .drawBehind {
                        drawRect(
                            color = headerLine,
                            topLeft = Offset(0f, size.height - 1.dp.toPx()),
                            size = Size(size.width, 1.dp.toPx()),
                        )
                    }
                    .statusBarsPadding(),
            ) {
            if (foldersSelected || selectedPhotoIds.isNotEmpty()) {
                SelectionBar(
                    count = if (foldersSelected) selectedFolders.size else selectedPhotoIds.size,
                    noun = if (foldersSelected) "folders" else "items",
                    onShare = { sharePhotos(context, selectionRows()) },
                    onInfo = { infoTargets = selectionRows() },
                    onDelete = { deleteTargets = selectionRows() },
                    onTag = { openTagPicker() },
                    onClear = {
                        selectedFolders = emptySet()
                        selectedPhotoIds = emptySet()
                    },
                    onSelectAll = {
                        if (selectedFolders.isNotEmpty()) {
                            val allNames = if (homeQuery.isBlank()) {
                                uiState.albums.map { it.name }
                            } else {
                                filterAlbumsByName(uiState.albums, homeQuery).map { it.name }
                            }
                            selectedFolders = allNames.toSet()
                        } else {
                            selectedPhotoIds = visiblePhotos.map { it.id }.toSet()
                        }
                    }
                )
            } else {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = selectedAlbumTitle
                                ?: if (isHome) "VGallery" else "Device Photos",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (uiState.selectedAlbum == null && uiState.totalCount > 0) {
                            // Items, folders, then how much space all of it takes — the aggregate
                            // the folder cards show one by one, so the home header is a real total
                            // instead of a mode label.
                            Text(
                                text = homeSummary(
                                    items = uiState.totalCount,
                                    folders = uiState.albums.size + uiState.tagAlbums.size,
                                    totalBytes = uiState.albums.sumOf { it.sizeBytes }
                                ),
                                color = TextMuted,
                                fontWeight = FontWeight.Normal,
                                fontSize = 11.sp
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (!isHome || uiState.selectedAlbum != null) {
                        IconButton(onClick = {
                            if (uiState.selectedAlbum != null) viewModel.backToAlbums() else onBack()
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = TextPrimary
                            )
                        }
                    }
                },
                actions = {
                    if (isHome && uiState.selectedAlbum == null && selectedFolders.isEmpty()) {
                        IconButton(onClick = {
                            showHomeSearch = !showHomeSearch
                            if (!showHomeSearch) homeQuery = ""
                        }) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search", tint = TextSecondary)
                        }
                    }
                    if (isHome && selectedFolders.isEmpty()) {
                        // Grid <-> line-by-line list for the folder being viewed, next to Delete.
                        if (uiState.selectedAlbum != null) {
                            IconButton(onClick = { listMode = !listMode }) {
                                Icon(
                                    imageVector = if (listMode) {
                                        Icons.Outlined.GridView
                                    } else {
                                        Icons.AutoMirrored.Outlined.ViewList
                                    },
                                    contentDescription = if (listMode) "Show as grid" else "Show as list",
                                    tint = TextSecondary
                                )
                            }
                        }
                        IconButton(onClick = onSettingsClick) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Settings",
                                tint = TextSecondary
                            )
                        }
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
            }
            }
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = { viewModel.pullRefresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
            when {
                !uiState.hasPermission && !uiState.isLoading -> PermissionPrompt(
                    onGrant = { permissionLauncher.launch(viewModel.requiredPermissions()) }
                )
                // A refresh must not swap the grid for a spinner: that unmounts it, and even a
                // remembered scroll state cannot show through an empty frame.
                uiState.isLoading && (
                    (uiState.selectedAlbum == null && uiState.albums.isEmpty()) ||
                        (uiState.selectedAlbum != null && uiState.photos.isEmpty())
                    ) -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Violet500)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(text = "Scanning device photos...", color = TextSecondary, fontSize = 13.sp)
                    }
                }
                uiState.selectedAlbum == null -> {
                    // Tabs stay visible even when a tab has nothing, so an empty Photos
                    // tab can never trap you away from the Videos tab.
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (isHome) {
                            HomeTabs(
                                selected = uiState.selectedTab,
                                onSelect = {
                                    viewModel.selectTab(it)
                                    onHomeTabChange(it)
                                }
                            )
                        }
                        if (uiState.albums.isEmpty() && uiState.tagAlbums.isEmpty()) {
                            EmptyState(
                                message = "No ${uiState.selectedTab.label.lowercase()} found on this device"
                            )
                        } else {
                            if (showHomeSearch) {
                                AnimatedVisibility(
                                    visible = true,
                                    enter = motionEnter(expandVertically = true),
                                    exit = motionExit(shrinkVertically = true),
                                ) {
                                    OutlinedTextField(
                                        value = homeQuery,
                                        onValueChange = { homeQuery = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        placeholder = {
                                            Text(
                                                text = "Search folders",
                                                color = TextMuted
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Search, contentDescription = null, tint = TextMuted)
                                        },
                                        trailingIcon = {
                                            if (homeQuery.isNotEmpty()) {
                                                IconButton(onClick = { homeQuery = "" }) {
                                                    Icon(Icons.Outlined.Clear, contentDescription = "Clear", tint = TextMuted)
                                                }
                                            }
                                        },
                                        singleLine = true,
                                        shape = SoftShape
                                    )
                                }
                            }
                            if (homeQuery.isBlank()) {
                                AlbumGrid(
                                    albums = uiState.albums,
                                    tagAlbums = uiState.tagAlbums,
                                    newFolders = uiState.newFolders,
                                    state = albumGridState,
                                    selected = selectedFolders,
                                    grouped = uiState.groupSimilarFolders,
                                    onAlbumClick = { album ->
                                        if (selectedFolders.isNotEmpty()) {
                                            selectedFolders = selectedFolders.toggle(album.name)
                                        } else {
                                            selectedPhotoIds = emptySet()
                                            viewModel.openAlbum(album.name)
                                        }
                                    },
                                    onAlbumLongClick = { album ->
                                        selectedFolders = selectedFolders + album.name
                                        folderMenuTarget = album
                                    },
                                    onTagClick = { card ->
                                        selectedPhotoIds = emptySet()
                                        selectedFolders = emptySet()
                                        viewModel.openTag(card.tag.id)
                                    },
                                    onTagLongClick = { card ->
                                        selectedPhotoIds = emptySet()
                                        selectedFolders = emptySet()
                                        tagMenuTarget = card
                                    },
                                )
                            } else {
                                // A query on home looks for *folders*, never loose files: this
                                // screen is a folder picker, so "IMG_2024" finds nothing on purpose
                                // and a folder name opens straight into its contents.
                                val matchingFolders = filterAlbumsByName(uiState.albums, homeQuery)
                                val matchingTags = uiState.tagAlbums.filter {
                                    it.tag.name.contains(homeQuery.trim(), ignoreCase = true)
                                }
                                if (matchingFolders.isEmpty() && matchingTags.isEmpty()) {
                                    EmptyState(message = "No folders match \"${homeQuery.trim()}\"")
                                } else {
                                    AlbumGrid(
                                        albums = matchingFolders,
                                        tagAlbums = matchingTags,
                                        newFolders = uiState.newFolders,
                                        state = searchAlbumGridState,
                                        selected = selectedFolders,
                                        onAlbumClick = { album ->
                                            if (selectedFolders.isNotEmpty()) {
                                                selectedFolders = selectedFolders.toggle(album.name)
                                            } else {
                                                selectedPhotoIds = emptySet()
                                                viewModel.openAlbum(album.name)
                                            }
                                        },
                                        onAlbumLongClick = { album ->
                                            selectedFolders = selectedFolders + album.name
                                            folderMenuTarget = album
                                        },
                                        onTagClick = { card ->
                                            selectedPhotoIds = emptySet()
                                            selectedFolders = emptySet()
                                            viewModel.openTag(card.tag.id)
                                        },
                                        onTagLongClick = { card ->
                                            selectedPhotoIds = emptySet()
                                            selectedFolders = emptySet()
                                            tagMenuTarget = card
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    val inTag = isTagAlbumKey(uiState.selectedAlbum)
                    val tagFolders = uiState.tagMemberFolders
                    when {
                        inTag && tagFolders.isEmpty() && uiState.photos.isEmpty() -> {
                            EmptyState(message = "Nothing in this tag yet")
                        }
                        !inTag && uiState.photos.isEmpty() -> {
                            EmptyState(message = "No media in this folder")
                        }
                        // Tag root: show tagged folders as cards (folder-wise, not flat files).
                        inTag && tagFolders.isNotEmpty() -> {
                            AlbumGrid(
                                albums = tagFolders,
                                tagAlbums = emptyList(),
                                newFolders = emptySet(),
                                state = folderGridState,
                                selected = selectedFolders,
                                onAlbumClick = { album ->
                                    if (selectedFolders.isNotEmpty()) {
                                        selectedFolders = selectedFolders.toggle(album.name)
                                    } else {
                                        selectedPhotoIds = emptySet()
                                        viewModel.openAlbum(album.name)
                                    }
                                },
                                onAlbumLongClick = { album ->
                                    selectedFolders = selectedFolders + album.name
                                    folderMenuTarget = album
                                },
                            )
                        }
                        else -> {
                            val onPhotoClick: (Int) -> Unit = { gridIndex ->
                                val id = visiblePhotos.getOrNull(gridIndex)?.id
                                if (id != null) {
                                    if (selectedPhotoIds.isNotEmpty()) {
                                        selectedPhotoIds = selectedPhotoIds.toggle(id)
                                    } else {
                                        searchViewerPhotos = null
                                        viewerIndex = gridIndex
                                    }
                                }
                            }
                            val onPhotoLongClick: (Int) -> Unit = { gridIndex ->
                                visiblePhotos.getOrNull(gridIndex)?.let {
                                    selectedPhotoIds = selectedPhotoIds + it.id
                                    mediaMenuTarget = it
                                }
                            }
                            if (listMode) {
                                MediaList(
                                    photos = visiblePhotos,
                                    state = folderListState,
                                    selectedIds = selectedPhotoIds,
                                    onPhotoClick = onPhotoClick,
                                    onPhotoLongClick = onPhotoLongClick
                                )
                            } else {
                                PhotoGrid(
                                    photos = visiblePhotos,
                                    state = folderGridState,
                                    selectedIds = selectedPhotoIds,
                                    onPhotoClick = onPhotoClick,
                                    onPhotoLongClick = onPhotoLongClick
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }

    // Full view: continuous vertical feed with everything, overlaid on the gallery.
    // A dark island: the viewer is black in every theme, because a photograph judged against a
    // light backdrop reads wrong — but it keeps the accent the user chose.
    if (viewerIndex >= 0 && viewerIndex < viewerPhotos.size) {
        DarkViewerTheme {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ViewerBackdrop)
            ) {
                DevicePhotoViewer(
                    photos = viewerPhotos,
                    startIndex = viewerIndex,
                    title = uiState.selectedAlbum ?: "",
                    autoplaySeconds = uiState.autoplaySeconds,
                    onDismiss = { dismissViewer() },
                    onChromeVisibleChange = onViewerChromeVisible,
                )
            }
        }
    }

    // Shared delete confirmation for grid + folder selections.
    DeleteConfirmDialog(
        targets = deleteTargets,
        onConfirm = { targets ->
            deleteTargets = null
            performDelete(targets)
        },
        onDismiss = { deleteTargets = null }
    )

    // (Move-to-folder dialog removed: move option is gone.)


    // Shared details sheet for grid + folder selections.
    infoTargets?.let { infos ->
        ModalBottomSheet(
            onDismissRequest = { infoTargets = null },
            containerColor = SurfaceVariant
        ) {
            MediaDetailsSheet(photos = infos)
        }
    }

    // ── Long-press menus ─────────────────────────────────────────────────────────────────
    // One sheet at a time: opening a sheet sets its target, and closing it clears that target.

    mediaMenuTarget?.let { photo ->
        val menuUris = listOf(photo.uri)
        ContextMenuSheet(
            title = photo.name,
            subtitle = mediaMenuSubtitle(photo),
            items = listOf(
                syncItem(menuUris),
                ContextMenuItem(
                    label = "Add to tag",
                    icon = Icons.Outlined.Label,
                    onClick = { openTagPicker(listOf(photo)) },
                ),
                ContextMenuItem(
                    label = "Share",
                    icon = Icons.Outlined.Share,
                    onClick = { shareUris(context, menuUris, listOf(photo.mimeType)) },
                ),
                ContextMenuItem(
                    label = "Properties",
                    icon = Icons.Outlined.Info,
                    onClick = { infoTargets = listOf(photo) },
                ),
                ContextMenuItem(
                    label = "Delete",
                    icon = Icons.Outlined.Delete,
                    destructive = true,
                    onClick = { deleteTargets = listOf(photo) },
                ),
            ),
            onDismissRequest = { mediaMenuTarget = null },
        )
    }

    folderMenuTarget?.let { album ->
        ContextMenuSheet(
            title = album.name,
            subtitle = folderMenuSubtitle(album),
            items = listOf(
                // A whole album keeps its name as a TeleDrive folder, like folder upload on the PC.
                syncItem(viewModel.photosInFolders(setOf(album.name)).map { it.uri }, "/${album.name}"),
                ContextMenuItem(
                    label = "Add to tag",
                    icon = Icons.Outlined.Label,
                    onClick = {
                        openTagPicker(
                            mediaTargets = null,
                            folders = setOf(album.name),
                        )
                    },
                ),
                ContextMenuItem(
                    label = "Properties",
                    icon = Icons.Outlined.Info,
                    onClick = { folderProperties = album },
                ),
                ContextMenuItem(
                    label = "Move contents to Trash",
                    icon = Icons.Outlined.Delete,
                    destructive = true,
                    onClick = { folderTrashTarget = album },
                ),
            ),
            onDismissRequest = { folderMenuTarget = null },
        )
    }

    tagMenuTarget?.let { card ->
        ContextMenuSheet(
            title = card.tag.name,
            subtitle = "Tag · ${card.count} items",
            items = listOf(
                syncItem(
                    viewModel.photosInFolders(card.tag.folderNames).map { it.uri } +
                        uiState.photos.filter { it.uri.toString() in card.tag.mediaUris }.map { it.uri }
                ),
                ContextMenuItem(
                    label = "Add to tag",
                    icon = Icons.Outlined.Label,
                    onClick = {
                        openTagPicker(
                            mediaTargets = null,
                            folders = card.tag.folderNames.map { it.ifBlank { "Unknown" } }.toSet(),
                        )
                    },
                ),
                ContextMenuItem(
                    label = "Properties",
                    icon = Icons.Outlined.Info,
                    onClick = { tagProperties = card },
                ),
            ),
            onDismissRequest = { tagMenuTarget = null },
        )
    }

    folderProperties?.let { album ->
        PropertiesSheet(
            title = album.name,
            rows = listOf(
                "Items" to album.count.toString(),
                "Size" to formatBytes(album.sizeBytes),
                "Modified" to formatMediaDate(album.latestDateModified),
                "Path" to "MediaStore · ${album.name}",
            ),
            onDismissRequest = { folderProperties = null },
        )
    }

    tagProperties?.let { card ->
        PropertiesSheet(
            title = card.tag.name,
            rows = listOf(
                "Kind" to "Tag folder",
                "Items" to card.count.toString(),
                "Tagged files" to card.tag.mediaUris.size.toString(),
                "Tagged folders" to card.tag.folderNames.size.toString(),
            ),
            onDismissRequest = { tagProperties = null },
        )
    }

    folderTrashTarget?.let { album ->
        val rows = viewModel.photosInFolders(setOf(album.name))
        AlertDialog(
            onDismissRequest = { folderTrashTarget = null },
            containerColor = SurfaceVariant,
            title = { Text("Move \"${album.name}\" contents to Trash?", color = TextPrimary) },
            text = {
                Text(
                    text = if (rows.isEmpty()) {
                        "Nothing in this folder is visible in the gallery, so there is nothing to trash."
                    } else {
                        "${rows.size} items (${formatBytes(rows.sumOf { it.size })}) will be moved to Trash. " +
                            "You can restore them within 30 days."
                    },
                    color = TextSecondary,
                )
            },
            confirmButton = {
                if (rows.isNotEmpty()) {
                    TextButton(onClick = {
                        folderTrashTarget = null
                        performDelete(rows)
                    }) {
                        Text("Move to trash", color = ErrorRed)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { folderTrashTarget = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    if (showTagPicker) {
        AlertDialog(
            onDismissRequest = {
                showTagPicker = false
                tagPickerTarget = null
            },
            containerColor = SurfaceVariant,
            title = { Text("Add to tag", color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    uiState.allTags.forEach { tag ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(SoftShape)
                                .clickable { addToTag(tag.id, tag.name) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Label,
                                contentDescription = null,
                                tint = Violet400,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(tag.name, color = TextPrimary, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {
                    showTagPicker = false
                    tagPickerTarget = null
                }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }
    } // root Box
}

/** What "Add to tag" will tag: specific files, or whole folders by name. */
private data class TagPickerTarget(
    val media: List<DevicePhotoRow>? = null,
    val folders: Set<String> = emptySet(),
)

@Composable
private fun PermissionPrompt(onGrant: () -> Unit) {
    val context = LocalContext.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.PhotoLibrary,
                contentDescription = null,
                tint = TextDisabled,
                modifier = Modifier.size(72.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Allow photo access",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "VGallery will auto-show all device photos folder-wise, like Google Photos. No manual folder pick needed.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onGrant,
                colors = ButtonDefaults.buttonColors(containerColor = Violet500)
            ) {
                Text("Allow access", color = OnAccent)
            }
            // Android stops showing the dialog after "Don't ask again", and a device policy can block
            // it from the start — without this the only way out would be reinstalling.
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(onClick = { openAppSettings(context) }) {
                Text("Open app settings", color = TextMuted, fontSize = 13.sp)
            }
        }
    }
}

/** Sends the user to this app's system settings page, the fallback when the dialog won't show. */
internal fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * A thumbnail that never animates: GIF/animated WebP stays frozen on its first
 * frame (only the full-view middle image plays). Saves battery in grids.
 *
 * Still images go through [gridImageRequest] (MediaStore thumbnail / subsampled
 * decode at [THUMB_PX]) so multi‑MB photos don't stall the folder grid.
 */
@Composable
internal fun StaticGalleryImage(
    uri: android.net.Uri,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    isVideo: Boolean = false
) {
    val context = LocalContext.current
    val request = remember(uri, isVideo) {
        if (isVideo) {
            // Videos: VideoFrameDecoder with a bounded size (not a full-res frame grab).
            ImageRequest.Builder(context)
                .data(uri)
                .size(THUMB_PX, THUMB_PX)
                .precision(Precision.INEXACT)
                .memoryCacheKey("sgv|$uri|$THUMB_PX")
                .diskCacheKey("sgv|$uri|$THUMB_PX")
                .crossfade(false)
                .build()
        } else {
            gridImageRequest(context, uri)
        }
    }
    val painter = rememberAsyncImagePainter(model = request)
    // NOTE: painter.state is a StateFlow — it must be collected, plain reads never update.
    val painterState by painter.state.collectAsState()
    LaunchedEffect(painterState) {
        ((painterState as? AsyncImagePainter.State.Success)?.result?.image as? DrawableImage)
            ?.drawable?.let { (it as? Animatable)?.stop() }
    }
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = modifier
    )
}

@Composable
internal fun EmptyState(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.animateEntrance(),
        ) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = null,
                tint = TextDisabled,
                modifier = Modifier.size(64.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = message, color = TextMuted)
        }
    }
}

private val HomeTab.label: String
    get() = when (this) {
        HomeTab.PHOTOS -> "Photos"
        HomeTab.VIDEOS -> "Videos"
    }

private val HomeTab.icon: ImageVector
    get() = when (this) {
        HomeTab.PHOTOS -> Icons.Outlined.PhotoLibrary
        HomeTab.VIDEOS -> Icons.Outlined.Videocam
    }

/**
 * Home's two tabs: Photos (still images) and Videos (videos, GIFs, animated WebPs).
 * Switching happens from the cached scan, so there is no rescan and no spinner.
 */
@Composable
internal fun HomeTabs(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    TabRow(
        selectedTabIndex = selected.ordinal,
        containerColor = Color.Transparent,
        contentColor = Violet400
    ) {
        HomeTab.entries.forEach { tab ->
            val isSelected = tab == selected
            // The indicator already glides; the label and icon follow it in colour.
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) Violet400 else TextMuted,
                animationSpec = motionSpec(Motion.Fast),
                label = "homeTabColor",
            )
            Tab(
                selected = isSelected,
                onClick = { onSelect(tab) },
                modifier = Modifier.height(36.dp),
                selectedContentColor = Violet400,
                unselectedContentColor = TextMuted
            ) {
                // Icon and label side by side: a short bar instead of a stacked two-line one.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.label,
                        color = contentColor,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumGrid(
    albums: List<DeviceAlbum>,
    newFolders: Set<String>,
    onAlbumClick: (DeviceAlbum) -> Unit,
    selected: Set<String>,
    onAlbumLongClick: (DeviceAlbum) -> Unit,
    state: LazyGridState = rememberLazyGridState(),
    grouped: Boolean = false,
    tagAlbums: List<TagAlbumCard> = emptyList(),
    onTagClick: (TagAlbumCard) -> Unit = {},
    onTagLongClick: (TagAlbumCard) -> Unit = {},
) {
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (tagAlbums.isNotEmpty()) {
            item(key = "tags-heading", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "Tags",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            items(tagAlbums, key = { "tag/${it.tag.id}" }) { card ->
                TagAlbumCardView(
                    card = card,
                    onClick = { onTagClick(card) },
                    onLongClick = { onTagLongClick(card) },
                    modifier = Modifier.animateItem(),
                )
            }
            if (albums.isNotEmpty()) {
                item(key = "folders-heading", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "Folders",
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        if (grouped) {
            // Similar names under one heading. A folder with no relatives is drawn on its own,
            // exactly as it is ungrouped, so the grid only changes where a family exists.
            groupAlbums(albums).forEach { family ->
                if (family.isFamily) {
                    // A directory name can never contain a slash, so this key cannot collide
                    // with a folder's own name in the same grid.
                    item(key = "group/${family.title}", span = { GridItemSpan(maxLineSpan) }) {
                        AlbumGroupHeading(family)
                    }
                }
                items(family.albums, key = { it.name }) { album ->
                    AlbumCard(
                        album = album,
                        isNew = album.name in newFolders,
                        isSelected = album.name in selected,
                        onAlbumClick = onAlbumClick,
                        onAlbumLongClick = onAlbumLongClick,
                        modifier = Modifier.animateItem()
                    )
                }
            }
        } else {
            items(albums, key = { it.name }) { album ->
                AlbumCard(
                    album = album,
                    isNew = album.name in newFolders,
                    isSelected = album.name in selected,
                    onAlbumClick = onAlbumClick,
                    onAlbumLongClick = onAlbumLongClick,
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagAlbumCardView(
    card: TagAlbumCard,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(SoftShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, SoftShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(SoftShape)
                .background(SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val cover = card.coverUri
            if (cover != null) {
                StaticGalleryImage(
                    uri = cover,
                    isVideo = false,
                    contentDescription = card.tag.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Label,
                    contentDescription = null,
                    tint = TextDisabled,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Label,
                contentDescription = null,
                tint = Violet400,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = card.tag.name,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Text(text = "${card.count} items", color = TextMuted, fontSize = 10.sp, lineHeight = 11.sp)
    }
}

/** The heading over a family of folders: the shared name, and how many folders it collected. */
@Composable
private fun AlbumGroupHeading(family: AlbumGroup) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = family.title,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = if (family.albums.size == 1) "1 folder" else "${family.albums.size} folders",
            color = TextMuted,
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}

/** One folder card: its cover, a green dot while it is new, name, item count and size. */
@Composable
internal fun AlbumCard(
    album: DeviceAlbum,
    isNew: Boolean,
    isSelected: Boolean,
    onAlbumClick: (DeviceAlbum) -> Unit,
    onAlbumLongClick: (DeviceAlbum) -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    // Selection is a state change, so the ring eases in instead of snapping.
    val borderWidth by animateDpAsState(
        targetValue = if (isSelected) 2.dp else 1.dp,
        animationSpec = motionSpec(Motion.Standard),
        label = "albumBorderWidth",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) Violet500 else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = motionSpec(Motion.Standard),
        label = "albumBorderColor",
    )
    Column(
        modifier = modifier
            .clip(SoftShape)
            .pressScale(interactionSource, pressedScale = 0.97f)
            // A card: its own surface and a thin outline, so each folder reads as one tile.
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(
                width = borderWidth,
                color = borderColor,
                shape = SoftShape,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = { onAlbumClick(album) },
                onLongClick = { onAlbumLongClick(album) }
            )
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 4.dp)
    ) {
        Box {
            StaticGalleryImage(
                uri = album.coverUri,
                isVideo = album.coverIsVideo,
                contentDescription = album.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(SoftShape)
                    .background(SurfaceVariant)
            )
            // A folder added since the last scan carries a green dot until it is opened.
            if (isNew) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(10.dp)
                        .clip(SoftShape)
                        .background(NewFolderDot)
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = Violet400,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = album.name,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 21.dp, end = 2.dp, bottom = 0.dp),
        ) {
            Text(
                text = if (album.count == 1) "1 item" else "${album.count} items",
                color = TextMuted,
                fontSize = 10.sp,
                lineHeight = 11.sp,
            )
            if (album.sizeBytes > 0L) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = formatBytes(album.sizeBytes),
                    color = TextMuted.copy(alpha = 0.7f),
                    fontSize = 10.sp,
                    lineHeight = 11.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhotoGrid(
    photos: List<DevicePhotoRow>,
    onPhotoClick: (Int) -> Unit,
    selectedIds: Set<Long>,
    onPhotoLongClick: (Int) -> Unit,
    state: LazyGridState = rememberLazyGridState(),
) {
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items(photos.size, key = { photos[it].id }) { index ->
            val photo = photos[index]
            val isSelected = photo.id in selectedIds
            val interactionSource = remember { MutableInteractionSource() }
            val selectionBorder by animateDpAsState(
                targetValue = if (isSelected) 2.dp else 0.dp,
                animationSpec = motionSpec(Motion.Standard),
                label = "photoSelectionBorder",
            )
            Box(
                modifier = Modifier
                    .animateItem()
                    .aspectRatio(1f)
                    .background(SurfaceVariant)
                    .pressScale(interactionSource, pressedScale = 0.96f)
                    .then(
                        if (selectionBorder > 0.dp) Modifier.border(selectionBorder, Violet500) else Modifier
                    )
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = { onPhotoClick(index) },
                        onLongClick = { onPhotoLongClick(index) }
                    )
            ) {
                StaticGalleryImage(
                    uri = photo.uri,
                    isVideo = photo.isVideo,
                    contentDescription = photo.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (photo.isVideo) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(20.dp)
                    )
                    if (photo.durationMs > 0) {
                        Text(
                            text = formatGridDuration(photo.durationMs),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 10.sp,
                            style = MaterialTheme.typography.labelSmall.copy(
                                shadow = Shadow(
                                    color = Color.Black.copy(alpha = 0.8f),
                                    offset = Offset(1f, 1f),
                                    blurRadius = 3f
                                )
                            ),
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                        )
                    }
                }
                // GIF / animated-WebP chip: proves the app recognized it as playable.
                if (!photo.isVideo && (photo.mimeType == "image/gif" || photo.isAnimatedWebp)) {                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "GIF",
                            color = Color.White,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.35f))
                    )
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * The same folder contents as [PhotoGrid], one file per line: a thumbnail, the file's title and
 * its size, so a folder reads like a file manager. Tapping and long-pressing behave exactly like
 * the grid, so selection, Trash and Move work the same here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaList(
    photos: List<DevicePhotoRow>,
    onPhotoClick: (Int) -> Unit,
    selectedIds: Set<Long>,
    onPhotoLongClick: (Int) -> Unit,
    state: LazyListState = rememberLazyListState(),
) {
    LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
            val isSelected = photo.id in selectedIds
            val interactionSource = remember { MutableInteractionSource() }
            val rowBackground by animateColorAsState(
                targetValue = if (isSelected) Violet500.copy(alpha = 0.18f) else Color.Transparent,
                animationSpec = motionSpec(Motion.Standard),
                label = "listSelectionBackground",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBackground)
                    .pressScale(interactionSource, pressedScale = 0.98f)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = { onPhotoClick(index) },
                        onLongClick = { onPhotoLongClick(index) }
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(SoftShape)
                        .background(SurfaceVariant)
                ) {
                    StaticGalleryImage(
                        uri = photo.uri,
                        isVideo = photo.isVideo,
                        contentDescription = photo.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (photo.isVideo) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = photo.name,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = formatBytes(photo.size),
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
                if (isSelected) {
                    Spacer(modifier = Modifier.width(12.dp))
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = "Selected",
                        tint = Violet500,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        }
    }
}

private fun formatGridDuration(millis: Long): String {
    if (millis <= 0) return "0:00"
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

/**
 * The line under a media menu's title, Windows-style: `size · resolution` for a photo (the
 * MediaStore shape, or "Video" + its length for a video). Unknown parts are left out rather
 * than shown as a dash.
 */
private fun mediaMenuSubtitle(photo: DevicePhotoRow): String {
    val parts = mutableListOf<String>()
    if (photo.isVideo) {
        parts += "Video"
        if (photo.durationMs > 0) parts += formatGridDuration(photo.durationMs)
    } else {
        val resolution = formatResolution(photo.width, photo.height)
        if (resolution != "—") parts += resolution
    }
    if (photo.size > 0L) parts += formatBytes(photo.size)
    return parts.joinToString(" · ")
}

/** `128 items · 412 MB` for a folder's menu header. */
private fun folderMenuSubtitle(album: DeviceAlbum): String {
    val base = "${album.count} items"
    return if (album.sizeBytes > 0L) "$base · ${formatBytes(album.sizeBytes)}" else base
}

/**
 * MediaStore's aspect ratio (width / height), used to lay a feed item out *before* its bitmap
 * decodes. Without it every item starts at zero height and the whole list re-measures as the
 * images land — that reflow is what made long flings stutter. Clamped so a bogus row can never
 * produce an absurd item; null when the device reports no usable size.
 */
private fun knownAspectRatio(width: Int, height: Int): Float? {
    if (width <= 0 || height <= 0) return null
    return (width.toFloat() / height.toFloat()).coerceIn(0.25f, 4f)
}

/**
 * How tall one feed item is on screen before the feed has measured it: the full width over the
 * item's own aspect ratio, which is how every item in the feed is laid out. Zero when nothing is
 * known about the shape — the measurement then has the last word.
 */
private fun feedItemHeightPx(
    photo: DevicePhotoRow,
    videoAspects: Map<Long, Float>,
    widthPx: Int
): Int {
    val aspect = if (photo.isVideo) {
        videoAspects[photo.id] ?: knownAspectRatio(photo.width, photo.height) ?: (16f / 9f)
    } else {
        knownAspectRatio(photo.width, photo.height)
    }
    if (aspect == null || aspect <= 0f || widthPx <= 0) return 0
    return (widthPx / aspect).roundToInt()
}

/**
 * Global feed gesture, Google Drive PDF-viewer style.
 *
 * Runs on the Initial pass so it decides before the item's tap/play detector and before the
 * feed's scroll. Two fingers pinch the whole feed about the centroid; while zoomed, a sideways
 * drag pans. Vertical drags are never consumed, so the feed keeps scrolling through every item —
 * including during a diagonal drag, which pans and scrolls at the same time. At 1x only
 * two-finger pinches are handled, so one-finger drags stay plain list scrolling.
 */
private fun Modifier.feedZoomGesture(state: FeedZoomState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pressed >= 2) {
                state.pinch(event.calculateZoom(), event.calculateCentroid().x)
                event.changes.forEach { it.consume() }
            } else if (pressed == 1 && state.isZoomed) {
                event.changes.firstOrNull { it.pressed }?.let { change ->
                    // Read raw positions: a diagonal drag may already be consumed by the feed's
                    // scroll, and positionChange() would then report zero and stop the pan.
                    val dx = change.position.x - change.previousPosition.x
                    val dy = change.position.y - change.previousPosition.y
                    if (dx != 0f) {
                        state.panBy(dx)
                        // Consume only a sideways drag; a diagonal drag still scrolls vertically.
                        if (abs(dx) > abs(dy)) change.consume()
                    }
                }
            }
        }
    }
}

/**
 * One video inside the continuous feed: full-width like every photo, as many
 * per screen as fit. A poster frame shows until the item is tapped; tapping binds
 * the shared player and plays, everything else stays paused.
 */
@Composable
private fun FeedVideoItem(
    photo: DevicePhotoRow,
    isPlaying: Boolean,
    uiVisible: Boolean,
    exoPlayer: ExoPlayer,
    videoAspects: MutableMap<Long, Float>,
    onTogglePlay: () -> Unit,
    onDoubleTapChrome: () -> Unit,
    poster: Any? = null,
) {
    // MediaStore's own shape first, so the box is the right size before anything decodes and the
    // feed never re-measures mid-fling; the player's report takes over once it plays.
    val aspect = videoAspects[photo.id]
        ?: knownAspectRatio(photo.width, photo.height)
        ?: (16f / 9f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .background(Color.Black)
            .clipToBounds()
    ) {
        // Poster frame underneath, always visible: it shows while the video loads and whenever
        // this is not the item being played.
        if (poster != null) {
            coil3.compose.AsyncImage(
                model = poster,
                contentDescription = photo.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            StaticGalleryImage(
                uri = photo.uri,
                isVideo = true,
                contentDescription = photo.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (!isPlaying) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = "Play video",
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
            )
            if (photo.durationMs > 0) {
                Text(
                    text = formatGridDuration(photo.durationMs),
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 9.sp,
                    style = MaterialTheme.typography.labelSmall.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.8f),
                            offset = Offset(1f, 1f),
                            blurRadius = 3f
                        )
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }
        }
        // The player exists only while this is the item being played. An idle PlayerView drew its
        // own black shutter over the poster — which is why videos stayed black — and a stack of
        // them made long flings stutter.
        if (isPlaying) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        // A SurfaceView inside a scrolling list can lag behind the view hierarchy;
                        // this is media3's own workaround for exactly that when hosted in Compose.
                        setEnableComposeSurfaceSyncWorkaround(true)
                        // No black shutter: the poster stays visible until the first frame lands.
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { playerView -> playerView.player = exoPlayer },
                onRelease = { playerView -> playerView.player = null },
                modifier = Modifier.fillMaxSize()
            )
        }
        // Transparent tap layer above the player (Android views swallow touches,
        // so without this, taps on a video never toggle playback).
        // Double-tap anywhere toggles the chrome via the feed's own detector.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(photo.id) {
                    detectTapGestures(
                        onTap = { onTogglePlay() },
                        onDoubleTap = { onDoubleTapChrome() }
                    )
                }
        )
        // While this is the item playing, the time left counts down in the corner — the length
        // itself is already on the poster before playback starts, so repeating it here would just
        // take room away from the picture.
        if (isPlaying) {
            var positionMs by remember { mutableLongStateOf(0L) }
            var reportedMs by remember { mutableLongStateOf(0L) }
            LaunchedEffect(exoPlayer, photo.id) {
                while (true) {
                    positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val reported = exoPlayer.duration
                    reportedMs = if (reported > 0L) reported else 0L
                    delay(200)
                }
            }
            val totalMs = if (reportedMs > 0L) reportedMs else photo.durationMs
            if (totalMs > 0L) {
                Text(
                    text = formatGridDuration((totalMs - positionMs).coerceAtLeast(0L)),
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 9.sp,
                    style = MaterialTheme.typography.labelSmall.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.8f),
                            offset = Offset(1f, 1f),
                            blurRadius = 3f
                        )
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }
        }
        if (uiVisible) {
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 8.dp)
                    .size(40.dp)
                    .clip(SoftShape)
                    .background(Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Where a full-view feed's media comes from when it is not the device's own MediaStore (TeleDrive
 * uses this): the same feed, scroll, zoom, autoplay and chrome, with these few things swapped.
 */
internal class FeedSource(
    val newPlayer: (android.content.Context) -> ExoPlayer,
    /** A still to show under a video that is not playing. */
    val poster: (DevicePhotoRow) -> Any?,
    /** A local file of an animated image, for the platform GIF/WebP decoder. */
    val animatedFile: suspend (DevicePhotoRow) -> java.io.File?,
    val share: (DevicePhotoRow) -> Unit,
    val delete: (DevicePhotoRow) -> Unit,
    val deleteWarning: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicePhotoViewer(
    photos: List<DevicePhotoRow>,
    startIndex: Int,
    title: String,
    autoplaySeconds: Int,
    onDismiss: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit = {},
    source: FeedSource? = null,
    viewModel: DeviceGalleryViewModel? = if (source == null) hiltViewModel() else null,
) {
    // Drive-PDF style: one continuous vertical feed, every photo full-width back to back,
    // starting at the tapped photo. Square photos stack several per screen.
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0))
    )
    // Side counter + center detection: the item closest to the viewport middle.
    // Only that item plays (animated WebP/GIF); the rest stay paused.
    val currentIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { item ->
                abs((item.offset + item.size / 2) - viewportCenter)
            }?.index ?: 0
        }
    }
    // Decode at 2x screen width (aspect kept): visually identical on-screen,
    // but a fraction of the memory — this is what makes the feed butter smooth.
    // Full originals stay untouched in storage; nothing is compressed there.
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val targetWidthPx = remember(configuration, density) {
        with(density) { (configuration.screenWidthDp.dp * 2).roundToPx() }.coerceAtLeast(1)
    }
    // The sliver between feed items, shared by the list and by autoplay's step, so the distance an
    // item has to travel and the gap it travels over are the same measurement.
    val feedGap = 2.dp
    val feedGapPx = remember(density) { with(density) { feedGap.roundToPx() } }
    // Start immersive (chrome + app bottom tabs hidden); double-tap restores them.
    var uiVisible by remember { mutableStateOf(false) }
    // One global pinch-zoom (1x-10x) owned by the feed, Google Drive PDF-viewer style.
    val feedZoom = remember { FeedZoomState() }
    // derivedStateOf so the feed only recomposes when the zoom *starts or ends*, never on every
    // pinch frame; at 1x the list then needs no render layer at all.
    val zoomed by remember { derivedStateOf { feedZoom.isZoomed } }
    // Fresh toggle inside gesture detectors (pointerInput blocks outlive recompositions).
    val toggleChrome = rememberUpdatedState({ uiVisible = !uiVisible })
    LaunchedEffect(uiVisible) { onChromeVisibleChange(uiVisible) }
    DisposableEffect(Unit) {
        onChromeVisibleChange(false)
        onDispose { onChromeVisibleChange(true) }
    }
    // Playback follows the tapped item (Google Photos style) unless Autoplay is running, which
    // walks the whole feed: videos to their end, stills on a timer.
    var playingIndex by remember {
        mutableIntStateOf(startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)))
    }
    // Autoplay: plays the feed one item after another — videos to their end, stills and
    // animations for as long as the user chose — each item coming to the middle as it plays.
    var autoPlay by remember { mutableStateOf(false) }
    // The item autoplay last settled on: a step arriving from the item just before it glides over,
    // anything else is the start of a run (or a tap) and the place is taken without animating.
    var autoplayAnchor by remember { mutableIntStateOf(-1) }
    // Delete / info UI state.
    var pendingDelete by remember { mutableStateOf<DevicePhotoRow?>(null) }
    var infoPhoto by remember { mutableStateOf<DevicePhotoRow?>(null) }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    /** Moves items to Trash and toasts the outcome. */
    fun performDelete(targets: List<DevicePhotoRow>) {
        if (source != null) {
            targets.forEach(source.delete)
            return
        }
        viewModel?.moveToTrash(targets) { ok, msg ->
            toast(msg)
            if (ok) viewModel.refreshAfterDelete()
        }
    }

    fun confirmDelete(photo: DevicePhotoRow) {
        pendingDelete = photo
    }

    /** Autoplay step: hand playback to the next item (the feed then brings it to the middle). */
    fun advanceAutoPlay() {
        if (!autoPlay) return
        val next = playingIndex + 1
        if (next > photos.lastIndex) {
            autoPlay = false
            toast("Autoplay finished")
            return
        }
        playingIndex = next
    }

    /** Tap on one item: play it, or pause it — pausing also stops an autoplay run. */
    fun togglePlay(index: Int) {
        if (index == playingIndex) {
            playingIndex = -1
            autoPlay = false
        } else {
            playingIndex = index
        }
    }

    /** The autoplay button: start from whatever the feed is showing now, or stop the run. */
    fun toggleAutoPlay() {
        if (autoPlay) {
            autoPlay = false
            return
        }
        if (photos.isNotEmpty()) playingIndex = currentIndex
        autoPlay = true
    }

    // The player callback outlives recomposition, so it always runs the newest step.
    val advanceAutoPlayRef = rememberUpdatedState(newValue = { advanceAutoPlay() })
    // One shared player for inline videos: the tapped video binds and plays,
    // everything else stays paused. Aspect is learned per video once it plays.
    val videoAspects = remember { mutableStateMapOf<Long, Float>() }
    var playingVideoId by remember { mutableLongStateOf(-1L) }
    val exoPlayer = remember(context) {
        (source?.newPlayer?.invoke(context) ?: ExoPlayer.Builder(context).build()).apply {
            // Handle audio focus (and the duck/pause that follows a call or another app
            // starting to play) like a real media session, and say what we are playing.
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
        }
    }
    // A player that keeps decoding while the app is in the background would keep
    // playing video and audio from the feed after the user left the app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspects[playingVideoId] =
                        videoSize.width.toFloat() / videoSize.height.toFloat()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // A finished video hands over to the next item while autoplay runs
                // (advanceAutoPlay is a no-op when it is off).
                if (playbackState == Player.STATE_ENDED) advanceAutoPlayRef.value()
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.stop()
            exoPlayer.release()
        }
    }
    // Loads by the item's identity, not by its position: the list can change under an open
    // viewer (a delete moves every later item one slot up), and a positional key would then
    // hand playback to a different photo entirely. playingId is the item the player is bound
    // to, so a list change can be told apart from the user moving.
    var playingId by remember {
        mutableLongStateOf(photos.getOrNull(startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)))?.id ?: -1L)
    }
    // The list itself changed (delete inside the viewer, a refresh under it): follow the item
    // being played by identity, and drop playback when that item is gone. Declared before the
    // load effect, so it has already corrected playingIndex by the time that one runs.
    LaunchedEffect(photos) {
        if (playingIndex < 0) return@LaunchedEffect
        val indexNow = photos.indexOfFirst { it.id == playingId }
        if (indexNow != playingIndex) playingIndex = indexNow
        if (indexNow < 0) autoPlay = false
    }
    LaunchedEffect(photos, playingIndex) {
        val item = photos.getOrNull(playingIndex)
        // The player already holds this video (only its position moved, or it was re-tapped):
        // reloading would restart it from the first frame.
        val alreadyBound = item?.isVideo == true && playingVideoId == item.id &&
            (exoPlayer.playbackState == Player.STATE_READY ||
                exoPlayer.playbackState == Player.STATE_BUFFERING)
        if (alreadyBound) {
            exoPlayer.playWhenReady = true
            return@LaunchedEffect
        }
        playingId = item?.id ?: -1L
        if (item?.isVideo == true) {
            playingVideoId = item.id
            exoPlayer.setMediaItem(androidx.media3.common.MediaItem.fromUri(item.uri))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        } else {
            playingVideoId = -1L
            exoPlayer.pause()
        }
    }
    // The shared player keeps playing when its item scrolls off-screen (the PlayerView is
    // released, the player is not), so a video would carry on from outside the viewport.
    // Watch the playing item's visibility and hand playback back when it leaves. Skipped while
    // autoplay runs: a step deliberately plays the next item before the glide brings it into view.
    LaunchedEffect(listState, playingIndex, autoPlay) {
        if (playingIndex < 0 || autoPlay) return@LaunchedEffect
        val index = playingIndex
        var seenVisible = false
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.any { it.index == index }
        }
            .distinctUntilChanged()
            .collect { visible ->
                if (visible) {
                    seenVisible = true
                } else if (seenVisible && playingIndex == index) {
                    exoPlayer.pause()
                    playingIndex = -1
                }
            }
    }
    // Autoplay pacing: a still (or an animation) holds the screen for the seconds the user chose in
    // Settings, while a video is advanced by the player the instant it ends. The timer here is only
    // a safety net for a video that never reports its end — a codec the device cannot decode to the
    // last frame.
    LaunchedEffect(autoPlay, playingIndex) {
        if (!autoPlay) return@LaunchedEffect
        val item = photos.getOrNull(playingIndex) ?: return@LaunchedEffect
        val startedAt = playingIndex
        delay(autoplayDwellMs(item.isVideo, item.isMotionImage, item.durationMs, autoplaySeconds))
        // Still on the same item after the wait: nothing ended on its own, so move on.
        if (playingIndex == startedAt) advanceAutoPlay()
    }
    /** How far one item has to move to own the middle of the screen, or 0 when it is already there. */
    fun offCentrePx(index: Int): Int {
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return 0
        return item.offset - (info.viewportSize.height - item.size) / 2
    }

    /** An item's height: what the feed has already measured, or what its shape says it will take. */
    fun itemHeightPx(index: Int, widthPx: Int): Int {
        val measured = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == index }
            ?.size ?: 0
        if (measured > 0) return measured
        val photo = photos.getOrNull(index) ?: return 0
        return feedItemHeightPx(photo, videoAspects, widthPx)
    }

    /**
     * The last pixel or two of a centring. An item's shape is right to within a pixel, but only a
     * measurement is exact — and this is the one place a run is allowed to settle, at its start.
     */
    suspend fun glideToCentre(index: Int, durationMs: Int) {
        val delta = offCentrePx(index)
        if (abs(delta) > 1) {
            listState.animateScrollBy(
                delta.toFloat(),
                tween(durationMillis = durationMs, easing = LinearOutSlowInEasing)
            )
        }
    }

    // Autoplay's own movement. The feed goes on showing as many items per screen as fit; what
    // travels is the middle, and it only ever travels down: the item being played is brought to the
    // middle, and every step after that glides from one middle to the next in a single movement.
    // Nothing jumps — not to the item first and not at the end of the glide.
    LaunchedEffect(autoPlay, playingIndex) {
        if (!autoPlay || playingIndex < 0) {
            autoplayAnchor = -1
            return@LaunchedEffect
        }
        val from = autoplayAnchor
        autoplayAnchor = playingIndex
        val info = listState.layoutInfo
        val viewport = info.viewportSize
        if (viewport.height <= 0) return@LaunchedEffect
        if (from != playingIndex - 1) {
            // A run starting, or a jump the user asked for with a tap: take the place without
            // animating, so the glide that follows leaves from somewhere known.
            val height = itemHeightPx(playingIndex, viewport.width)
            val destination =
                if (height in 1 until viewport.height) -((viewport.height - height) / 2) else 0
            listState.scrollToItem(playingIndex, destination)
            glideToCentre(playingIndex, autoplayGlideMs(autoplaySeconds).toInt())
            return@LaunchedEffect
        }
        // The item that should own the middle is on screen more often than not, and then its own
        // distance from there is the exact answer. Otherwise the step is half of the item that is
        // leaving plus half of the one arriving, plus the sliver between them — measured from
        // wherever the last one was left, since a finger may have scrolled during the run.
        val target = info.visibleItemsInfo.firstOrNull { it.index == playingIndex }
        val delta = if (target != null) {
            offCentrePx(playingIndex)
        } else {
            offCentrePx(from) +
                (itemHeightPx(from, viewport.width) + itemHeightPx(playingIndex, viewport.width)) / 2 +
                feedGapPx
        }
        if (delta > 0) {
            listState.animateScrollBy(
                delta.toFloat(),
                tween(
                    durationMillis = autoplayGlideMs(autoplaySeconds, delta).toInt(),
                    easing = LinearOutSlowInEasing
                )
            )
        }
    }
    // Immersive mode: hiding the UI also hides status + navigation bars,
    // so the whole display shows only images. Restored on dismiss.
    val view = LocalView.current
    LaunchedEffect(uiVisible) {
        val activity = view.context as? Activity ?: return@LaunchedEffect
        val controller = WindowInsetsControllerCompat(activity.window, view)
        if (uiVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            (view.context as? Activity)?.let { activity ->
                WindowInsetsControllerCompat(activity.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            ViewerTopBar(
                visible = uiVisible,
                title = title,
                photoCount = photos.size,
                current = photos.getOrNull(currentIndex),
                autoPlay = autoPlay,
                onDismiss = onDismiss,
                onToggleAutoPlay = { toggleAutoPlay() },
                onShare = { if (source != null) source.share(it) else sharePhotos(context, listOf(it)) },
                onInfo = { infoPhoto = it },
                onDelete = { confirmDelete(it) }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
                .clipToBounds()
                .feedZoomGesture(feedZoom)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { toggleChrome.value() })
                }
        ) {
            LazyColumn(
                state = listState,
                // One global pinch-zoom drives the whole feed: the scaled layer below zooms every
                // item together while this list keeps handling vertical scrolling. The layer is
                // only attached while zoomed — an identity layer would still be paid for on
                // every frame of a normal scroll.
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { feedZoom.onViewport(it.width) }
                    .then(
                        if (zoomed) {
                            Modifier.graphicsLayer {
                                scaleX = feedZoom.scale
                                scaleY = feedZoom.scale
                                translationX = feedZoom.offsetX
                                translationY = 0f
                            }
                        } else {
                            Modifier
                        }
                    ),
                verticalArrangement = Arrangement.spacedBy(feedGap)
            ) {
                itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
                    val isPlaying = index == playingIndex
                    if (photo.isVideo) {
                        FeedVideoItem(
                            photo = photo,
                            isPlaying = isPlaying,
                            uiVisible = uiVisible,
                            exoPlayer = exoPlayer,
                            videoAspects = videoAspects,
                            poster = source?.poster?.invoke(photo),
                            onTogglePlay = { togglePlay(index) },
                            onDoubleTapChrome = { toggleChrome.value() }
                        )
                    } else {
                    // Animated formats decode at 1x screen width: every frame is
                    // CPU-decoded, so a lighter decode is what makes playback smooth.
                    // Static photos keep 2x for sharp 10x zooming.
                    // INEXACT precision forces the fast power-of-2 decode path
                    // instead of a slow full-size decode + software scale-down.
                    val decodeWidth = if (photo.needsLightDecode) targetWidthPx / 2 else targetWidthPx
                    val request = remember(photo.id, decodeWidth) {
                        ImageRequest.Builder(context)
                            .data(photo.uri)
                            .size(Dimension.Pixels(decodeWidth), Dimension.Undefined)
                            .precision(Precision.INEXACT)
                            .crossfade(false)
                            .build()
                    }
                    val painter = rememberAsyncImagePainter(model = request)
                    // NOTE: painter.state is a StateFlow — it must be collected.
                    val painterState by painter.state.collectAsState()
                    // Only the opened/tapped photo plays; scrolling never auto-starts others.
                    LaunchedEffect(painterState, isPlaying) {
                        val drawable = ((painterState as? AsyncImagePainter.State.Success)
                            ?.result?.image as? DrawableImage)
                            ?.drawable as? Animatable
                            ?: return@LaunchedEffect
                        if (isPlaying) {
                            if (!drawable.isRunning) drawable.start()
                        } else {
                            drawable.stop()
                        }
                    }
                    // Direct platform decode for animated formats: ImageDecoder always
                    // returns a real AnimatedImageDrawable (no Coil pipeline ambiguity).
                    // Static photos keep the Coil painter above.
                    val useDirectDecode = Build.VERSION.SDK_INT >= 28 &&
                        (photo.mimeType == "image/gif" || photo.isAnimatedWebp)
                    // Only the item being played decodes its animation: every other item is a
                    // still, so decoding its every frame at full size would be pure waste (and
                    // an OOM risk on long animated GIFs). The size is capped to the same width
                    // the rest of the feed decodes at, so a 4K GIF does not land as a 4K bitmap.
                    var directDrawable by remember(photo.id) { mutableStateOf<Drawable?>(null) }
                    LaunchedEffect(photo.id, useDirectDecode, isPlaying) {
                        if (!useDirectDecode || !isPlaying) {
                            directDrawable = null
                            return@LaunchedEffect
                        }
                        directDrawable = withContext(Dispatchers.IO) {
                            try {
                                val input = if (source != null) {
                                    ImageDecoder.createSource(source.animatedFile(photo)!!)
                                } else {
                                    ImageDecoder.createSource(context.contentResolver, photo.uri)
                                }
                                ImageDecoder.decodeDrawable(input) { decoder, info, _ ->
                                    // info.size is the source dimensions; the target keeps the
                                    // aspect ratio at the feed's decode width.
                                    val sourceSize = info.size
                                    val sourceWidth = sourceSize.width.coerceAtLeast(1)
                                    val sourceHeight = sourceSize.height.coerceAtLeast(1)
                                    val target = decodeWidth.coerceAtLeast(1)
                                    if (sourceWidth > target) {
                                        val scale = target.toFloat() / sourceWidth
                                        decoder.setTargetSize(
                                            target,
                                            (sourceHeight * scale).roundToInt().coerceAtLeast(1),
                                        )
                                    }
                                }
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }
                    LaunchedEffect(directDrawable, isPlaying) {
                        val anim = directDrawable as? Animatable ?: return@LaunchedEffect
                        if (isPlaying) {
                            if (!anim.isRunning) anim.start()
                        } else {
                            anim.stop()
                        }
                    }
                    DisposableEffect(directDrawable) {
                        onDispose { (directDrawable as? Animatable)?.stop() }
                    }
                    // Hold the item's MediaStore shape until its pixels (or its animation) are
                    // ready: an unresolved image measures to no height, so the whole feed used to
                    // re-measure as bitmaps landed — that churn is what made long flings stutter.
                    val placeholderAspect = remember(photo.id) {
                        knownAspectRatio(photo.width, photo.height)
                    }
                    val contentReady = painterState is AsyncImagePainter.State.Success ||
                        directDrawable != null
                    // Tap a photo to play it (GIF/WebP/video). Chrome toggles
                    // with double-tap (also here: child taps never reach the feed).
                    val tapModifier = Modifier
                        .fillMaxWidth()
                        .background(Color.DarkGray)
                        .pointerInput(photo.id) {
                            detectTapGestures(
                                onTap = { togglePlay(index) },
                                onDoubleTap = { toggleChrome.value() }
                            )
                        }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!contentReady && placeholderAspect != null) {
                                    Modifier.aspectRatio(placeholderAspect)
                                } else {
                                    Modifier
                                }
                            )
                            .clipToBounds()
                    ) {
                    // The image layer; the feed zooms it along with every other item.
                    Box(modifier = Modifier.fillMaxWidth()) {
                    if (directDrawable != null) {
                        // Animated GIF/WebP in a platform ImageView: animation
                        // callbacks are native, so playback just works.
                        AndroidView(
                            factory = { ctx ->
                                android.widget.ImageView(ctx).apply {
                                    adjustViewBounds = true
                                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                }
                            },
                            update = { view ->
                                if (view.drawable !== directDrawable) {
                                    view.setImageDrawable(directDrawable)
                                }
                            },
                            modifier = tapModifier
                        )
                    } else {
                        Image(
                            painter = painter,
                            contentDescription = photo.name,
                            contentScale = ContentScale.FillWidth,
                            modifier = tapModifier
                        )
                    }
                    }
                    // Explicit play/pause for animated photos (tapping the GIF itself
                    // also plays it). Visible only with the chrome.
                    if (uiVisible && (photo.mimeType == "image/gif" || photo.isAnimatedWebp)) {
                        val playing = index == playingIndex
                        IconButton(
                            onClick = { togglePlay(index) },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 8.dp, bottom = 8.dp)
                                .size(40.dp)
                                .clip(SoftShape)
                                .background(Color.Black.copy(alpha = 0.5f))
                        ) {
                            Icon(
                                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (playing) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    }
                    }
                }
            }
            // Small side counter, plain text, no background — e.g. 23/100.
            if (photos.isNotEmpty()) {
                ViewerCounter(
                    currentIndex = currentIndex,
                    total = photos.size,
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }
            // The current item's name, bottom centre; it fades with the chrome.
            AnimatedVisibility(
                visible = uiVisible,
                enter = motionEnter(durationMillis = Motion.Standard),
                exit = motionExit(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                photos.getOrNull(currentIndex)?.let { current ->
                    ViewerCaption(name = current.name)
                }
            }
        }
    }

    // Delete confirmation.
    pendingDelete?.let { target ->
        if (source != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingDelete = null },
                containerColor = SurfaceVariant,
                title = { Text("Delete \"${target.name}\" permanently?", color = TextPrimary) },
                text = { Text(source.deleteWarning, color = TextSecondary) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        performDelete(listOf(target))
                        pendingDelete = null
                    }) { Text("Delete", color = ErrorRed) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { pendingDelete = null }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
            )
        } else DeleteConfirmDialog(
            targets = listOf(target),
            onConfirm = { performDelete(listOf(target)) },
            onDismiss = { pendingDelete = null }
        )
    }

    // Details bottom sheet: size, resolution, date and more.
    infoPhoto?.let { info ->
        ModalBottomSheet(
            onDismissRequest = { infoPhoto = null },
            containerColor = SurfaceVariant
        ) {
            MediaDetailsSheet(photos = listOf(info))
        }
    }
}

/**
 * The full-view feed's chrome, in the three pieces that fade in and out as one: the bar over
 * the photos, the `23 / 100` marker and the item name at the bottom. They live side by side so
 * the feed and the README screenshots draw the same chrome instead of a hand-copied lookalike.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewerTopBar(
    visible: Boolean,
    title: String,
    photoCount: Int,
    current: DevicePhotoRow?,
    autoPlay: Boolean,
    onDismiss: () -> Unit,
    onToggleAutoPlay: () -> Unit,
    onShare: (DevicePhotoRow) -> Unit,
    onInfo: (DevicePhotoRow) -> Unit,
    onDelete: (DevicePhotoRow) -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = motionEnter(durationMillis = Motion.Standard),
        exit = motionExit()
    ) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        text = title.ifBlank { "Photos" },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$photoCount photos • scroll vertically",
                        color = Color.Gray,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Close",
                        tint = Color.White
                    )
                }
            },
            actions = {
                // Autoplay sits with the per-item actions. It is the one that looks
                // different while it is on — pause bar in the accent colour — so a feed
                // that is walking itself is never a mystery.
                if (photoCount > 0) {
                    IconButton(onClick = onToggleAutoPlay) {
                        Icon(
                            imageVector = if (autoPlay) Icons.Filled.Pause
                            else Icons.Filled.PlayArrow,
                            contentDescription = if (autoPlay) "Stop autoplay" else "Autoplay",
                            tint = if (autoPlay) Violet400 else Color.White
                        )
                    }
                }
                current?.let { current ->
                    IconButton(onClick = { onShare(current) }) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Share",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { onInfo(current) }) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "Details",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { onDelete(current) }) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Delete",
                            tint = Color.White
                        )
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black.copy(alpha = 0.6f))
        )
    }
}

/** The feed's `23 / 100` marker: plain text, no background, readable over any photo. */
@Composable
internal fun ViewerCounter(currentIndex: Int, total: Int, modifier: Modifier = Modifier) {
    Crossfade(
        targetState = (currentIndex + 1).coerceAtMost(total),
        animationSpec = motionSpec(Motion.Fast),
        modifier = modifier.padding(end = 6.dp),
        label = "viewerCounter",
    ) { shown ->
        Text(
            text = "$shown / $total",
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelSmall.copy(shadow = VIEWER_TEXT_SHADOW),
        )
    }
}

/** The name of the item on screen, bottom centre. */
@Composable
internal fun ViewerCaption(name: String, modifier: Modifier = Modifier) {
    Text(
        text = name,
        color = Color.White.copy(alpha = 0.85f),
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelSmall.copy(shadow = VIEWER_TEXT_SHADOW),
        modifier = modifier.padding(horizontal = 56.dp, vertical = 12.dp)
    )
}

/** A dark drop shadow, so the white feed chrome stays readable over a bright photo. */
private val VIEWER_TEXT_SHADOW = Shadow(
    color = Color.Black.copy(alpha = 0.8f),
    offset = Offset(1f, 1f),
    blurRadius = 3f
)

/** System share sheet for one or many photos/videos. */
internal fun sharePhotos(context: android.content.Context, photos: List<DevicePhotoRow>) {
    if (photos.isEmpty()) return
    val mimes = photos.map { it.mimeType.ifBlank { "*/*" } }.toSet()
    val send = if (photos.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mimes.single()
            putExtra(Intent.EXTRA_STREAM, photos.single().uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = if (mimes.size == 1) mimes.single() else "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(photos.map { it.uri }))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val title = if (photos.size == 1) "Share via" else "Share ${photos.size} items via"
    // A bare device can have no share sheet at all; the button must not take the app down with it.
    runCatching { context.startActivity(Intent.createChooser(send, title)) }
        .onFailure { Toast.makeText(context, "No app can share this", Toast.LENGTH_SHORT).show() }
}

/** Folder picker for "Move to folder": every destination is a folder the gallery already shows. */
/** Shared delete confirmation for viewer, grid and folder selections. */
@Composable
private fun DeleteConfirmDialog(
    targets: List<DevicePhotoRow>?,
    onConfirm: (List<DevicePhotoRow>) -> Unit,
    onDismiss: () -> Unit
) {
    targets?.takeIf { it.isNotEmpty() }?.let { list ->
        val title = if (list.size == 1) {
            val one = list.single()
            "Move this ${if (one.isVideo) "video" else "photo"} to trash?"
        } else {
            "Move ${list.size} items to trash?"
        }
        val message = if (list.size == 1) {
            "\"${list.single().name}\" will be moved to Trash. You can restore it within 30 days."
        } else {
            "The selected items will be moved to Trash. You can restore them within 30 days."
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = SurfaceVariant,
            title = { Text(title, color = TextPrimary) },
            text = { Text(message, color = TextSecondary) },
            confirmButton = {
                TextButton(onClick = { onConfirm(list) }) {
                    Text("Move to trash", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

/** Contextual bar for multi-select: count + share/info/tag/delete/clear. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionBar(
    count: Int,
    noun: String,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onSelectAll: () -> Unit = {},
    onTag: (() -> Unit)? = null,
) {
    TopAppBar(
        title = {
            Text(
                text = "$count $noun selected",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = Icons.Outlined.Clear,
                    contentDescription = "Clear selection",
                    tint = TextPrimary
                )
            }
        },
        actions = {
            TextButton(onClick = onSelectAll) {
                Text("All", color = TextPrimary, fontWeight = FontWeight.SemiBold)
            }
            if (onTag != null) {
                IconButton(onClick = onTag) {
                    Icon(Icons.Outlined.Label, contentDescription = "Add to tag", tint = TextPrimary)
                }
            }
            IconButton(onClick = onShare) {
                Icon(Icons.Outlined.Share, contentDescription = "Share", tint = TextPrimary)
            }
            IconButton(onClick = onInfo) {
                Icon(Icons.Outlined.Info, contentDescription = "Details", tint = TextPrimary)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = TextPrimary)
            }
        },
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
    )
}

private fun <T> Set<T>.toggle(value: T): Set<T> =
    if (value in this) this - value else this + value

@Composable
private fun MediaDetailsSheet(photos: List<DevicePhotoRow>) {
    if (photos.size == 1) {
        SingleMediaDetailsSheet(photo = photos.single())
        return
    }
    val totalSize = photos.sumOf { it.size }
    val videos = photos.count { it.isVideo }
    val images = photos.size - videos
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "${photos.size} items selected",
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp
        )
        MediaDetailRow(label = "Photos", value = images.toString())
        MediaDetailRow(label = "Videos", value = videos.toString())
        MediaDetailRow(label = "Total size", value = formatBytes(totalSize))
    }
}

@Composable
private fun SingleMediaDetailsSheet(photo: DevicePhotoRow) {
    val kind = when {
        photo.isVideo -> "Video"
        photo.mimeType == "image/gif" -> "GIF"
        photo.isAnimatedWebp -> "Animated WebP"
        photo.mimeType.startsWith("image/") -> "Photo"
        else -> "Media"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = photo.name,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        MediaDetailRow(label = "Type", value = kind)
        MediaDetailRow(label = "Size", value = formatBytes(photo.size))
        MediaDetailRow(label = "Resolution", value = formatResolution(photo.width, photo.height))
        if (photo.isVideo && photo.durationMs > 0) {
            MediaDetailRow(label = "Duration", value = formatGridDuration(photo.durationMs))
        }
        MediaDetailRow(label = "Date", value = formatMediaDate(photo.dateModified))
        MediaDetailRow(label = "Folder", value = photo.bucketName.ifBlank { "Unknown" })
    }
}

@Composable
private fun MediaDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = TextMuted, fontSize = 13.sp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
