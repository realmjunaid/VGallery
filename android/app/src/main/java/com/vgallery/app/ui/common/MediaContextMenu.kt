package com.vgallery.app.ui.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.Violet400

/**
 * One row of a [ContextMenuSheet]: a label, an icon, and optionally why it is unavailable
 * ([subtitle]) or that it destroys something ([destructive]).
 */
data class ContextMenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val subtitle: String? = null,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The app's long-press / right-click menu, shared by media tiles, folder cards and tag cards.
 *
 * A bottom sheet rather than a floating [androidx.compose.material3.DropdownMenu] because this is a
 * touch app: the sheet keeps every row a full-width target and never runs off the edge of the
 * screen. Square corners and the dark surface come from the theme, like every other card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextMenuSheet(
    title: String,
    items: List<ContextMenuItem>,
    onDismissRequest: () -> Unit,
    subtitle: String? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        containerColor = SurfaceVariant,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
            items.forEach { item ->
                ContextMenuRow(
                    item = item,
                    onClick = {
                        if (!item.enabled) return@ContextMenuRow
                        // Close this menu first: the action usually opens another sheet or
                        // dialog, and two of them must never be on screen together.
                        onDismissRequest()
                        item.onClick()
                    }
                )
            }
        }
    }
}

@Composable
private fun ContextMenuRow(item: ContextMenuItem, onClick: () -> Unit) {
    val tint = when {
        !item.enabled -> TextDisabled
        item.destructive -> ErrorRed
        else -> Violet400
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.label,
                color = when {
                    !item.enabled -> TextDisabled
                    item.destructive -> ErrorRed
                    else -> TextPrimary
                },
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!item.subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = item.subtitle,
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The details sheet for things that are not a single media row: folders and tags. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesSheet(
    title: String,
    rows: List<Pair<String, String>>,
    onDismissRequest: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        containerColor = SurfaceVariant,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = label, color = TextMuted, fontSize = 13.sp)
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = value,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * System share sheet for any list of URIs (MediaStore rows and SAF documents alike).
 * A bare device can have no share sheet at all, so the failure is toasted, never thrown.
 */
fun shareUris(
    context: Context,
    uris: List<Uri>,
    mimeTypes: List<String> = emptyList(),
    chooserTitle: String? = null,
) {
    if (uris.isEmpty()) return
    // One MIME for the whole batch, or a wildcard when the items differ.
    val types = mimeTypes.map { it.ifBlank { "*/*" } }.toSet()
    val mime = types.singleOrNull() ?: "*/*"
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uris.single())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val title = chooserTitle ?: if (uris.size == 1) "Share via" else "Share ${uris.size} items via"
    runCatching { context.startActivity(Intent.createChooser(send, title)) }
        .onFailure { Toast.makeText(context, "No app can share this", Toast.LENGTH_SHORT).show() }
}
