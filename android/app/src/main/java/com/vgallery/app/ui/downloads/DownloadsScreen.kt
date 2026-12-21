package com.vgallery.app.ui.downloads

import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.SurfaceCard
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.Black
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.RectangleShape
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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.outlined.ContentPaste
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
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.text.font.FontFamily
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
import kotlin.math.roundToInt

private val DmBg: Color
    @Composable @ReadOnlyComposable get() = Black
private val DmRow: Color
    @Composable @ReadOnlyComposable get() = SurfaceVariant
private val DmFinished: Color
    @Composable @ReadOnlyComposable get() = Violet500.copy(alpha = 0.10f)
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

private enum class DownloadsTab { ALL, DOWNLOADING, FINISHED, ERROR }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(
    /** Open a page or download URL in the in-app browser (Properties link taps). */
    onOpenUrl: (String) -> Unit = {},
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    val speedLimit by viewModel.speedLimitKbps.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var tab by remember { mutableStateOf(DownloadsTab.ALL) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var deleteConfirmIds by remember { mutableStateOf<Set<String>?>(null) }
    var deleteFromStorage by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var propertiesItem by remember { mutableStateOf<DownloadItem?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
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
            DownloadsTab.DOWNLOADING -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.SCANNING ||
                    it.phase == GalleryJobProgress.Phase.DOWNLOADING
            }
            DownloadsTab.FINISHED -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.DONE
            }
            DownloadsTab.ERROR -> galleryJobs.filter {
                it.phase == GalleryJobProgress.Phase.FAILED
            }
        }
    }

    val pickTextFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        fabExpanded = false
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            Toast.makeText(context, "Empty file", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        viewModel.addLinksFromText(text)
    }
    val downloading = remember(items) {
        items.filter {
            it.status == DownloadStatus.RUNNING ||
                it.status == DownloadStatus.QUEUED ||
                it.status == DownloadStatus.PAUSED
        }
    }
    val finished = remember(items) { items.filter { it.status == DownloadStatus.COMPLETED } }
    val errors = remember(items) {
        items.filter {
            it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
        }
    }
    val visible = remember(items, tab) {
        when (tab) {
            DownloadsTab.ALL -> items
            DownloadsTab.DOWNLOADING -> downloading
            DownloadsTab.FINISHED -> finished
            DownloadsTab.ERROR -> errors
        }
    }
    val allIds = remember(visible) { visible.map { it.id }.toSet() }

    BackHandler(enabled = selectionMode) { selectedIds = emptySet() }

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
                    allSelected = selectedIds.size == allIds.size && allIds.isNotEmpty(),
                    onClose = { selectedIds = emptySet() },
                    onSelectAll = {
                        selectedIds = if (selectedIds.size == allIds.size) emptySet() else allIds
                    },
                    onDelete = {
                        deleteFromStorage = false
                        deleteConfirmIds = selectedIds
                    },
                )
            } else {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 4.dp, end = 4.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DmTab(
                            label = "ALL (${items.size})",
                            selected = tab == DownloadsTab.ALL,
                            onClick = { tab = DownloadsTab.ALL },
                        )
                        DmTab(
                            label = "DOWNLOADING (${downloading.size})",
                            selected = tab == DownloadsTab.DOWNLOADING,
                            onClick = { tab = DownloadsTab.DOWNLOADING },
                        )
                        DmTab(
                            label = "FINISHED (${finished.size})",
                            selected = tab == DownloadsTab.FINISHED,
                            onClick = { tab = DownloadsTab.FINISHED },
                        )
                        DmTab(
                            label = "ERROR${if (errors.isNotEmpty()) " (${errors.size})" else ""}",
                            selected = tab == DownloadsTab.ERROR,
                            onClick = { tab = DownloadsTab.ERROR },
                        )
                        Spacer(Modifier.weight(1f))
                        Box {
                            IconButton(onClick = { settingsOpen = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.MoreVert, "Options", tint = DmMuted, modifier = Modifier.size(20.dp))
                            }
                            DropdownMenu(
                                expanded = settingsOpen,
                                onDismissRequest = { settingsOpen = false },
                                modifier = Modifier.background(SurfaceCard),
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (wifiOnly) "Wi‑Fi only ✓" else "Wi‑Fi only", color = DmText) },
                                    leadingIcon = { Icon(Icons.Outlined.Wifi, null, tint = DmText) },
                                    onClick = {
                                        viewModel.setWifiOnly(!wifiOnly)
                                        settingsOpen = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (speedLimit == 0) "Speed: Unlimited" else "Speed: ${speedLimit} KB/s",
                                            color = DmText,
                                        )
                                    },
                                    onClick = {
                                        val next = when (speedLimit) {
                                            0 -> 512
                                            512 -> 1024
                                            1024 -> 2048
                                            else -> 0
                                        }
                                        viewModel.setSpeedLimitKbps(next)
                                        settingsOpen = false
                                    },
                                )
                                if (finished.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Clear finished", color = DmText) },
                                        onClick = {
                                            settingsOpen = false
                                            deleteFromStorage = false
                                            deleteConfirmIds = finished.map { it.id }.toSet()
                                        },
                                    )
                                }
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
                            text = when (currentTab) {
                                DownloadsTab.ALL -> "No downloads yet"
                                DownloadsTab.DOWNLOADING -> "Nothing downloading"
                                DownloadsTab.FINISHED -> "No finished downloads"
                                DownloadsTab.ERROR -> "No errors"
                            },
                            color = DmMuted,
                            fontSize = 14.sp,
                        )
                        if (currentTab == DownloadsTab.ALL) {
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
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                // Both lists are keyed by their own stable id, so rows animate in,
                // out and past each other instead of snapping.
                items(visibleGalleryJobs, key = { "gallery-${it.id}" }) { job ->
                    DmGalleryJobRow(
                        job = job,
                        onDismiss = { viewModel.dismissGalleryJob(job.id) },
                        modifier = motionAnimateItem(),
                    )
                    HorizontalDivider(color = SurfaceElevated, thickness = 1.dp)
                }
                items(visible, key = { it.id }) { item ->
                    DmDownloadRow(
                        item = item,
                        wifiOnly = wifiOnly,
                        selectionMode = selectionMode,
                        selected = item.id in selectedIds,
                        modifier = motionAnimateItem(),
                        onToggleSelect = {
                            selectedIds =
                                if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                        },
                        onLongPress = { selectedIds = selectedIds + item.id },
                        onPause = { viewModel.pause(item.id) },
                        onResume = { viewModel.resume(item.id) },
                        onStart = { viewModel.start(item.id) },
                        onRetry = { viewModel.retry(item.id) },
                        onOpen = {
                            val opened = openDownload(context, item)
                            if (opened && item.isArchive() && !item.extracted) {
                                markExtractedPromptId = item.id
                            }
                        },
                        onShare = { shareDownload(context, item) },
                        onOpenFolder = { openContainingFolder(context, item) },
                        onRedownload = { viewModel.retry(item.id) },
                        onRemove = {
                            deleteFromStorage = false
                            deleteConfirmIds = setOf(item.id)
                        },
                        onCopyLink = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("download", item.url))
                            Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                        },
                        onRename = {
                            renameTarget = item
                            renameText = item.fileName
                        },
                        onProperties = { propertiesItem = item },
                    )
                    HorizontalDivider(color = SurfaceElevated, thickness = 1.dp)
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
                onFromClipboard = {
                    fabExpanded = false
                    val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .primaryClip
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                    if (clip.isBlank()) {
                        Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                    } else {
                        addLinkUrl = clip
                        addLinkReferer = ""
                        addLinkName = ""
                        addLinkWifiOnly = wifiOnly
                        addLinkGalleryMode = GalleryAlbumCrawler.isGalleryAlbumUrl(clip)
                        addLinkOpen = true
                    }
                },
                onImportText = {
                    pickTextFile.launch(arrayOf("text/plain", "text/*", "*/*"))
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 16.dp),
            )
        }

        if (galleryBusy && galleryStatus != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(16.dp)
                    .clip(RectangleShape)
                    .background(SurfaceCard)
                    .padding(12.dp),
            ) {
                Text("Gallery album", color = DmAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = DmProgress,
                    trackColor = DmProgressTrack,
                )
                Spacer(Modifier.height(6.dp))
                Text(galleryStatus.orEmpty(), color = DmText, fontSize = 12.sp)
            }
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
            title = { Text("Rename") },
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
                shareDownload(context, item)
                propertiesItem = null
            },
            onOpen = {
                openDownload(context, item)
                propertiesItem = null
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
    onFromClipboard: () -> Unit,
    onImportText: () -> Unit,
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
                    label = "Import from text file",
                    icon = Icons.Outlined.Description,
                    color = Color(0xFF66BB6A),
                    onClick = onImportText,
                )
                FabSpeedItem(
                    label = "From clipboard",
                    icon = Icons.Outlined.ContentPaste,
                    color = Color(0xFFFFA726),
                    onClick = onFromClipboard,
                )
                FabSpeedItem(
                    label = "Gallery album",
                    icon = Icons.Outlined.Image,
                    color = Color(0xFFAB47BC),
                    onClick = onGalleryAlbum,
                )
                FabSpeedItem(
                    label = "Add link",
                    icon = Icons.Outlined.Link,
                    color = Color(0xFF42A5F5),
                    onClick = onAddLink,
                )
            }
        }
        FloatingActionButton(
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
    color: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RectangleShape)
                .pressScale(interactionSource, pressedScale = 0.95f)
                .background(color)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(label, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RectangleShape)
                .pressScale(interactionSource, pressedScale = 0.9f)
                .background(color)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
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
                .clip(RectangleShape)
                .background(SurfaceCard)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (galleryMode) "Download gallery album" else "Download file!",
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
                Text("Wifi only", color = DmText, fontSize = 13.sp)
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
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onAdd) {
                    Text(
                        if (galleryMode) "GRAB ALL" else "ADD",
                        color = DmAccent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row {
                    TextButton(onClick = onDismiss) {
                        Text("CANCEL", color = DmAccent, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = onAdd) {
                        Text(
                            if (galleryMode) "START" else "CONNECT",
                            color = DmAccent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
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
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .height(2.dp)
                .widthIn(min = 28.dp)
                .fillMaxWidth(0.9f)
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
            .background(SurfaceCard)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RectangleShape)
                .background(Color(0xFFAB47BC).copy(alpha = 0.9f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Image,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = job.title,
                color = DmText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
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
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RectangleShape),
                color = accent,
                trackColor = DmProgressTrack,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = job.statusLine,
                color = if (job.phase == GalleryJobProgress.Phase.FAILED) DmError else DmMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (job.phase == GalleryJobProgress.Phase.SCANNING && job.grabTotal > 0) {
                Text(
                    text = "Total on post: ${job.grabTotal}",
                    color = DmMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (job.phase == GalleryJobProgress.Phase.DOWNLOADING ||
                job.phase == GalleryJobProgress.Phase.DONE
            ) {
                Text(
                    text = buildString {
                        append("${job.downloadCompleted} done")
                        if (job.downloadRunning > 0) append(" · ${job.downloadRunning} active")
                        if (job.downloadQueued > 0) append(" · ${job.downloadQueued} queued")
                        if (job.downloadFailed > 0) append(" · ${job.downloadFailed} failed")
                        append(" / ${job.downloadTotal} total")
                    },
                    color = DmMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (job.phase == GalleryJobProgress.Phase.DONE ||
            job.phase == GalleryJobProgress.Phase.FAILED
        ) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = DmMuted)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DmDownloadRow(
    item: DownloadItem,
    wifiOnly: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onLongPress: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStart: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onOpenFolder: () -> Unit,
    onRedownload: () -> Unit,
    onRemove: () -> Unit,
    onCopyLink: () -> Unit,
    onRename: () -> Unit,
    onProperties: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val finished = item.status == DownloadStatus.COMPLETED
    val progress = when {
        item.totalBytes > 0L ->
            ((item.bytesDownloaded.toDouble() / item.totalBytes.toDouble()) * 100.0)
                .coerceIn(0.0, 100.0)
                .roundToInt()
        finished -> 100
        else -> 0
    }
    val sizeLabel = when {
        item.totalBytes > 0L -> formatBytesCompact(item.totalBytes)
        item.bytesDownloaded > 0L -> formatBytesCompact(item.bytesDownloaded)
        else -> "—"
    }
    val canResume = item.bytesDownloaded > 0L ||
        item.status == DownloadStatus.PAUSED ||
        item.status == DownloadStatus.RUNNING ||
        finished

    val animatedProgress by animateFloatAsState(
        targetValue = (progress / 100f).coerceIn(0f, 1f),
        animationSpec = motionSpec(Motion.Fast),
        label = "downloadProgress",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (finished) DmFinished else DmRow)
            .combinedClickable(
                onClick = {
                    when {
                        selectionMode -> onToggleSelect()
                        finished -> onOpen()
                        item.status == DownloadStatus.PAUSED -> onResume()
                        item.status == DownloadStatus.QUEUED -> onStart()
                        item.status == DownloadStatus.FAILED ||
                            item.status == DownloadStatus.CANCELLED -> onRetry()
                    }
                },
                onLongClick = onLongPress,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (selected) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                contentDescription = null,
                tint = if (selected) DmTabActive else DmMuted,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .size(20.dp)
                    .clickable(onClick = onToggleSelect),
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RectangleShape)
                .background(Color.White.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = categoryIcon(item),
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.fileName,
                    color = DmText,
                    fontSize = 13.sp,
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
                        tint = DmAccent,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text("(Resume: ", color = DmMuted, fontSize = 11.sp)
                Text(
                    text = if (canResume) "Yes" else "No",
                    color = if (canResume) DmResumeYes else DmError,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(")", color = DmMuted, fontSize = 11.sp)
            }
            if (!finished && item.status != DownloadStatus.FAILED && item.status != DownloadStatus.CANCELLED) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RectangleShape),
                    color = DmProgress,
                    trackColor = DmProgressTrack,
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$progress% | $sizeLabel",
                    color = DmMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = rightMeta(item),
                    color = when (item.status) {
                        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> DmError
                        else -> DmMuted
                    },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        when (item.status) {
            DownloadStatus.RUNNING -> {
                IconButton(onClick = onPause, modifier = Modifier.size(40.dp)) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .border(1.2.dp, DmMuted, RectangleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Pause, "Pause", tint = DmText, modifier = Modifier.size(18.dp))
                    }
                }
            }
            DownloadStatus.PAUSED, DownloadStatus.QUEUED -> {
                IconButton(
                    onClick = if (item.status == DownloadStatus.QUEUED) onStart else onResume,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .border(1.2.dp, DmMuted, RectangleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.PlayArrow, "Resume", tint = DmText, modifier = Modifier.size(18.dp))
                    }
                }
            }
            else -> {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.MoreVert, "More", tint = DmMuted)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = Modifier.background(SurfaceCard),
                    ) {
                        if (finished) {
                            DropdownMenuItem(
                                text = { Text("Open", color = DmText) },
                                onClick = { menuOpen = false; onOpen() },
                            )
                            DropdownMenuItem(
                                text = { Text("Share", color = DmText) },
                                onClick = { menuOpen = false; onShare() },
                            )
                            DropdownMenuItem(
                                text = { Text("Open folder", color = DmText) },
                                onClick = { menuOpen = false; onOpenFolder() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Redownload", color = DmText) },
                            onClick = { menuOpen = false; onRedownload() },
                        )
                        DropdownMenuItem(
                            text = { Text("Remove", color = DmText) },
                            onClick = { menuOpen = false; onRemove() },
                        )
                        DropdownMenuItem(
                            text = { Text("Copy download link", color = DmText) },
                            onClick = { menuOpen = false; onCopyLink() },
                        )
                        DropdownMenuItem(
                            text = { Text("Copy/Move/Rename file(s)", color = DmText) },
                            onClick = { menuOpen = false; onRename() },
                        )
                        DropdownMenuItem(
                            text = { Text("Properties", color = DmText) },
                            onClick = { menuOpen = false; onProperties() },
                        )
                    }
                }
            }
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
                .clip(RectangleShape)
                .background(SurfaceCard)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Properties!",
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
                PropRow("Wifi only", if (wifiOnly) "Yes" else "No")
                PropRow("Resume", "Yes")
                PropRow(
                    "Size",
                    if (item.totalBytes > 0L) {
                        "${formatBytesCompact(item.totalBytes)} (${item.totalBytes} bytes)"
                    } else {
                        "—"
                    },
                )
                PropRow(
                    "Finished",
                    if (item.bytesDownloaded > 0L) {
                        "${formatBytesCompact(item.bytesDownloaded)} (${item.bytesDownloaded} bytes)"
                    } else {
                        "—"
                    },
                )
                PropRow("Average speed", formatSpeedDetailed(avgSpeed))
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
                PropRow("Category", item.category.name)
                PropRow("MIME", item.mimeType ?: "—")
                item.checksumSha256?.let { PropRow("SHA-256", it) }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onShare) {
                    Text("SHARE", color = DmAccent, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDismiss) {
                    Text("CLOSE", color = DmAccent, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onOpen) {
                    Text("OPEN", color = DmAccent, fontWeight = FontWeight.Bold)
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

private fun rightMeta(item: DownloadItem): String {
    val elapsed = formatDuration(max(0L, System.currentTimeMillis() - item.createdAt))
    return when (item.status) {
        DownloadStatus.RUNNING -> {
            val speed = formatSpeedCompact(item.speedBytesPerSec)
            val eta = etaLabel(item)
            val active = formatDuration(max(0L, System.currentTimeMillis() - item.createdAt))
            if (eta != null) "$speed $active/$eta" else "$speed $active"
        }
        DownloadStatus.PAUSED -> "Paused ${formatDuration(max(0L, item.updatedAt - item.createdAt))}"
        DownloadStatus.QUEUED ->
            if (item.scheduledAtMs > System.currentTimeMillis()) "Scheduled" else "Waiting…"
        DownloadStatus.COMPLETED ->
            "Completed ${formatDuration(max(0L, item.updatedAt - item.createdAt))}"
        DownloadStatus.FAILED -> item.errorMessage?.take(28) ?: "Failed"
        DownloadStatus.CANCELLED -> "Cancelled"
    }
}

private fun etaLabel(item: DownloadItem): String? {
    if (item.totalBytes <= 0L || item.speedBytesPerSec <= 0L) return null
    val left = item.totalBytes - item.bytesDownloaded
    if (left <= 0L) return null
    val ms = (left * 1000L) / item.speedBytesPerSec
    return formatDuration(ms)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.0fKB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.2fMB", mb)
    return String.format("%.2fGB", mb / 1024.0)
}

private fun formatSpeedCompact(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0B/s"
    return "${formatBytesCompact(bytesPerSec)}/s"
}

private fun formatSpeedDetailed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "—"
    val kb = bytesPerSec / 1024.0
    return if (kb < 1024.0) {
        String.format("%.2fKB/s", kb)
    } else {
        String.format("%.2fMB/s", kb / 1024.0)
    }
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

private fun openContainingFolder(context: Context, item: DownloadItem) {
    if (!openDownload(context, item)) {
        Toast.makeText(context, "Open the Downloads/VGallery folder in Files", Toast.LENGTH_LONG).show()
    }
}
