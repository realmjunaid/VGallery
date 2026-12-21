package com.vgallery.app.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.vgallery.app.ui.theme.SoftShape
import com.vgallery.app.ui.theme.SurfaceCard
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400

/** What a long-press on a link or image offers, as a sheet with a preview of the target. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkMenuSheet(
    menu: LinkContextMenu,
    onDismiss: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    val host = BrowserViewModel.hostOf(menu.url).ifBlank { menu.url.substringBefore(':') }
    fun copy(value: String, done: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("link", value))
        Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard,
        shape = SoftShape,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(64.dp).clip(SoftShape).background(SurfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    // The picture itself for an image, the site's logo for a link.
                    AsyncImage(
                        model = if (menu.isImage) menu.url else BrowserViewModel.faviconUrl(menu.url),
                        contentDescription = null,
                        contentScale = if (menu.isImage) ContentScale.Crop else ContentScale.Fit,
                        modifier = if (menu.isImage) Modifier.fillMaxSize() else Modifier.size(30.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = menu.linkText?.takeIf { it.isNotBlank() } ?: host,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = menu.url,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp),
                color = SurfaceElevated,
            )
            Action(Icons.Outlined.OpenInNew, "Open in new tab", onOpenInNewTab)
            Action(Icons.Outlined.ContentCopy, if (menu.isImage) "Copy image address" else "Copy link") {
                copy(menu.url, "Link copied")
            }
            val text = menu.linkText
            if (!menu.isImage && !text.isNullOrBlank()) {
                Action(Icons.Outlined.TextFields, "Copy link text") { copy(text, "Link text copied") }
            }
            Action(Icons.Outlined.Download, if (menu.isImage) "Download image" else "Download link", onDownload)
            Action(Icons.Outlined.Share, if (menu.isImage) "Share image address" else "Share link") {
                context.startActivitySafely(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, menu.url)
                    },
                )
                onDismiss()
            }
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Violet400, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(18.dp))
        Text(label, color = TextPrimary, fontSize = 15.sp)
    }
}
