package com.vgallery.app.ui.teldrive

import com.vgallery.app.ui.gallery.AlbumCard
import com.vgallery.app.data.gallery.DeviceAlbum
import com.vgallery.app.ui.theme.SoftShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveTag
import com.vgallery.app.data.telegram.TelegramClient
import com.vgallery.app.data.telegram.folderChildren
import com.vgallery.app.data.telegram.folderParts
import com.vgallery.app.data.telegram.formatDriveSize
import com.vgallery.app.data.telegram.parentFolder
import com.vgallery.app.ui.external.ViewMediaActivity
import com.vgallery.app.ui.settings.telegramQrBitmap
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.Button
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.IconButton
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.OnAccent
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.TextButton
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.animateEntrance
import com.vgallery.app.ui.theme.motionAnimateItem
import com.vgallery.app.ui.theme.motionEnabled
import com.vgallery.app.ui.theme.motionEnter
import com.vgallery.app.ui.theme.motionExit
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.theme.pressScale
import com.vgallery.app.ui.theme.rememberLastNonNull
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext

private enum class TeleDriveTab(val label: String, val kind: String) {
    PHOTOS("Photos", "image"),
    VIDEOS("Videos", "video"),
}

/** The grid's identity - what is shown, and how deep, which decides the transition direction. */
private data class DriveLocation(
    val tab: TeleDriveTab,
    val folder: String,
    val tagId: String?,
) {
    /** Deeper folders and later tabs are "forward": going there slides in from the right. */
    val depth: Int get() = folder.count { it == '/' } * TeleDriveTab.entries.size + tab.ordinal
}

