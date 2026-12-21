package com.vgallery.app.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgallery.app.data.download.SocialOption
import com.vgallery.app.data.download.SocialVideo
import com.vgallery.app.data.download.socialErrorText
import com.vgallery.app.ui.theme.SoftShape
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400
import kotlinx.coroutines.CancellationException

/** Resolution and audio choices for the video on a social page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SocialDownloadSheet(
    url: String,
    load: suspend (String) -> SocialVideo,
    onPick: (SocialVideo, SocialOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val result by produceState<Result<SocialVideo>?>(initialValue = null, url) {
        value = try {
            Result.success(load(url))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = SoftShape) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            val video = result?.getOrNull()
            Text(
                text = video?.title ?: "Download",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            when {
                result == null -> Row(
                    Modifier.padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Violet400, strokeWidth = 2.dp)
                    Text("Reading the video… the first time takes longer.", color = TextSecondary, fontSize = 13.sp)
                }
                video == null -> Text(
                    text = socialErrorText(result?.exceptionOrNull()?.message),
                    color = TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(20.dp),
                )
                else -> video.options.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(video, option) }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            if (option.isAudio) Icons.Outlined.Audiotrack else Icons.Outlined.Videocam,
                            contentDescription = null,
                            tint = Violet400,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(option.label, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (option.sizeBytes > 0) {
                            Text("~${formatDownloadSize(option.sizeBytes)}", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
