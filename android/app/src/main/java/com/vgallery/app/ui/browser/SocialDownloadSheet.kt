package com.vgallery.app.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.outlined.Download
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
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
    pageTitle: String,
    fromPage: suspend (String) -> SocialVideo?,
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
    // What the open page already knows, shown until the full reading replaces it.
    val page by produceState<SocialVideo?>(initialValue = null, url) { value = fromPage(url) }
    ModalBottomSheet(onDismissRequest = onDismiss, shape = SoftShape) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            val video = if (result == null) page else result?.getOrNull()
            Text(
                text = "Download video",
                color = TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            when {
                video != null -> {
                    VideoHeader(video)
                    OptionGroups(video) { onPick(video, it) }
                }
                result == null -> {
                    // Nothing to wait for: these work before the video has been read.
                    Row(
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Violet400, strokeWidth = 2.dp)
                        Text("Getting sizes… you can pick now.", color = TextSecondary, fontSize = 13.sp)
                    }
                    val quick = SocialVideo(pageTitle.ifBlank { "video" }, QUICK_OPTIONS)
                    OptionGroups(quick) { onPick(quick, it) }
                }
                else -> Text(
                    text = socialErrorText(result?.exceptionOrNull()?.message),
                    color = TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(20.dp),
                )
            }
        }
    }
}

@Composable
private fun OptionGroups(video: SocialVideo, onPick: (SocialOption) -> Unit) {
    val (audio, pictures) = video.options.partition { it.isAudio }
    GroupLabel("Video")
    pictures.forEach { OptionCard(it) { onPick(it) } }
    GroupLabel("Audio")
    audio.forEach { OptionCard(it) { onPick(it) } }
}

/** Shown while the video is read. A size the video lacks falls to the next lower one. */
private val QUICK_OPTIONS = listOf("v:best", "v:1080", "v:720", "v:480", "v:360").map {
    SocialOption(if (it == "v:best") "Best quality" else it.drop(2) + "p", it, false, 0L)
} + listOf(SocialOption("M4A", "a:m4a", true, 0L), SocialOption("MP3", "a:mp3", true, 0L))

@Composable
private fun VideoHeader(video: SocialVideo) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        video.thumbnail?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(120.dp).aspectRatio(16f / 9f).clip(SoftShape),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                video.title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val clock = video.duration.takeIf { it > 0 }?.let { "%d:%02d".format(it / 60, it % 60) }
            val meta = listOfNotNull(video.uploader?.takeIf { it.isNotBlank() }, clock).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text,
        color = TextMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp),
    )
}

@Composable
private fun OptionCard(option: SocialOption, onClick: () -> Unit) {
    val choice = option.format.substringAfter(':')
    val height = choice.toIntOrNull() ?: 0
    val badge = when {
        option.isAudio -> null
        height >= 2160 -> "4K"
        height >= 720 || choice == "best" -> "HD"
        else -> "SD"
    }
    val title = when {
        option.isAudio -> choice.uppercase()
        height > 0 -> "${height}p"
        else -> option.label
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(SoftShape)
            .background(TextPrimary.copy(alpha = 0.05f))
            .border(1.dp, TextPrimary.copy(alpha = 0.12f), SoftShape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(SoftShape)
                .background(Brush.linearGradient(if (option.isAudio) AUDIO_BADGE else VIDEO_BADGE)),
            contentAlignment = Alignment.Center,
        ) {
            if (badge == null) {
                Icon(Icons.Outlined.Audiotrack, null, tint = Color.White, modifier = Modifier.size(20.dp))
            } else {
                Text(badge, color = Color(0xFF04130C), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(if (option.isAudio) "Audio only" else "MP4 video", color = TextMuted, fontSize = 11.sp)
        }
        if (option.sizeBytes > 0) {
            Text("~${formatDownloadSize(option.sizeBytes)}", color = TextSecondary, fontSize = 12.sp)
        }
        Icon(Icons.Outlined.Download, null, tint = TextMuted, modifier = Modifier.size(18.dp))
    }
}

private val VIDEO_BADGE = listOf(Color(0xFF34D399), Color(0xFF0EA968))
private val AUDIO_BADGE = listOf(Color(0xFFA78BFA), Color(0xFF7C5CF0))
