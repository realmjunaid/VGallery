package com.vgallery.app.ui.downloads

import com.vgallery.app.ui.theme.SoftShape

import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.SurfaceCard
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.Black
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.ReadOnlyComposable
import android.app.DownloadManager
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import com.vgallery.app.data.download.DownloadNotifier
import com.vgallery.app.data.download.progressFraction
import com.vgallery.app.util.thumbnail.gridImageRequest
import kotlinx.coroutines.launch
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.vgallery.app.ui.theme.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.vgallery.app.ui.theme.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.GalleryAlbumCrawler
import com.vgallery.app.data.download.isArchive
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.animateEntrance
import com.vgallery.app.ui.theme.motionAnimateItem
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.theme.pressScale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val DmBg: Color
    @Composable @ReadOnlyComposable get() = Black
private val DmRow: Color
    @Composable @ReadOnlyComposable get() = SurfaceVariant
private val DmTabActive: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
private val DmResumeYes: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
private val DmAccent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
private val DmText: Color
    @Composable @ReadOnlyComposable get() = TextPrimary
private val DmMuted: Color
    @Composable @ReadOnlyComposable get() = TextMuted
private val DmProgressTrack: Color
    @Composable @ReadOnlyComposable get() = SurfaceElevated
private val DmProgress: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
private val DmError: Color
    @Composable @ReadOnlyComposable get() = ErrorRed

/** Digits of one width, so a changing speed or percentage does not shake the line. */
private val Tabular = TextStyle(fontFeatureSettings = "tnum")

