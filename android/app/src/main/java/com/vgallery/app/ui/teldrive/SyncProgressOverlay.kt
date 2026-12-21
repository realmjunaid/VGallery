package com.vgallery.app.ui.teldrive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgallery.app.data.telegram.TeleDriveProgress
import com.vgallery.app.ui.theme.SoftShape
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.Violet500

/**
 * A very small floating pill with the current TeleDrive transfer (phase, file, x/y, a thin
 * line). Floats over any tab; fades out when nothing is transferring.
 */
@Composable
fun SyncProgressOverlay(progress: TeleDriveProgress?, modifier: Modifier = Modifier) {
    // Keep the last value while fading out, so the pill does not collapse to empty text.
    var last by remember { mutableStateOf<TeleDriveProgress?>(null) }
    if (progress != null) last = progress
    AnimatedVisibility(
        visible = progress != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val p = last ?: return@AnimatedVisibility
        val fraction = if (p.total > 0) (p.done.toFloat() / p.total).coerceIn(0f, 1f) else 0f
        val animated by animateFloatAsState(fraction, label = "syncOverlayFraction")
        Column(
            modifier = Modifier
                .widthIn(max = 260.dp)
                .clip(SoftShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, SoftShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row {
                Text(
                    text = "${p.phase} ${p.name}",
                    color = TextPrimary,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (p.total > 0) {
                    Text(
                        text = "  ${(p.done + 1).coerceAtMost(p.total)}/${p.total}",
                        color = TextMuted,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { animated },
                color = Violet500,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }
    }
}