/**
 * TeleDrive: the Telegram-backed library. Signed out it shows a connection card; signed in it
 * browses the shared index as Photos | Videos, with folder breadcrumbs, tag chips and a grid of
 * thumbnails. The index is polled from the channel while this is visible, so a change made on
 * Windows appears here within one interval.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeleDriveScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    viewModel: TeleDriveViewModel = hiltViewModel(),
    onViewerChromeVisible: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val account by viewModel.accountName.collectAsStateWithLifecycle()
    val channel by viewModel.channelTitle.collectAsStateWithLifecycle()
    val index by viewModel.index.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val indexWarning by viewModel.indexWarning.collectAsStateWithLifecycle()
    val cacheSize by viewModel.cacheSize.collectAsStateWithLifecycle()
    val cacheGeneration by viewModel.cacheGeneration.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(TeleDriveTab.PHOTOS) }
    var folder by rememberSaveable { mutableStateOf("/") }
    var tagId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<DriveEntry?>(null) }
    // Multi-select: started by a long press; cleared when the grid being looked at changes.
    var pickedIds by remember(tab, folder, tagId) { mutableStateOf(emptySet<String>()) }
    var pickedFolders by remember(tab, folder, tagId) { mutableStateOf(emptySet<String>()) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    val selecting = pickedIds.isNotEmpty() || pickedFolders.isNotEmpty()
    fun clearSelection() { pickedIds = emptySet(); pickedFolders = emptySet() }
    BackHandler(enabled = selecting) { clearSelection() }
    var confirmClearCache by remember { mutableStateOf(false) }
    // The in-app viewer overlay: the tapped entry's id (so a reshuffled list or a restored
    // process still opens that entry), or null when closed. Saved across rotations.
    var viewerEntryId by rememberSaveable { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.uploadUris(uris, folder)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.uploadFolder(uri, folder)
    }

    LaunchedEffect(Unit) { viewModel.start() }

    // Polling lives with the composition: it stops when the screen leaves, while the index
    // itself stays live from the repository (an upload or delete shows up immediately).
    LaunchedEffect(Unit) { viewModel.pollIndex().collect {} }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is TeleDriveEvent.OpenMedia -> runCatching {
                    val uri = FileProvider.getUriForFile(
                        context, "${context.packageName}.fileprovider", event.file,
                    )
                    val isMedia = event.mime.startsWith("image/") || event.mime.startsWith("video/")
                    val intent = if (isMedia) {
                        Intent(context, ViewMediaActivity::class.java).apply {
                            action = Intent.ACTION_VIEW
                            data = uri
                            type = event.mime
                        }
                    } else {
                        // Anything else (audio, PDF…) goes to whichever app handles it.
                        Intent(Intent.ACTION_VIEW).apply {
                            data = uri
                            type = event.mime
                        }
                    }
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivitySafely(intent)
                }.onFailure {
                    Toast.makeText(context, "Could not open the file", Toast.LENGTH_SHORT).show()
                }
                is TeleDriveEvent.StreamVideo -> runCatching {
                    context.startActivitySafely(
                        Intent(context, TeleDriveVideoActivity::class.java).apply {
                            putExtra(TeleDriveVideoActivity.EXTRA_ENTRY_ID, event.entryId)
                            putExtra(TeleDriveVideoActivity.EXTRA_MIME, event.mime)
                        }
                    )
                }.onFailure {
                    Toast.makeText(context, "Could not play this video", Toast.LENGTH_SHORT).show()
                }
                is TeleDriveEvent.Message ->
                    Toast.makeText(context, event.text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = {
                        Text(
                            text = "${pickedIds.size + pickedFolders.size} selected",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { clearSelection() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel selection", tint = TextPrimary)
                        }
                    },
                    actions = {
                        TextButton(onClick = {
                            pickedFolders = folderChildren(index, folder).toSet()
                            pickedIds = viewModel.entries(folder, tab.kind, tagId).mapTo(HashSet()) { it.id }
                        }) { Text("Select all", color = TextPrimary, fontSize = 13.sp) }
                        IconButton(onClick = { confirmBulkDelete = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete selected", tint = ErrorRed)
                        }
                    },
                    windowInsets = WindowInsets.statusBars,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            } else TopAppBar(
                title = {
                    Text(
                        text = "TeleDrive",
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary,
                        )
                    }
                },
                actions = {
                    if (auth is TelegramClient.AuthState.Ready) {
                        IconButton(onClick = { folderPicker.launch(null) }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = "Sync folder", tint = Violet400)
                        }
                        IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Outlined.Upload, contentDescription = "Upload files", tint = Violet400)
                        }
                        IconButton(onClick = viewModel::refresh) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = Violet400)
                        }
                    }
                },
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Banners first: after the full-size grid (or connect card) they would be laid
            // out in zero remaining height and never seen. They expand in and shrink away
            // instead of popping; the last message is kept so the exit still has text.
            val lastError = rememberLastNonNull(error)
            val errorMessage = error ?: lastError
            AnimatedVisibility(
                visible = error != null,
                enter = motionEnter(expandVertically = true),
                exit = motionExit(shrinkVertically = true),
            ) {
                errorMessage?.let { message ->
                    ErrorBanner(message = message, onDismiss = viewModel::clearError)
                }
            }
            val lastWarning = rememberLastNonNull(indexWarning)
            val warningMessage = indexWarning ?: lastWarning
            AnimatedVisibility(
                visible = indexWarning != null,
                enter = motionEnter(expandVertically = true),
                exit = motionExit(shrinkVertically = true),
            ) {
                warningMessage?.let { message ->
                    ErrorBanner(message = message, onDismiss = viewModel::clearIndexWarning)
                }
            }
            if (auth !is TelegramClient.AuthState.Ready) {
                ConnectCard(
                    state = auth,
                    onOpenSettings = onOpenSettings,
                    onRetry = viewModel::retry,
                    onRequestQr = viewModel::requestQrLogin,
                    onPassword = viewModel::submitPassword,
                    onPhone = viewModel::sendPhone,
                )
            } else {
                // Account, sign out and cache live in Settings; this screen is just the library.
                TabRow(selected = tab, onSelect = { tab = it; tagId = null })
                Spacer(Modifier.height(8.dp))
                Breadcrumbs(folder = folder, onOpen = { folder = it })
                TagChips(
                    tags = index.tags.filter { !it.deleted },
                    selected = tagId,
                    onSelect = { tagId = it },
                )
                Spacer(Modifier.height(4.dp))
                // The grid follows folder, tab and tag as one animated surface: a folder opens
                // with a small forward slide, going back reverses it. Keyed on those three only,
                // so the index poll never replays the transition.
                val motion = motionEnabled()
                val enterSpec: FiniteAnimationSpec<Float> = if (motion) Motion.enter() else snap()
                val exitSpec: FiniteAnimationSpec<Float> = if (motion) Motion.exit() else snap()
                val enterOffsetSpec: FiniteAnimationSpec<IntOffset> = if (motion) Motion.enter() else snap()
                val exitOffsetSpec: FiniteAnimationSpec<IntOffset> = if (motion) Motion.exit() else snap()
                AnimatedContent(
                    targetState = DriveLocation(tab = tab, folder = folder, tagId = tagId),
                    transitionSpec = {
                        val forward = targetState.depth >= initialState.depth
                        val enter = fadeIn(enterSpec) +
                            slideInHorizontally(enterOffsetSpec) { if (forward) it / 10 else -it / 10 }
                        val exit = fadeOut(exitSpec) +
                            slideOutHorizontally(exitOffsetSpec) { if (forward) -it / 10 else it / 10 }
                        (enter togetherWith exit).using(SizeTransform(clip = false))
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "driveGrid",
                ) { location ->
                    // One list, read once: the grid and the viewer must show exactly the same
                    // items (same folder, tab kind and tag filter, same order).
                    val subfolders = folderChildren(index, location.folder)
                    val entries = viewModel.entries(location.folder, location.tab.kind, location.tagId)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(6),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (location.folder != "/") {
                            item(key = "up", span = { GridItemSpan(2) }) {
                                FolderTile(
                                    name = "Up",
                                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                                    modifier = motionAnimateItem(),
                                ) {
                                    folder = parentFolder(location.folder)
                                }
                            }
                        }
                        items(subfolders, key = { "folder:$it" }, span = { GridItemSpan(3) }) { path ->
                            DriveFolderCard(
                                path = path,
                                entries = index.entries.filter {
                                    !it.deleted && (it.folder == path || it.folder.startsWith("$path/")) &&
                                        it.kind == location.tab.kind
                                },
                                cover = { viewModel.folderCover(path) },
                                cacheGeneration = cacheGeneration,
                                selected = path in pickedFolders,
                                modifier = motionAnimateItem(),
                                onClick = {
                                    if (!selecting) folder = path
                                    else pickedFolders =
                                        if (path in pickedFolders) pickedFolders - path else pickedFolders + path
                                },
                                onLongClick = { pickedFolders = pickedFolders + path },
                            )
                        }
                        items(entries, key = { it.id }, span = { GridItemSpan(2) }) { entry ->
                            MediaTile(
                                entry = entry,
                                cacheGeneration = cacheGeneration,
                                thumbnail = { viewModel.thumbnail(entry) },
                                modifier = motionAnimateItem(),
                                selecting = selecting,
                                selected = entry.id in pickedIds,
                                onLongClick = { pickedIds = pickedIds + entry.id },
                                onOpen = {
                                    if (selecting) {
                                        pickedIds =
                                            if (entry.id in pickedIds) pickedIds - entry.id else pickedIds + entry.id
                                    } else
                                    // Photos and videos open the in-app viewer over the grid;
                                    // everything else keeps the download + system chooser path.
                                    if (entry.kind == "image" || entry.kind == "video") {
                                        viewerEntryId = entry.id
                                    } else {
                                        viewModel.open(entry)
                                    }
                                },
                                onDelete = { deleteTarget = entry },
                            )
                        }
                        if (subfolders.isEmpty() && entries.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyLibrary()
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmBulkDelete) {
        val count = pickedIds.size + pickedFolders.size
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            containerColor = SurfaceVariant,
            title = { Text("Delete $count selected permanently?", color = TextPrimary) },
            text = {
                Text(
                    (if (pickedFolders.isNotEmpty()) {
                        "Folders are deleted with everything inside them, photos and videos. "
                    } else {
                        ""
                    }) + "The files are removed from the Telegram channel too. This cannot be undone.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteSelection(pickedIds, pickedFolders)
                    clearSelection()
                    confirmBulkDelete = false
                }) { Text("Delete", color = ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBulkDelete = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = SurfaceVariant,
            title = { Text("Delete \"${entry.name}\"?", color = TextPrimary) },
            text = {
                Text(
                    "Removes every part of the file from Telegram too. Other devices lose it on their next sync.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(entry)
                    deleteTarget = null
                }) {
                    Text("Delete", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = SurfaceVariant,
            title = { Text("Clear TeleDrive cache?", color = TextPrimary) },
            text = {
                Text(
                    "Downloaded photos, videos and thumbnails are removed from this device. " +
                        "The TeleDrive index and the files in Telegram are not touched.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearCache()
                    confirmClearCache = false
                }) {
                    Text("Clear", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    // The in-app viewer over the grid: exactly the list the grid shows (current folder, tab
    // kind and tag filter, in grid order), starting at the tapped entry. An entry that is gone
    // from the index opens an empty viewer that reports it and closes.
    viewerEntryId?.let { openId ->
        val viewerEntries = viewModel.entries(folder, tab.kind, tagId)
        if (viewerEntries.none { it.id == openId } && viewerEntries.isEmpty()) {
            viewerEntryId = null
        } else {
            TeleDriveFeed(
                viewModel = viewModel,
                entries = viewerEntries,
                startId = openId,
                title = folderParts(folder).lastOrNull() ?: "TeleDrive",
                onDismiss = { viewerEntryId = null },
                onChromeVisibleChange = onViewerChromeVisible,
            )
        }
    }
    }
}

@Composable
private fun CacheRow(cacheSize: Long, onClear: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Cache ${formatDriveSize(cacheSize)}", color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onClear, enabled = cacheSize > 0) {
            Text(
                text = "Clear cache",
                color = if (cacheSize > 0) Violet400 else TextDisabled,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun ConnectCard(
    state: TelegramClient.AuthState,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    onRequestQr: () -> Unit,
    onPassword: (String) -> Unit,
    onPhone: (String) -> Unit,
) {
    // Phone stays the default way in; QR is opt-in while signing in.
    var mode by rememberSaveable { mutableStateOf(TeleDriveLoginMode.PHONE) }
    var qrRequested by rememberSaveable { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val title: String
    val body: String
    val canRetry = state is TelegramClient.AuthState.Failed || state is TelegramClient.AuthState.Closed
    when (state) {
        is TelegramClient.AuthState.Idle -> {
            title = "Connect Telegram"
            body = "Add the api_id and api_hash from my.telegram.org in Settings, then sign in."
        }
        is TelegramClient.AuthState.Starting,
        is TelegramClient.AuthState.WaitTdlibParameters -> {
            title = "Connecting…"
            body = "Telegram is starting."
        }
        is TelegramClient.AuthState.WaitPhoneNumber -> {
            title = "Sign in to Telegram"
            body = if (mode == TeleDriveLoginMode.QR) {
                "Scan the code with Telegram on a phone that is already signed in."
            } else {
                "Enter your phone number in Settings; the code arrives in your Telegram app."
            }
        }
        is TelegramClient.AuthState.WaitCode -> {
            title = "Enter the login code"
            body = state.phoneNumber?.let { "Telegram sent a code for $it." }
                ?: "Telegram sent you a login code."
        }
        is TelegramClient.AuthState.WaitPassword -> {
            title = "Two-step verification"
            body = state.hint?.let { "Your password hint: $it" } ?: "Enter your Telegram password."
        }
        is TelegramClient.AuthState.WaitOtherDevice -> {
            title = "Scan to sign in"
            body = "The code refreshes by itself until you scan it with Telegram."
        }
        is TelegramClient.AuthState.Ready -> {
            title = "Connected"
            body = ""
        }
        is TelegramClient.AuthState.LoggingOut -> {
            title = "Signing out…"
            body = "Telegram is closing this session."
        }
        is TelegramClient.AuthState.Closed -> {
            title = "Signed out"
            body = "Sign in again from Settings to browse TeleDrive."
        }
        is TelegramClient.AuthState.Failed -> {
            title = "Telegram is unavailable"
            body = state.message
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Cloud, contentDescription = null, tint = Violet400, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(body, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)

        val signingIn = state is TelegramClient.AuthState.WaitPhoneNumber ||
            state is TelegramClient.AuthState.WaitOtherDevice
        if (signingIn) {
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeleDriveLoginMode.entries.forEach { option ->
                    val active = option == mode
                    val interactionSource = remember { MutableInteractionSource() }
                    val background by animateColorAsState(
                        targetValue = if (active) Violet500 else SurfaceElevated,
                        animationSpec = motionSpec(Motion.Standard),
                        label = "loginModeBackground",
                    )
                    val textColor by animateColorAsState(
                        targetValue = if (active) OnAccent else TextSecondary,
                        animationSpec = motionSpec(Motion.Standard),
                        label = "loginModeText",
                    )
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .pressScale(interactionSource, pressedScale = 0.96f)
                            .background(background)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                            ) { mode = option }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (option == TeleDriveLoginMode.PHONE) "Phone" else "QR code",
                            color = textColor,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        when {
            state is TelegramClient.AuthState.WaitPhoneNumber && mode == TeleDriveLoginMode.QR -> {
                Spacer(Modifier.height(12.dp))
                Button(onClick = { qrRequested = true; onRequestQr() }, enabled = !qrRequested) {
                    Text(if (qrRequested) "Waiting for Telegram…" else "Show QR code")
                }
            }
            state is TelegramClient.AuthState.WaitOtherDevice && mode == TeleDriveLoginMode.QR -> {
                Spacer(Modifier.height(12.dp))
                // Keyed on the link: TDLib re-sends it when the token expires. Encoding runs
                // off the main thread: zxing allocates a full matrix and bitmap per link.
                val qr by produceState<Bitmap?>(initialValue = null, state.link) {
                    value = withContext(Dispatchers.Default) {
                        runCatching { telegramQrBitmap(state.link, sizePx = 512) }.getOrNull()
                    }
                }
                val bitmap = qr
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Telegram login QR code",
                        modifier = Modifier.size(200.dp),
                    )
                } else {
                    Text("Could not draw the QR code.", color = ErrorRed, fontSize = 11.sp)
                }
            }
            state is TelegramClient.AuthState.WaitOtherDevice -> {
                // Switching back to Phone: sending a number moves TDLib to the code step.
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { onPhone(phone) }, enabled = phone.isNotBlank()) {
                    Text("Send code")
                }
            }
            state is TelegramClient.AuthState.WaitPassword -> {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Two-step password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onPassword(password); password = "" },
                    enabled = password.isNotEmpty(),
                ) {
                    Text("Confirm")
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Button(onClick = onOpenSettings) { Text("Open Telegram settings") }
        if (canRetry) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onRetry) { Text("Retry", color = Violet400) }
        }
    }
}

/** How to sign in from the TeleDrive card: phone → code (default) or a scanned QR. */
private enum class TeleDriveLoginMode { PHONE, QR }