internal enum class RowAction {
    TOGGLE, SELECT, PAUSE, START, RETRY, CANCEL, OPEN, SHARE, FOLDER, REMOVE, COPY_LINK, RENAME, PROPERTIES
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(
    /** Open a page or download URL in the in-app browser (Properties link taps). */
    onOpenUrl: (String) -> Unit = {},
    /** False while another tab is in front: this screen stays composed but must not take Back. */
    isActive: Boolean = true,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val list by viewModel.list.collectAsStateWithLifecycle()
    // Not read here: each row reads its own entry, so progress never redraws the screen.
    val itemsById = viewModel.itemsById.collectAsStateWithLifecycle()
    val summary = viewModel.summary.collectAsStateWithLifecycle()
    val missing by viewModel.missing.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    val speedLimit by viewModel.speedLimitKbps.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val scope = rememberCoroutineScope()
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var deleteConfirmIds by remember { mutableStateOf<Set<String>?>(null) }
    var deleteFromStorage by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var propertiesItem by remember { mutableStateOf<DownloadItem?>(null) }
    var markExtractedPromptId by remember { mutableStateOf<String?>(null) }
    var fabExpanded by remember { mutableStateOf(false) }
    var addLinkOpen by remember { mutableStateOf(false) }
    var addLinkUrl by remember { mutableStateOf("") }
    var addLinkReferer by remember { mutableStateOf("") }
    var addLinkName by remember { mutableStateOf("") }
    var addLinkWifiOnly by remember { mutableStateOf(false) }
    var addLinkGalleryMode by remember { mutableStateOf(false) }

    val galleryBusy by viewModel.galleryBusy.collectAsStateWithLifecycle()
    val galleryStatus by viewModel.galleryStatus.collectAsStateWithLifecycle()
    val galleryJobs by viewModel.galleryJobs.collectAsStateWithLifecycle()

    val selectionMode = selectedIds.isNotEmpty()
    val visibleGalleryJobs = remember(galleryJobs, tab) {
        when (tab) {
            DownloadsTab.ALL -> galleryJobs
            DownloadsTab.ACTIVE -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.SCANNING ||
                    it.phase == GalleryJobProgress.Phase.DOWNLOADING
            }
            DownloadsTab.FINISHED -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.DONE
            }
            DownloadsTab.FAILED -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.FAILED
            }
        }
    }

    val visible = list.ids
    // The summary is one line that is there only while something runs.
    val showSummary by remember { derivedStateOf { summary.value != null } }
    val listState = rememberLazyListState()

    BackHandler(enabled = isActive && query != null && !selectionMode) { viewModel.search(null) }
    BackHandler(enabled = isActive && selectionMode) { selectedIds = emptySet() }

    LifecycleResumeEffect(viewModel) {
        viewModel.recheckFiles()
        onPauseOrDispose { }
    }

    // New rows (and the summary line) are added at the top; follow them when the list is there.
    // This runs before the list is measured, while it still remembers its old position.
    val firstId = listOf(showSummary, visibleGalleryJobs.firstOrNull()?.id, visible.firstOrNull())
    val shownFirst = remember { arrayOf(firstId) }
    SideEffect {
        if (shownFirst[0] != firstId) {
            shownFirst[0] = firstId
            if (listState.firstVisibleItemIndex == 0) listState.requestScrollToItem(0)
        }
    }
    LaunchedEffect(tab, sort) { listState.scrollToItem(0) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toast.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // One function for every row, so a row is skipped unless its own download changed.
    val onRowAction: (RowAction, DownloadItem) -> Unit = remember(viewModel, context, scope) {
        { action, item ->
            when (action) {
                RowAction.TOGGLE ->
                    selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                RowAction.SELECT -> selectedIds = selectedIds + item.id
                RowAction.PAUSE -> viewModel.pause(item.id)
                RowAction.START -> viewModel.start(item.id)
                RowAction.RETRY -> viewModel.retry(item.id)
                RowAction.CANCEL -> viewModel.cancel(item.id)
                RowAction.OPEN, RowAction.SHARE -> scope.launch {
                    when {
                        viewModel.isMissing(item) ->
                            Toast.makeText(context, "This file was deleted or moved", Toast.LENGTH_SHORT).show()
                        action == RowAction.SHARE -> shareDownload(context, item)
                        openDownload(context, item) && item.isArchive() && !item.extracted ->
                            markExtractedPromptId = item.id
                    }
                }
                RowAction.FOLDER -> openDownloadsFolder(context)
                RowAction.REMOVE -> {
                    deleteFromStorage = false
                    deleteConfirmIds = setOf(item.id)
                }
                RowAction.COPY_LINK -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("download", item.url))
                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                }
                RowAction.RENAME -> {
                    renameTarget = item
                    renameText = item.fileName
                }
                RowAction.PROPERTIES -> propertiesItem = item
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DmBg),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Selection replaces the tab row instead of stacking under it; the swap fades so
        // the bar does not jump between two layouts.
        Crossfade(
            targetState = selectionMode,
            animationSpec = motionSpec(Motion.Standard),
            label = "downloadsHeader",
        ) { selecting ->
            if (selecting) {
                SelectionHeader(
                    count = selectedIds.size,
                    allSelected = visible.isNotEmpty() && selectedIds.containsAll(visible),
                    onClose = { selectedIds = emptySet() },
                    onSelectAll = {
                        selectedIds = if (selectedIds.containsAll(visible)) emptySet() else visible.toSet()
                    },
                    onDelete = {
                        deleteFromStorage = false
                        deleteConfirmIds = selectedIds
                    },
                )
            } else {
                Column {
                    DownloadsHeader(
                        list = list,
                        tab = tab,
                        onTab = viewModel::selectTab,
                        query = query,
                        onQuery = viewModel::search,
                    ) { close ->
                        if (list.canPause) {
                            DmMenuItem("Pause all") { close(); viewModel.pauseAll() }
                        }
                        if (list.canResume) {
                            DmMenuItem("Resume all") { close(); viewModel.resumeAll() }
                        }
                        if (list.failed > 0) {
                            DmMenuItem("Retry failed (${list.failed})") { close(); viewModel.retryFailed() }
                        }
                        if (list.canPause || list.canResume || list.failed > 0) {
                            HorizontalDivider(color = SurfaceElevated)
                        }
                        DownloadsSort.entries.forEach { choice ->
                            DmMenuItem(choice.label, checked = sort == choice) {
                                close()
                                viewModel.sortBy(choice)
                            }
                        }
                        HorizontalDivider(color = SurfaceElevated)
                        DmMenuItem("Wi‑Fi only", checked = wifiOnly) { close(); viewModel.setWifiOnly(!wifiOnly) }
                        DmMenuItem(
                            if (speedLimit == 0) "Speed limit: off" else "Speed limit: $speedLimit KB/s",
                        ) {
                            close()
                            viewModel.setSpeedLimitKbps(
                                when (speedLimit) {
                                    0 -> 512
                                    512 -> 1024
                                    1024 -> 2048
                                    else -> 0
                                },
                            )
                        }
                        if ((list.counts[DownloadsTab.FINISHED] ?: 0) > 0) {
                            DmMenuItem("Clear finished") {
                                close()
                                deleteFromStorage = false
                                deleteConfirmIds = viewModel.finishedIds()
                            }
                        }
                    }
                    HorizontalDivider(color = SurfaceElevated, thickness = 1.dp)
                }
            }
        }

        if (visible.isEmpty() && visibleGalleryJobs.isEmpty()) {
            Box(Modifier.fillMaxSize().animateEntrance(), contentAlignment = Alignment.Center) {
                Crossfade(
                    targetState = tab,
                    animationSpec = motionSpec(Motion.Standard),
                    label = "downloadsEmpty",
                ) { currentTab ->
                    androidx.compose.foundation.layout.Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = androidx.compose.material.icons.Icons.Outlined.Download,
                            contentDescription = null,
                            tint = DmMuted.copy(alpha = 0.6f),
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = if (!query.isNullOrBlank()) "No downloads match your search" else when (currentTab) {
                                DownloadsTab.ALL -> "No downloads yet"
                                DownloadsTab.ACTIVE -> "Nothing is downloading"
                                DownloadsTab.FINISHED -> "No finished downloads"
                                DownloadsTab.FAILED -> "No failed downloads"
                            },
                            color = DmMuted,
                            fontSize = 14.sp,
                        )
                        if (currentTab == DownloadsTab.ALL && query.isNullOrBlank()) {
                            Text(
                                text = "Tap + to add a link, or save media from the browser",
                                color = DmMuted.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // Room to scroll the last row's buttons out from under the + button.
                contentPadding = PaddingValues(bottom = 72.dp),
            ) {
                if (showSummary && (tab == DownloadsTab.ALL || tab == DownloadsTab.ACTIVE)) {
                    item(key = "summary", contentType = "summary") {
                        Text(
                            text = summary.value?.text.orEmpty(),
                            style = Tabular,
                            color = DmMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                        )
                    }
                }
                // Both lists are keyed by their own stable id, so rows animate in,
                // out and past each other instead of snapping.
                items(visibleGalleryJobs, key = { "gallery-${it.id}" }, contentType = { "gallery" }) { job ->
                    DmGalleryJobRow(
                        job = job,
                        onDismiss = { viewModel.dismissGalleryJob(job.id) },
                        modifier = motionAnimateItem(),
                    )
                    HorizontalDivider(color = SurfaceElevated, thickness = 1.dp)
                }
                items(visible, key = { it }, contentType = { "download" }) { id ->
                    val item by remember(id) { derivedStateOf { itemsById.value[id] } }
                    Column(motionAnimateItem()) {
                        item?.let {
                            DownloadRow(
                                item = it,
                                missing = id in missing,
                                selectionMode = selectionMode,
                                selected = id in selectedIds,
                                onAction = onRowAction,
                            )
                        }
                        HorizontalDivider(color = SurfaceElevated, thickness = 1.dp)
                    }
                }
            }
        }
    }

        if (!selectionMode) {
            AddDownloadFab(
                expanded = fabExpanded,
                onToggle = { fabExpanded = !fabExpanded },
                onAddLink = {
                    fabExpanded = false
                    addLinkUrl = ""
                    addLinkReferer = ""
                    addLinkName = ""
                    addLinkWifiOnly = wifiOnly
                    addLinkGalleryMode = false
                    addLinkOpen = true
                },
                onGalleryAlbum = {
                    fabExpanded = false
                    addLinkUrl = ""
                    addLinkReferer = ""
                    addLinkName = ""
                    addLinkWifiOnly = wifiOnly
                    addLinkGalleryMode = true
                    addLinkOpen = true
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 16.dp),
            )
        }

    }

    if (addLinkOpen) {
        AddLinkDialog(
            link = addLinkUrl,
            onLinkChange = {
                addLinkUrl = it
                if (GalleryAlbumCrawler.isGalleryAlbumUrl(it)) {
                    addLinkGalleryMode = true
                }
            },
            referer = addLinkReferer,
            onRefererChange = { addLinkReferer = it },
            fileName = addLinkName,
            onFileNameChange = { addLinkName = it },
            wifiOnly = addLinkWifiOnly,
            onWifiOnlyChange = { addLinkWifiOnly = it },
            galleryMode = addLinkGalleryMode,
            onGalleryModeChange = { addLinkGalleryMode = it },
            galleryBusy = galleryBusy,
            galleryStatus = galleryStatus,
            onDismiss = { addLinkOpen = false },
            onAdd = {
                val url = addLinkUrl.trim()
                if (url.isBlank()) {
                    Toast.makeText(context, "Paste an HTTP(S) link", Toast.LENGTH_SHORT).show()
                    return@AddLinkDialog
                }
                val asGallery = addLinkGalleryMode || GalleryAlbumCrawler.isGalleryAlbumUrl(url)
                if (asGallery) {
                    if (!GalleryAlbumCrawler.isGalleryAlbumUrl(url)) {
                        Toast.makeText(
                            context,
                            "Need a gallery/post link (e-hentai /g/… or pawchive.pw/…/post/…)",
                            Toast.LENGTH_LONG,
                        ).show()
                        return@AddLinkDialog
                    }
                    viewModel.addGalleryAlbum(
                        rawUrl = url,
                        referer = addLinkReferer,
                        wifiOnlyThis = if (addLinkWifiOnly) true else null,
                        folderName = addLinkName.takeIf { it.isNotBlank() },
                    )
                    // Keep dialog open so another album link can be queued immediately.
                    addLinkUrl = ""
                    addLinkName = ""
                    addLinkReferer = ""
                    Toast.makeText(context, "Album queued — paste another link if needed", Toast.LENGTH_SHORT).show()
                } else {
                    viewModel.addLink(
                        rawUrl = url,
                        fileName = addLinkName.takeIf { it.isNotBlank() },
                        referer = addLinkReferer,
                        wifiOnlyThis = if (addLinkWifiOnly) true else null,
                    )
                    addLinkOpen = false
                }
            },
        )
    }

    deleteConfirmIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { deleteConfirmIds = null },
            title = { Text("Remove download?") },
            text = {
                Column {
                    Text("Remove from the list. Optionally delete the file from storage.")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 12.dp),
                    ) {
                        Checkbox(
                            checked = deleteFromStorage,
                            onCheckedChange = { deleteFromStorage = it },
                        )
                        Text(
                            "Also delete file from storage",
                            color = DmText,
                            modifier = Modifier.clickable { deleteFromStorage = !deleteFromStorage },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteMany(ids, deleteFromStorage)
                        selectedIds = emptySet()
                        deleteConfirmIds = null
                    },
                ) { Text("Remove", color = DmError) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmIds = null }) { Text("Cancel") }
            },
        )
    }

    renameTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename in list") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("File name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.rename(item.id, renameText)
                        renameTarget = null
                    },
                ) { Text("Save", color = DmAccent) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    propertiesItem?.let { item ->
        PropertiesDialog(
            item = item,
            wifiOnly = wifiOnly,
            onDismiss = { propertiesItem = null },
            onShare = {
                propertiesItem = null
                onRowAction(RowAction.SHARE, item)
            },
            onOpen = {
                propertiesItem = null
                onRowAction(RowAction.OPEN, item)
            },
            onOpenUrl = { url ->
                propertiesItem = null
                onOpenUrl(url)
            },
        )
    }

    markExtractedPromptId?.let { id ->
        AlertDialog(
            onDismissRequest = { markExtractedPromptId = null },
            title = { Text("Extracted?") },
            text = { Text("Opened in your file manager. Mark extracted after you unpack it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.markExtracted(id, true)
                        markExtractedPromptId = null
                    },
                ) { Text("Mark extracted", color = DmAccent) }
            },
            dismissButton = {
                TextButton(onClick = { markExtractedPromptId = null }) { Text("Later") }
            },
        )
    }
}

