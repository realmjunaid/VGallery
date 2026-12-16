package com.vgallery.app.ui.trash

import androidx.compose.ui.graphics.RectangleShape
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import com.vgallery.app.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.vgallery.app.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.vgallery.app.ui.theme.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.vgallery.app.data.gallery.TrashedItem
import com.vgallery.app.ui.gallery.StaticGalleryImage
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.animateEntrance
import com.vgallery.app.ui.theme.motionAnimateItem

/** One trashed item rendered as a grid tile. */
@Composable
private fun TrashTile(
    item: TrashedItem,
    onClick: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RectangleShape)
            .background(SurfaceVariant)
            .clickable(onClick = onClick)
    ) {
        StaticGalleryImage(
            uri = Uri.parse(item.uri),
            isVideo = item.isVideo,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        if (item.isVideo) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = "Video",
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
            )
        }

        // Restore / Delete-forever overlay buttons.
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                onClick = onRestore,
                modifier = Modifier
                    .size(32.dp)
                    .clip(RectangleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "Restore",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onDeleteForever,
                modifier = Modifier
                    .size(32.dp)
                    .clip(RectangleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteForever,
                    contentDescription = "Delete forever",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(onBack: () -> Unit) {
    val viewModel: TrashViewModel = hiltViewModel()
    val trashed by viewModel.trashed.collectAsState()
    var previewIndex by remember { mutableIntStateOf(-1) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmSingleDelete by remember { mutableStateOf<TrashedItem?>(null) }

    // System consent launcher for delete-forever (Android 10+).
    val consentLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.answerConsent(result.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(Unit) {
        viewModel.consentRequests.collect { sender ->
            consentLauncher.launch(
                androidx.activity.result.IntentSenderRequest.Builder(sender).build()
            )
        }
    }
    // A request raised while no consent sheet was showing (or one the user backed out of):
    // the pending IntentSender survives as state, so it is shown again instead of lost.
    val pendingConsent by viewModel.pendingConsent.collectAsState()
    LaunchedEffect(pendingConsent) {
        val sender = pendingConsent ?: return@LaunchedEffect
        consentLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
    }
    // Leaving this screen with a delete still waiting on consent: answer it as declined so
    // the coroutine behind it finishes instead of hanging forever.
    DisposableEffect(Unit) {
        onDispose { viewModel.consentDismissed() }
    }

    BackHandler(enabled = previewIndex >= 0) { previewIndex = -1 }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Trash",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp
                        )
                        if (trashed.isNotEmpty()) {
                            Text(
                                text = "${trashed.size} items • auto-deletes after 30 days",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                },
                actions = {
                    if (trashed.isNotEmpty()) {
                        IconButton(onClick = { confirmEmpty = true }) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteForever,
                                contentDescription = "Empty trash",
                                tint = TextPrimary
                            )
                        }
                    }
                },
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Black)
        ) {
            if (trashed.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .animateEntrance(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            tint = TextDisabled,
                            modifier = Modifier.size(64.dp)
                        )
                        Text(
                            text = "Trash is empty",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            text = "Deleted photos and videos stay here for 30 days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp)
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(trashed, key = { _, item -> item.uri }) { index, item ->
                        TrashTile(
                            item = item,
                            onClick = { previewIndex = index },
                            onRestore = {
                                viewModel.restore(listOf(item.uri)) { _, _ -> }
                            },
                            onDeleteForever = { confirmSingleDelete = item },
                            modifier = motionAnimateItem(),
                        )
                    }
                }
            }

            // Full-screen preview.
            if (previewIndex in trashed.indices) {
                val item = trashed[previewIndex]
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .animateEntrance(durationMillis = Motion.Emphasized)
                        .background(Color.Black)
                        .clickable { previewIndex = -1 }
                ) {
                    StaticGalleryImage(
                        uri = Uri.parse(item.uri),
                        isVideo = item.isVideo,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (item.isVideo) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(72.dp)
                        )
                    }

                    // Bottom action bar.
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Button(
                            onClick = {
                                viewModel.restore(listOf(item.uri)) { _, _ -> }
                                previewIndex = -1
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Restore", modifier = Modifier.padding(start = 6.dp))
                        }
                        Button(
                            onClick = { confirmSingleDelete = item },
                            colors = ButtonDefaults.buttonColors(containerColor = ErrorRed.copy(alpha = 0.7f))
                        ) {
                            Icon(Icons.Outlined.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Delete forever", modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }

            // Empty-trash confirmation.
            if (confirmEmpty) {
                AlertDialog(
                    onDismissRequest = { confirmEmpty = false },
                    title = { Text("Empty trash?") },
                    text = { Text("All ${trashed.size} items will be permanently deleted. This cannot be undone.") },
                    confirmButton = {
                        Button(
                            onClick = {
                                confirmEmpty = false
                                viewModel.emptyTrash { _, _ -> }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                        ) { Text("Empty trash") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmEmpty = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            // Single delete-forever confirmation.
            confirmSingleDelete?.let { target ->
                AlertDialog(
                    onDismissRequest = { confirmSingleDelete = null },
                    title = { Text("Delete forever?") },
                    text = { Text("\"${target.name}\" will be permanently deleted. This cannot be undone.") },
                    confirmButton = {
                        Button(
                            onClick = {
                                confirmSingleDelete = null
                                viewModel.deleteForever(listOf(Uri.parse(target.uri))) { _, _ -> }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ErrorRed)
                        ) { Text("Delete forever") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmSingleDelete = null }) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }
    }
}