@Composable
private fun AccountBar(name: String?, channel: String?, onSignOut: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .background(Violet500)
        )
        Spacer(Modifier.width(8.dp))
        Text(name ?: "Telegram", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(
            text = " · ${channel ?: "VGallery Drive"}",
            color = TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSignOut) { Text("Sign out", color = TextSecondary, fontSize = 11.sp) }
    }
}

@Composable
private fun TabRow(selected: TeleDriveTab, onSelect: (TeleDriveTab) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TeleDriveTab.entries.forEach { tab ->
            val active = tab == selected
            val interactionSource = remember { MutableInteractionSource() }
            val background by animateColorAsState(
                targetValue = if (active) Violet500 else SurfaceElevated,
                animationSpec = motionSpec(Motion.Standard),
                label = "tabBackground",
            )
            val textColor by animateColorAsState(
                targetValue = if (active) OnAccent else TextSecondary,
                animationSpec = motionSpec(Motion.Standard),
                label = "tabText",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .pressScale(interactionSource, pressedScale = 0.97f)
                    .background(background)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                    ) { onSelect(tab) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tab.label,
                    color = textColor,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun Breadcrumbs(folder: String, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crumb("TeleDrive") { onOpen("/") }
        var path = ""
        folderParts(folder).forEach { part ->
            path = "$path/$part"
            val target = path
            Text("/", color = TextDisabled, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
            Crumb(part) { onOpen(target) }
        }
    }
}

@Composable
private fun Crumb(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = TextSecondary,
        fontSize = 12.sp,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 6.dp),
    )
}

@Composable
private fun TagChips(tags: List<DriveTag>, selected: String?, onSelect: (String?) -> Unit) {
    if (tags.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip("All", active = selected == null) { onSelect(null) }
        tags.forEach { tag ->
            Chip(tag.name, active = selected == tag.id) {
                onSelect(if (selected == tag.id) null else tag.id)
            }
        }
    }
}

@Composable
private fun Chip(label: String, active: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        targetValue = if (active) Violet500 else Color.Transparent,
        animationSpec = motionSpec(Motion.Standard),
        label = "chipBackground",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) Violet500 else SurfaceElevated,
        animationSpec = motionSpec(Motion.Standard),
        label = "chipBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (active) OnAccent else TextSecondary,
        animationSpec = motionSpec(Motion.Standard),
        label = "chipText",
    )
    Box(
        modifier = Modifier
            .pressScale(interactionSource, pressedScale = 0.95f)
            .background(background)
            .border(1.dp, borderColor)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTile(
    entry: DriveEntry,
    cacheGeneration: Int,
    thumbnail: suspend () -> File?,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    selected: Boolean = false,
    onLongClick: () -> Unit = {},
) {
    // Keyed on the cache generation too: after Clear cache every tile downloads again.
    val thumb by produceState<File?>(
        initialValue = null,
        entry.id,
        cacheGeneration,
    ) { value = thumbnail() }
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .pressScale(interactionSource, pressedScale = 0.97f)
                .background(SurfaceVariant)
        ) {
            val local = thumb
            if (local != null) {
                AsyncImage(
                    model = Uri.fromFile(local),
                    contentDescription = entry.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = if (entry.kind == "video") Icons.Outlined.Movie else Icons.Outlined.Image,
                    contentDescription = null,
                    tint = TextDisabled,
                    modifier = Modifier.align(Alignment.Center).size(30.dp),
                )
            }
            Box(
                Modifier.matchParentSize().combinedClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onOpen,
                    onLongClick = onLongClick,
                )
            )
            if (entry.kind == "video") {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            if (selected) SelectedMark()
            if (!selecting) {
                IconButton(onClick = onDelete, modifier = Modifier.align(Alignment.TopEnd).size(32.dp)) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = "More",
                        tint = TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Text(
            text = entry.name,
            color = TextPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(formatDriveSize(entry.size), color = TextMuted, fontSize = 10.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(
    name: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Outlined.Folder,
    cover: (suspend () -> File?)? = null,
    cacheGeneration: Int = 0,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val coverFile by produceState<File?>(
        initialValue = null,
        name,
        cacheGeneration,
    ) { value = cover?.invoke() }
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxWidth()
            .pressScale(interactionSource, pressedScale = 0.97f)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).background(SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val local = coverFile
            if (local != null) {
                AsyncImage(
                    model = Uri.fromFile(local),
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(3.dp)
                ) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                }
            } else {
                Icon(icon, contentDescription = null, tint = Violet400, modifier = Modifier.size(32.dp))
            }
            if (selected) SelectedMark()
        }
        Text(
            text = name,
            color = TextPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text("Folder", color = TextMuted, fontSize = 10.sp)
    }
}

/** The overlay of a picked tile: a dim wash, a ring and a check in the corner. */
@Composable
private fun BoxScope.SelectedMark() {
    Box(
        Modifier
            .matchParentSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .border(2.dp, Violet500, SoftShape)
    )
    Icon(
        Icons.Filled.CheckCircle,
        contentDescription = "Selected",
        tint = Color.White,
        modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(20.dp),
    )
}

/** A TeleDrive folder drawn with the Local tab's folder card. */
@Composable
private fun DriveFolderCard(
    path: String,
    entries: List<DriveEntry>,
    cover: suspend () -> File?,
    cacheGeneration: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val coverFile by produceState<File?>(initialValue = null, path, cacheGeneration) { value = cover() }
    AlbumCard(
        album = DeviceAlbum(
            name = folderParts(path).lastOrNull() ?: path,
            count = entries.size,
            coverUri = coverFile?.let { Uri.fromFile(it) } ?: Uri.EMPTY,
            sizeBytes = entries.sumOf { it.size },
        ),
        isNew = false,
        isSelected = selected,
        onAlbumClick = { onClick() },
        onAlbumLongClick = { onLongClick() },
        modifier = modifier,
    )
}

@Composable
private fun EmptyLibrary() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateEntrance()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Nothing here yet.", color = TextSecondary, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            "Use the upload or folder button to send files to Telegram.",
            color = TextMuted,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun ProgressBar(progress: com.vgallery.app.data.telegram.TeleDriveProgress) {
    val fraction = if (progress.total > 0) {
        (progress.done.toFloat() / progress.total).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                text = "${progress.phase} ${progress.name}",
                color = TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (progress.total > 0) {
                Text("${(fraction * 100).roundToInt()}%", color = TextMuted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        // The bar glides between transfer ticks instead of jumping: a quick tween, far
        // shorter than the gaps between updates, so it never lags behind.
        val animatedFraction by animateFloatAsState(
            targetValue = fraction,
            animationSpec = motionSpec(Motion.Fast),
            label = "driveProgress",
        )
        LinearProgressIndicator(
            progress = { animatedFraction },
            color = Violet500,
            trackColor = SurfaceElevated,
            modifier = Modifier.fillMaxWidth().height(3.dp),
        )
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(SurfaceVariant).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = ErrorRed, fontSize = 11.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text("Dismiss", color = TextSecondary, fontSize = 11.sp) }
    }
}

/**
 * Starts [intent] from whatever context Compose handed us. A non-Activity context (a
 * ContextThemeWrapper inside a dialog host, the application context) needs NEW_TASK or
 * startActivity throws AndroidRuntimeException.
 */
private fun Context.startActivitySafely(intent: Intent) {
    if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(intent)
}