@Composable
private fun AddDownloadFab(
    expanded: Boolean,
    onToggle: () -> Unit,
    onAddLink: () -> Unit,
    onGalleryAlbum: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The speed-dial rows grow out of the button and fold back into it.
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(motionSpec(Motion.Standard)) +
                expandVertically(motionSpec(Motion.Standard), expandFrom = Alignment.Bottom),
            exit = fadeOut(motionSpec(Motion.Fast)) +
                shrinkVertically(motionSpec(Motion.Fast), shrinkTowards = Alignment.Bottom),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FabSpeedItem(
                    label = "Gallery album",
                    icon = Icons.Outlined.Image,
                    onClick = onGalleryAlbum,
                )
                FabSpeedItem(
                    label = "Add link",
                    icon = Icons.Outlined.Link,
                    onClick = onAddLink,
                )
            }
        }
        SmallFloatingActionButton(
            onClick = onToggle,
            containerColor = DmAccent,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            // The plus turns into a close: the icon crossfades while the glyph rotates,
            // so the button reads as one shape changing its mind.
            val rotation by animateFloatAsState(
                targetValue = if (expanded) 90f else 0f,
                animationSpec = motionSpec(Motion.Standard),
                label = "fabIconRotation",
            )
            Crossfade(
                targetState = expanded,
                animationSpec = motionSpec(Motion.Fast),
                modifier = Modifier.graphicsLayer { rotationZ = rotation },
                label = "fabIcon",
            ) { open ->
                Icon(
                    imageVector = if (open) Icons.Outlined.Close else Icons.Outlined.Add,
                    contentDescription = if (open) "Close" else "Add download",
                )
            }
        }
    }
}

