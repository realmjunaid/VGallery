package com.vgallery.app.ui.teldrive

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgallery.app.data.gallery.DevicePhotoRow
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.ui.gallery.DevicePhotoViewer
import com.vgallery.app.ui.gallery.FeedSource
import com.vgallery.app.ui.theme.DarkViewerTheme
import com.vgallery.app.ui.theme.ViewerBackdrop
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How long opening may wait for thumbnails, which give every item its shape in advance. */
private const val SHAPE_WAIT_MS = 1_500L

/**
 * TeleDrive's full view: the very same continuous vertical feed the Local tab opens, fed with
 * TeleDrive's files. [entries] is the grid's list in its order.
 */
@Composable
fun TeleDriveFeed(
    viewModel: TeleDriveViewModel,
    entries: List<DriveEntry>,
    startId: String,
    title: String,
    onDismiss: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle(initialValue = null)
    var thumbs by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var shapes by remember { mutableStateOf<Map<String, Pair<Int, Int>>?>(null) }

    // An image whose height is unknown makes the feed jump as it lands, so the shapes are read
    // from the thumbnails (already cached by the grid for what was on screen) before it opens.
    LaunchedEffect(Unit) {
        val found = java.util.concurrent.ConcurrentHashMap<String, File>()
        withTimeoutOrNull(SHAPE_WAIT_MS) {
            coroutineScope {
                entries.forEach { entry ->
                    async { viewModel.thumbnail(entry)?.let { found[entry.id] = it } }
                }
            }
        }
        thumbs = found.toMap()
        shapes = withContext(Dispatchers.IO) {
            found.mapValues { (_, file) ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                bounds.outWidth to bounds.outHeight
            }
        }
    }

    BackHandler(onBack = onDismiss)

    DarkViewerTheme {
        Box(Modifier.fillMaxSize().background(ViewerBackdrop)) {
            val known = shapes
            if (known == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
                return@Box
            }
            // Rows follow the live list (a delete removes its page), with the shapes read once.
            val rows = remember(entries, known) {
                entries.map { entry ->
                    val (width, height) = known[entry.id]?.takeIf { it.first > 0 && it.second > 0 }
                        ?: (1 to 1)
                    DevicePhotoRow(
                        id = entry.id.hashCode().toLong(),
                        uri = Uri.parse(teldriveViewerUri(entry.id)),
                        name = entry.name,
                        bucketName = title,
                        dateModified = entry.modifiedAt,
                        size = entry.size,
                        mimeType = entry.mime,
                        width = width,
                        height = height,
                    )
                }
            }
            if (rows.isEmpty()) {
                LaunchedEffect(Unit) { onDismiss() }
                return@Box
            }
            fun entryIdOf(row: DevicePhotoRow): String = teldriveEntryId(row.uri.toString()).orEmpty()
            val source = remember(thumbs) {
                FeedSource(
                    newPlayer = viewModel::newPlayer,
                    poster = { row -> thumbs[entryIdOf(row)] },
                    animatedFile = { row -> viewModel.file(entryIdOf(row)) },
                    share = { row ->
                        scope.launch {
                            runCatching {
                                val file = viewModel.file(entryIdOf(row))
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.fileprovider", file,
                                )
                                val send = Intent(Intent.ACTION_SEND)
                                    .setType(row.mimeType.ifBlank { "*/*" })
                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                context.startActivity(Intent.createChooser(send, null))
                            }.onFailure {
                                Toast.makeText(context, "Could not share the file", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    delete = { row -> viewModel.deleteSelection(setOf(entryIdOf(row)), emptySet()) },
                    deleteWarning = "It is removed from the Telegram channel too. This cannot be undone.",
                )
            }
            val start = remember { entries.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
            DevicePhotoViewer(
                photos = rows,
                startIndex = start,
                title = title,
                autoplaySeconds = settings?.autoAdvanceDelaySeconds ?: com.vgallery.app.data.gallery.AUTOPLAY_DEFAULT_SECONDS,
                onDismiss = onDismiss,
                onChromeVisibleChange = onChromeVisibleChange,
                source = source,
            )
        }
    }
}
