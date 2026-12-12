package com.vgallery.app.ui.downloads

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet500
import kotlin.math.roundToInt

private val ActiveStatuses = setOf(
    DownloadStatus.QUEUED,
    DownloadStatus.RUNNING,
    DownloadStatus.PAUSED,
    DownloadStatus.FAILED,
    DownloadStatus.CANCELLED,
)

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    val active = remember(items) { items.filter { it.status in ActiveStatuses } }
    val completed = remember(items) { items.filter { it.status == DownloadStatus.COMPLETED } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Downloads",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
            )
            if (completed.isNotEmpty()) {
                TextButton(onClick = { viewModel.clearCompleted() }) {
                    Text("Clear completed", color = Violet500, fontSize = 14.sp)
                }
            }
        }

        if (items.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        tint = TextDisabled,
                        modifier = Modifier.size(64.dp),
                    )
                    Text(
                        text = "No downloads yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(
                        text = "Files you save from the browser will show up here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (active.isNotEmpty()) {
                    item(key = "section_active") {
                        SectionHeader(title = "Active")
                    }
                    items(active, key = { it.id }) { item ->
                        DownloadRow(
                            item = item,
                            onPause = { viewModel.pause(item.id) },
                            onResume = { viewModel.resume(item.id) },
                            onCancel = { viewModel.cancel(item.id) },
                            onRetry = { viewModel.retry(item.id) },
                            onOpen = {
                                openDownload(context, item)
                            },
                            onDelete = { confirmDeleteId = item.id },
                        )
                    }
                }
                if (completed.isNotEmpty()) {
                    item(key = "section_completed") {
                        SectionHeader(
                            title = "Completed",
                            modifier = Modifier.padding(top = if (active.isNotEmpty()) 8.dp else 0.dp),
                        )
                    }
                    items(completed, key = { it.id }) { item ->
                        DownloadRow(
                            item = item,
                            onPause = { },
                            onResume = { },
                            onCancel = { viewModel.cancel(item.id) },
                            onRetry = { },
                            onOpen = { openDownload(context, item) },
                            onDelete = { confirmDeleteId = item.id },
                        )
                    }
                }
            }
        }
    }

    confirmDeleteId?.let { id ->
        val item = items.find { it.id == id }
        AlertDialog(
            onDismissRequest = { confirmDeleteId = null },
            title = { Text("Delete download?") },
            text = {
                Text(
                    item?.fileName?.let { "\"$it\" will be removed from the list." }
                        ?: "This download will be removed from the list.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(id)
                        confirmDeleteId = null
                    },
                ) {
                    Text("Delete", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteId = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        color = TextSecondary,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        modifier = modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun DownloadRow(
    item: DownloadItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val showProgress = item.status in setOf(
        DownloadStatus.QUEUED,
        DownloadStatus.RUNNING,
        DownloadStatus.PAUSED,
    )
    val progress = when {
        item.totalBytes > 0L -> (item.bytesDownloaded.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
        else -> null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Text(
                text = item.fileName,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusLabel(item),
                    color = statusColor(item),
                    fontSize = 12.sp,
                )
                if (item.status == DownloadStatus.RUNNING && item.speedBytesPerSec > 0L) {
                    Text(
                        text = formatSpeed(item.speedBytesPerSec),
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }

            if (showProgress) {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = Violet500,
                        trackColor = TextDisabled.copy(alpha = 0.35f),
                    )
                    Text(
                        text = "${(progress * 100f).roundToInt()}% • ${formatBytes(item.bytesDownloaded)} / ${formatBytes(item.totalBytes)}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = Violet500,
                        trackColor = TextDisabled.copy(alpha = 0.35f),
                    )
                    Text(
                        text = if (item.bytesDownloaded > 0L) {
                            "${formatBytes(item.bytesDownloaded)} downloaded"
                        } else {
                            "Preparing download\u2026"
                        },
                        color = TextMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            item.errorMessage?.takeIf { item.status == DownloadStatus.FAILED }?.let { err ->
                Text(
                    text = err,
                    color = ErrorRed,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (item.status) {
                    DownloadStatus.RUNNING -> {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Filled.Pause, contentDescription = "Pause", tint = TextPrimary)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = TextMuted)
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Resume", tint = Violet500)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = TextMuted)
                        }
                    }
                    DownloadStatus.QUEUED -> {
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = TextMuted)
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        IconButton(onClick = onRetry) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Retry", tint = Violet500)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = TextMuted)
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        IconButton(onClick = onOpen) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = "Open", tint = Violet500)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = TextMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun statusColor(item: DownloadItem) = when (item.status) {
    DownloadStatus.RUNNING -> Violet500
    DownloadStatus.PAUSED -> TextSecondary
    DownloadStatus.FAILED -> ErrorRed
    DownloadStatus.COMPLETED -> TextSecondary
    DownloadStatus.CANCELLED -> TextMuted
    DownloadStatus.QUEUED -> TextMuted
}

private fun statusLabel(item: DownloadItem): String = when (item.status) {
    DownloadStatus.QUEUED -> "Queued"
    DownloadStatus.RUNNING -> "Downloading"
    DownloadStatus.PAUSED -> "Paused"
    DownloadStatus.COMPLETED -> "Completed"
    DownloadStatus.FAILED -> "Failed"
    DownloadStatus.CANCELLED -> "Cancelled"
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "—"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.roundToInt()} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.1f GB", gb)
}

private fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

private fun openDownload(context: android.content.Context, item: DownloadItem) {
    val uriString = item.localUri
    if (uriString.isNullOrBlank()) {
        Toast.makeText(context, "File not available yet", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = Uri.parse(uriString)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, item.mimeType ?: "*/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val pm = context.packageManager
    val handler = intent.resolveActivity(pm)
    if (handler == null) {
        Toast.makeText(context, "No app found to open this file", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Could not open file", Toast.LENGTH_SHORT).show()
    }
}