@Composable
private fun FabSpeedItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(SoftShape)
                .pressScale(interactionSource, pressedScale = 0.95f)
                .background(SurfaceCard)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(label, color = DmText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(SoftShape)
                .pressScale(interactionSource, pressedScale = 0.9f)
                .background(SurfaceCard)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = DmText, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun AddLinkDialog(
    link: String,
    onLinkChange: (String) -> Unit,
    referer: String,
    onRefererChange: (String) -> Unit,
    fileName: String,
    onFileNameChange: (String) -> Unit,
    wifiOnly: Boolean,
    onWifiOnlyChange: (Boolean) -> Unit,
    galleryMode: Boolean,
    onGalleryModeChange: (Boolean) -> Unit,
    galleryBusy: Boolean,
    galleryStatus: String?,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
) {
    val fieldColors = TextFieldDefaults.colors(
        focusedTextColor = DmText,
        unfocusedTextColor = DmText,
        focusedContainerColor = SurfaceElevated,
        unfocusedContainerColor = SurfaceElevated,
        cursorColor = DmAccent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        focusedLabelColor = DmMuted,
        unfocusedLabelColor = DmMuted,
    )
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateEntrance()
                .clip(SoftShape)
                .background(SurfaceCard)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (galleryMode) "Download gallery album" else "Add download",
                    color = DmText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (galleryMode) Icons.Outlined.Image else Icons.Outlined.CloudDownload,
                    null,
                    tint = DmMuted,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (galleryMode) "Gallery page link:" else "Link:",
                color = DmMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = link,
                onValueChange = onLinkChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                maxLines = 3,
                placeholder = {
                    Text(
                        if (galleryMode) {
                            "Paste album/post link (multiple jobs OK)"
                        } else {
                            "HTTP(S) download link"
                        },
                        color = DmMuted,
                    )
                },
                colors = fieldColors,
            )
            Spacer(Modifier.height(10.dp))
            Text("Download/Referer page link", color = DmMuted, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = referer,
                onValueChange = onRefererChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("leave empty if not sure", color = DmMuted) },
                colors = fieldColors,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                if (galleryMode) "Folder name (optional):" else "Save as:",
                color = DmMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = fileName,
                onValueChange = onFileNameChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        if (galleryMode) "Uses gallery title if empty" else "File name (optional)",
                        color = DmMuted,
                    )
                },
                colors = fieldColors,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (galleryMode) {
                    "Path: Download/VGallery/<gallery title>/"
                } else {
                    "Path: /storage/emulated/0/Download/VGallery"
                },
                color = DmTabActive,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onGalleryModeChange(!galleryMode) },
            ) {
                Checkbox(
                    checked = galleryMode,
                    onCheckedChange = onGalleryModeChange,
                )
                Text(
                    "Grab all images (every pagination page)",
                    color = DmText,
                    fontSize = 13.sp,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = wifiOnly,
                    onCheckedChange = onWifiOnlyChange,
                )
                Text("Wi‑Fi only", color = DmText, fontSize = 13.sp)
            }
            Text(
                if (galleryMode) {
                    "Photos/GIFs/videos only (no zip/rar). Each file starts downloading as soon as it is grabbed. Multiple links can run together."
                } else {
                    "Supports direct HTTP(S) download links."
                },
                color = DmMuted,
                fontSize = 11.sp,
            )
            if (galleryBusy && !galleryStatus.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = DmProgress,
                    trackColor = DmProgressTrack,
                )
                Text(galleryStatus.orEmpty(), color = DmText, fontSize = 11.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel", color = DmMuted) }
                TextButton(onClick = onAdd) {
                    Text(
                        if (galleryMode) "Grab all" else "Add",
                        color = DmAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun DmMenuItem(label: String, checked: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = DmText) },
        trailingIcon = if (checked) {
            { Icon(Icons.Outlined.Check, "On", tint = DmAccent, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        onClick = onClick,
    )
}

/** Tabs or the search field, then the search and options buttons: always one row. */
@Composable
internal fun DownloadsHeader(
    list: DownloadsListState,
    tab: DownloadsTab,
    onTab: (DownloadsTab) -> Unit,
    query: String?,
    onQuery: (String?) -> Unit,
    menu: @Composable (close: () -> Unit) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (query == null) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 4.dp)) {
                DownloadsTab.entries.forEach { entry ->
                    val count = list.counts[entry] ?: 0
                    // Failures get a tab only when there are any.
                    if (entry != DownloadsTab.FAILED || count > 0 || tab == entry) {
                        DmTab(
                            label = if (count > 0) "${entry.label} ($count)" else entry.label,
                            selected = tab == entry,
                            onClick = { onTab(entry) },
                        )
                    }
                }
            }
            IconButton(onClick = { onQuery("") }) {
                Icon(Icons.Outlined.Search, "Search downloads", tint = DmMuted, modifier = Modifier.size(20.dp))
            }
        } else {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            IconButton(onClick = { onQuery(null) }) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    "Close search",
                    tint = DmText,
                    modifier = Modifier.size(20.dp),
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = DmText, fontSize = 15.sp),
                cursorBrush = SolidColor(DmAccent),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search by name", color = DmMuted, fontSize = 15.sp)
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Outlined.Close, "Clear search", tint = DmMuted, modifier = Modifier.size(18.dp))
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Outlined.MoreVert, "Options", tint = DmMuted, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.background(SurfaceCard),
            ) {
                menu { menuOpen = false }
            }
        }
    }
}

@Composable
private fun DmTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val textColor by animateColorAsState(
        targetValue = if (selected) DmText else DmMuted,
        animationSpec = motionSpec(Motion.Standard),
        label = "dmTabText",
    )
    val underlineColor by animateColorAsState(
        targetValue = if (selected) DmTabActive else Color.Transparent,
        animationSpec = motionSpec(Motion.Standard),
        label = "dmTabUnderline",
    )
    val underlineScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.6f,
        animationSpec = motionSpec(Motion.Standard),
        label = "dmTabUnderlineScale",
    )
    Column(
        modifier = Modifier
            .pressScale(interactionSource, pressedScale = 0.94f)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Tab,
                onClick = onClick,
            )
            .fillMaxHeight()
            .width(IntrinsicSize.Max)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = Tabular,
                color = textColor,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .height(2.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = underlineScale
                }
                .background(underlineColor),
        )
    }
}

@Composable
private fun DmGalleryJobRow(
    job: GalleryJobProgress,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = when (job.phase) {
        GalleryJobProgress.Phase.SCANNING -> job.grabProgressFraction
        else -> job.downloadProgressFraction
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = motionSpec(Motion.Fast),
        label = "galleryJobProgress",
    )
    val accent = when (job.phase) {
        GalleryJobProgress.Phase.FAILED -> DmError
        GalleryJobProgress.Phase.DONE -> DmResumeYes
        else -> DmProgress
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(SoftShape)
                .background(SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Image,
                contentDescription = null,
                tint = DmText,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = job.title,
                color = DmText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = when (job.phase) {
                    GalleryJobProgress.Phase.SCANNING -> "Gallery · grabbing originals"
                    GalleryJobProgress.Phase.DOWNLOADING -> "Gallery · downloading"
                    GalleryJobProgress.Phase.DONE -> "Gallery · finished"
                    GalleryJobProgress.Phase.FAILED -> "Gallery · failed"
                },
                color = DmAccent,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(SoftShape),
                color = accent,
                trackColor = DmProgressTrack,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = job.statusLine,
                color = if (job.phase == GalleryJobProgress.Phase.FAILED) DmError else DmMuted,
                fontSize = 12.sp,
                style = Tabular,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (job.phase == GalleryJobProgress.Phase.SCANNING && job.grabTotal > 0) {
                Text(
                    text = "Total on post: ${job.grabTotal}",
                    color = DmMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (job.phase == GalleryJobProgress.Phase.DONE ||
            job.phase == GalleryJobProgress.Phase.FAILED
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = DmMuted)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadRow(
    item: DownloadItem,
    missing: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onAction: (RowAction, DownloadItem) -> Unit,
) {
    val finished = item.status == DownloadStatus.COMPLETED
    val gone = finished && missing
    val failed = item.status == DownloadStatus.FAILED
    val retryable = failed || item.status == DownloadStatus.CANCELLED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) DmRow else Color.Transparent)
            .combinedClickable(
                onClick = {
                    when {
                        selectionMode -> onAction(RowAction.TOGGLE, item)
                        finished -> onAction(RowAction.OPEN, item)
                        item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.QUEUED ->
                            onAction(RowAction.START, item)
                        retryable -> onAction(RowAction.RETRY, item)
                    }
                },
                onLongClick = { onAction(RowAction.SELECT, item) },
            )
            .heightIn(min = 64.dp)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (selected) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                contentDescription = if (selected) "Selected" else "Not selected",
                tint = if (selected) DmTabActive else DmMuted,
                modifier = Modifier.padding(end = 12.dp).size(20.dp),
            )
        }
        DownloadThumb(item, showPicture = finished && !missing)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.fileName,
                    color = if (gone) DmMuted else DmText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.extracted) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Outlined.Unarchive,
                        contentDescription = "Extracted",
                        tint = DmMuted,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            DownloadBar(item)
            Spacer(Modifier.height(4.dp))
            Text(
                text = rowStatusText(item, missing),
                style = Tabular,
                color = if (failed || gone) DmError else DmMuted,
                fontSize = 12.sp,
                maxLines = if (failed) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selectionMode) {
            Spacer(Modifier.width(12.dp))
        } else {
            when {
                item.status == DownloadStatus.RUNNING ->
                    RowButton(Icons.Filled.Pause, "Pause") { onAction(RowAction.PAUSE, item) }
                item.status == DownloadStatus.PAUSED ->
                    RowButton(Icons.Filled.PlayArrow, "Resume") { onAction(RowAction.START, item) }
                item.status == DownloadStatus.QUEUED ->
                    RowButton(Icons.Filled.PlayArrow, "Start now") { onAction(RowAction.START, item) }
                retryable -> RowButton(Icons.Outlined.Refresh, "Retry") { onAction(RowAction.RETRY, item) }
                gone -> RowButton(Icons.Outlined.Refresh, "Redownload") { onAction(RowAction.RETRY, item) }
            }
            RowMenu(item, missing, onAction)
        }
    }
}

/** The file's own picture once it is saved, otherwise the icon of its type. */
@Composable
private fun DownloadThumb(item: DownloadItem, showPicture: Boolean) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(SoftShape)
            .background(SurfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        Icon(categoryIcon(item), contentDescription = null, tint = DmMuted, modifier = Modifier.size(22.dp))
        val uri = item.localUri
        if (showPicture && uri != null &&
            (item.category == DownloadCategory.IMAGE || item.category == DownloadCategory.VIDEO)
        ) {
            val context = LocalContext.current
            AsyncImage(
                model = remember(uri) { gridImageRequest(context, Uri.parse(uri)) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun DownloadBar(item: DownloadItem) {
    val running = item.status == DownloadStatus.RUNNING
    val waiting = item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.QUEUED
    val fraction = item.progressFraction
    if (!running && !(waiting && item.bytesDownloaded > 0L && fraction != null)) return
    val modifier = Modifier
        .padding(top = 6.dp)
        .fillMaxWidth()
        .height(3.dp)
        .clip(SoftShape)
    if (fraction == null) {
        LinearProgressIndicator(modifier = modifier, color = DmProgress, trackColor = DmProgressTrack)
    } else {
        val shown by animateFloatAsState(fraction, motionSpec(Motion.Standard), label = "downloadProgress")
        LinearProgressIndicator(
            progress = { shown },
            modifier = modifier,
            color = if (running) DmProgress else DmMuted,
            trackColor = DmProgressTrack,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, label, tint = DmText, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun RowMenu(item: DownloadItem, missing: Boolean, onAction: (RowAction, DownloadItem) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, "More", tint = DmMuted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.background(SurfaceCard),
        ) {
            @Composable
            fun entry(label: String, action: RowAction) =
                DmMenuItem(label) { open = false; onAction(action, item) }

            when (item.status) {
                DownloadStatus.COMPLETED -> {
                    if (!missing) {
                        entry("Open", RowAction.OPEN)
                        entry("Share", RowAction.SHARE)
                        entry("Open Downloads folder", RowAction.FOLDER)
                    }
                    entry("Redownload", RowAction.RETRY)
                }
                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> entry("Retry", RowAction.RETRY)
                else -> entry("Cancel", RowAction.CANCEL)
            }
            entry("Copy download link", RowAction.COPY_LINK)
            entry("Rename in list", RowAction.RENAME)
            entry("Properties", RowAction.PROPERTIES)
            entry("Remove", RowAction.REMOVE)
        }
    }
}

@Composable
private fun PropertiesDialog(
    item: DownloadItem,
    wifiOnly: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onOpenUrl: (String) -> Unit = {},
) {
    val path = remember(item.localUri) {
        item.localUri?.let { uri ->
            runCatching {
                val parsed = Uri.parse(uri)
                parsed.path?.takeIf { it.isNotBlank() }
                    ?: "/storage/emulated/0/${Environment.DIRECTORY_DOWNLOADS}/VGallery"
            }.getOrDefault("/storage/emulated/0/${Environment.DIRECTORY_DOWNLOADS}/VGallery")
        } ?: "/storage/emulated/0/${Environment.DIRECTORY_DOWNLOADS}/VGallery"
    }
    val activeMs = max(0L, item.updatedAt - item.createdAt)
    val avgSpeed = if (activeMs > 0L && item.bytesDownloaded > 0L) {
        (item.bytesDownloaded * 1000L) / activeMs
    } else {
        0L
    }
    val dateFmt = remember {
        SimpleDateFormat("MMM dd, yyyy h:mm a", Locale.US)
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SoftShape)
                .background(SurfaceCard)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Properties",
                    color = DmText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Outlined.CloudDownload, null, tint = DmMuted, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                PropRow("Name", item.fileName)
                PropRow(
                    label = "Download page",
                    value = item.referer?.takeIf { it.isNotBlank() } ?: "—",
                    clickable = !item.referer.isNullOrBlank(),
                    onClick = { item.referer?.takeIf { it.isNotBlank() }?.let(onOpenUrl) },
                )
                PropRow(
                    label = "Download link",
                    value = item.url,
                    clickable = item.url.isNotBlank() &&
                        (item.url.startsWith("http://", true) ||
                            item.url.startsWith("https://", true)),
                    onClick = { onOpenUrl(item.url) },
                )
                PropRow("Path", path)
                PropRow("Wi‑Fi only", if (wifiOnly) "Yes" else "No")
                PropRow(
                    "Size",
                    if (item.totalBytes > 0L) {
                        "${DownloadNotifier.formatBytes(item.totalBytes)} (${item.totalBytes} bytes)"
                    } else {
                        "—"
                    },
                )
                PropRow(
                    "Finished",
                    if (item.bytesDownloaded > 0L) {
                        "${DownloadNotifier.formatBytes(item.bytesDownloaded)} (${item.bytesDownloaded} bytes)"
                    } else {
                        "—"
                    },
                )
                PropRow("Average speed", if (avgSpeed > 0L) DownloadNotifier.formatSpeed(avgSpeed) else "—")
                PropRow("Date added", dateFmt.format(Date(item.createdAt)))
                PropRow("Active time", formatDuration(activeMs))
                if (item.status == DownloadStatus.COMPLETED) {
                    PropRow("Date completed", dateFmt.format(Date(item.updatedAt)))
                }
                if (item.errorMessage != null) {
                    PropRow("Error", item.errorMessage)
                }
                Spacer(Modifier.height(8.dp))
                Text("Additional information", color = DmMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                PropRow("Category", item.category.name.lowercase().replaceFirstChar(Char::uppercase))
                PropRow("MIME", item.mimeType ?: "—")
                item.checksumSha256?.let { PropRow("SHA-256", it) }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("Close", color = DmMuted) }
                if (item.status == DownloadStatus.COMPLETED) {
                    TextButton(onClick = onShare) { Text("Share", color = DmAccent) }
                    TextButton(onClick = onOpen) { Text("Open", color = DmAccent) }
                }
            }
        }
    }
}

@Composable
private fun PropRow(
    label: String,
    value: String,
    clickable: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .then(
                if (clickable && onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = DmMuted,
            fontSize = 12.sp,
            modifier = Modifier.width(110.dp),
        )
        Text(
            text = value,
            color = if (clickable) DmAccent else DmText,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SelectionHeader(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DmRow)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, "Cancel", tint = DmText)
        }
        Text(
            text = "$count selected",
            color = DmText,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onSelectAll) {
            Text(if (allSelected) "Clear all" else "Select all", color = DmAccent)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.Delete, "Delete", tint = DmError)
        }
    }
}

private fun categoryIcon(item: DownloadItem): ImageVector = when (item.category) {
    DownloadCategory.VIDEO -> Icons.Outlined.Movie
    DownloadCategory.IMAGE -> Icons.Outlined.Image
    DownloadCategory.ARCHIVE -> Icons.Outlined.FolderZip
    DownloadCategory.AUDIO -> Icons.Outlined.AudioFile
    DownloadCategory.OTHER -> Icons.Outlined.Description
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return when {
        h > 0L -> "${h}h${m}m${s}s"
        m > 0L -> "${m}m${s}s"
        else -> "${s}s"
    }
}

private fun archiveMime(item: DownloadItem): String {
    val name = item.fileName.lowercase()
    return when {
        name.endsWith(".rar") -> "application/x-rar-compressed"
        name.endsWith(".zip") -> "application/zip"
        !item.mimeType.isNullOrBlank() -> item.mimeType
        else -> "application/octet-stream"
    }
}

private fun openDownload(context: Context, item: DownloadItem): Boolean {
    val uriString = item.localUri
    if (uriString.isNullOrBlank()) {
        Toast.makeText(context, "File not available yet", Toast.LENGTH_SHORT).show()
        return false
    }
    val uri = Uri.parse(uriString)
    val mime = if (item.isArchive()) archiveMime(item) else (item.mimeType ?: "*/*")
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(
            Intent.createChooser(view, if (item.isArchive()) "Extract with file manager" else "Open with")
                .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
        )
        true
    } catch (_: Exception) {
        Toast.makeText(context, "Could not open file", Toast.LENGTH_SHORT).show()
        false
    }
}

private fun shareDownload(context: Context, item: DownloadItem) {
    val uriString = item.localUri ?: run {
        Toast.makeText(context, "File not available", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType ?: "*/*"
        putExtra(Intent.EXTRA_STREAM, Uri.parse(uriString))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun openDownloadsFolder(context: Context) {
    try {
        context.startActivity(
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Exception) {
        Toast.makeText(context, "Open the Download/VGallery folder in Files", Toast.LENGTH_LONG).show()
    }
}
