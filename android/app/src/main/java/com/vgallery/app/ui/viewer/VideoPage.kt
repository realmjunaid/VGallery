package com.vgallery.app.ui.viewer

import androidx.compose.material.icons.outlined.*
import com.vgallery.app.ui.theme.IconButton
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.vgallery.app.data.model.MediaItem
import com.vgallery.app.data.preferences.AspectRatioMode
import com.vgallery.app.player.PageState
import com.vgallery.app.ui.theme.*
import com.vgallery.app.util.thumbnail.videoThumbnailRequest
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Test tags and semantics for [VideoPage] (read by `VideoPageTest`). */
object VideoPageTags {
    const val ROOT = "video_page"
    const val PREVIEW = "video_page_preview"
    const val FAILURE = "video_page_failure"
    const val RETRY = "video_page_retry"

    /** True when the page fills the screen (crop/zoom), false when it fits (letterboxed). */
    val Fill = SemanticsPropertyKey<Boolean>("VideoFill")
}

private var SemanticsPropertyReceiver.videoFill by VideoPageTags.Fill

@OptIn(UnstableApi::class)
@Composable
fun VideoPage(
    mediaItem: MediaItem,
    pageState: PageState?,
    onRetry: () -> Unit,
    isCurrentPage: Boolean,
    isPlaying: Boolean,
    isMuted: Boolean,
    showControls: Boolean,
    showFileName: Boolean,
    aspectRatioMode: AspectRatioMode = AspectRatioMode.SMART,
    onTap: () -> Unit,
    onDoubleTapLeft: () -> Unit,
    onDoubleTapRight: () -> Unit,
    onMuteToggle: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSliderDragStart: () -> Unit,
    onSliderDragEnd: (Long) -> Unit,
    onControlsTimeout: () -> Unit,
    /** Side-swipe / double-tap skip length shown in the ± indicator. */
    seekSkipSeconds: Int = 10,
    /**
     * Coil model for the instant preview and blurred backdrop when the item's URI cannot
     * resolve through the local thumbnail pipeline (TeleDrive passes its own thumbnail).
     * Null keeps the local thumbnail request, exactly as before.
     */
    previewModel: Any? = null,
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp

    // rememberUpdatedState ensures the gesture detector always calls the
    // LATEST version of these callbacks, even though pointerInput(Unit)
    // only creates the detector once.
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTapLeft by rememberUpdatedState(onDoubleTapLeft)
    val currentOnDoubleTapRight by rememberUpdatedState(onDoubleTapRight)

    val showSeekLeft = remember { mutableStateOf(false) }
    val showSeekRight = remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    val currentTime = remember { mutableLongStateOf(0L) }
    val totalTime = remember { mutableLongStateOf(0L) }

    // Smart Aspect Ratio & Manual Quick-Toggle State
    var manualZoomOverride by remember(mediaItem.uri) { mutableStateOf<Boolean?>(null) }
    // Orientation of the cached preview, used until this page's own player reports a video size.
    var previewLandscape by remember(mediaItem.uri) { mutableStateOf<Boolean?>(null) }
    val player = pageState?.player
    val failure = pageState?.failure
    val isFirstFrameRendered = pageState?.firstFrameRendered == true
    // This page's own video size, then the preview's intrinsic size, then unknown (fill).
    val isLandscape = pageState?.videoSize
        ?.takeIf { it.width > 0 && it.height > 0 }
        ?.let { it.width > it.height }
        ?: previewLandscape
        ?: false

    // Instant preview and blurred backdrop: the grid's cached thumbnail (memory or disk), never a decode.
    val context = androidx.compose.ui.platform.LocalContext.current
    val localPreviewRequest = remember(mediaItem.uri, mediaItem.size, mediaItem.dateModified) {
        videoThumbnailRequest(context, mediaItem, cacheOnly = true, crossfade = false)
    }
    // A remote item (TeleDrive) has no local thumbnail: its own preview model replaces the request.
    val previewRequest: Any? = previewModel ?: localPreviewRequest

    // Determine final zoom state:
    // SMART: vertical -> zoom/fill, horizontal/landscape -> fit
    val shouldZoom = manualZoomOverride ?: when (aspectRatioMode) {
        AspectRatioMode.SMART -> !isLandscape
        AspectRatioMode.FILL -> true
        AspectRatioMode.FIT -> false
    }

    // Auto-hide controls timer
    // Only ticks when controls are visible AND video is playing (State B)
    LaunchedEffect(showControls, isPlaying, isDraggingSlider) {
        if (showControls && isPlaying && !isDraggingSlider) {
            delay(3000)
            onControlsTimeout()
        }
    }

    // Update progress bar from this page's player position
    LaunchedEffect(isCurrentPage, isDraggingSlider, player) {
        if (isCurrentPage && !isDraggingSlider && player != null) {
            while (true) {
                val p = player
                currentTime.longValue = p.currentPosition
                totalTime.longValue = p.duration.coerceAtLeast(0)
                if (totalTime.longValue > 0) {
                    progress = (currentTime.longValue.toFloat() / totalTime.longValue.toFloat()).coerceIn(0f, 1f)
                }
                delay(100)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag(VideoPageTags.ROOT)
            .semantics { videoFill = shouldZoom }
            .pointerInput(Unit) {
                // A single tap toggles the controls; double-tap does nothing (seeking is swipe only).
                detectTapGestures(onTap = { currentOnTap() })
            }
            // Horizontal swipe seeks: left -> back, right -> forward, one skip step per ~64dp.
            // Watched in the Initial pass so the vertical pager cannot swallow the drag; the
            // events are only consumed once the gesture is clearly horizontal.
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val stepPx = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var dx = 0f
                    var dy = 0f
                    var horizontal = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val delta = change.positionChange()
                        dx += delta.x
                        dy += delta.y
                        if (!horizontal) {
                            if (kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) break
                            if (kotlin.math.abs(dx) > slop * 2 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                                horizontal = true
                            }
                        }
                        if (horizontal) change.consume()
                    }
                    if (horizontal) {
                        val steps = (kotlin.math.abs(dx) / stepPx).toInt().coerceIn(1, 6)
                        repeat(steps) {
                            if (dx < 0) currentOnDoubleTapLeft() else currentOnDoubleTapRight()
                        }
                        if (dx < 0) showSeekLeft.value = true else showSeekRight.value = true
                    }
                }
            }
    ) {
        // 1. Frosted Blurred Backdrop for Landscape/Fitted Videos
        if (!shouldZoom) {
            coil3.compose.AsyncImage(
                model = previewRequest,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(24.dp)
            )
            // Dark scrim over the blur so the centered video stands out
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
            )
        }

        // 2. Hardware-Accelerated Video Player: every composed video page has its own view,
        // bound to its pooled player, so a prepared neighbor already shows its first frame.
        run {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        useController = false
                        resizeMode = if (shouldZoom) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setKeepContentOnPlayerReset(true)
                    }
                },
                update = { playerView ->
                    val targetResizeMode = if (shouldZoom) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    if (playerView.resizeMode != targetResizeMode) {
                        playerView.resizeMode = targetResizeMode
                    }
                    if (playerView.player != player) {
                        playerView.player = player
                    }
                },
                onRelease = { playerView ->
                    playerView.player = null
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // 3. Instant Preview Thumbnail (Zero Black Screen: Stays visible until ExoPlayer renders first frame)
        AnimatedVisibility(
            visible = !isFirstFrameRendered,
            enter = fadeIn(tween(0)),
            exit = fadeOut(Motion.standard())
        ) {
            coil3.compose.AsyncImage(
                model = previewRequest,
                contentDescription = mediaItem.name,
                contentScale = if (shouldZoom) androidx.compose.ui.layout.ContentScale.Crop else androidx.compose.ui.layout.ContentScale.Fit,
                onSuccess = { state ->
                    val size = state.painter.intrinsicSize
                    if (size.width > 0f && size.height > 0f) previewLandscape = size.width > size.height
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(VideoPageTags.PREVIEW)
            )
        }

        // Failure overlay: message + Retry. Swipes pass through to the pager.
        if (failure != null) {
            PlaybackFailureOverlay(
                message = failure.message,
                onRetry = onRetry,
                modifier = Modifier
                    .align(Alignment.Center)
                    .testTag(VideoPageTags.FAILURE),
                retryModifier = Modifier.testTag(VideoPageTags.RETRY)
            )
        }

        // Center play icon — visible when video is paused (State C)
        AnimatedVisibility(
            visible = !isPlaying && failure == null,
            enter = scaleIn(initialScale = 0.5f, animationSpec = Motion.enter()) + fadeIn(Motion.enter()),
            exit = fadeOut(Motion.exit()),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(SoftShape)
                    .background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(40.dp)
                )
            }
        }

        // Double-tap seek left indicator
        LaunchedEffect(showSeekLeft.value) {
            if (showSeekLeft.value) {
                delay(500)
                showSeekLeft.value = false
            }
        }
        AnimatedVisibility(
            visible = showSeekLeft.value,
            enter = fadeIn(Motion.standard(Motion.Fast)),
            exit = fadeOut(Motion.exit()),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 40.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Outlined.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
                Text("${seekSkipSeconds}s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Double-tap / swipe seek right indicator
        LaunchedEffect(showSeekRight.value) {
            if (showSeekRight.value) {
                delay(500)
                showSeekRight.value = false
            }
        }
        AnimatedVisibility(
            visible = showSeekRight.value,
            enter = fadeIn(Motion.standard(Motion.Fast)),
            exit = fadeOut(Motion.exit()),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 40.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Outlined.FastForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
                Text("${seekSkipSeconds}s", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Bottom overlay gradient
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(Motion.standard()),
            exit = fadeOut(Motion.standard()),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                        )
                    )
            )
        }

        // Bottom controls (slider, time, filename)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(Motion.standard()),
            exit = fadeOut(Motion.standard()),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                // File name
                if (showFileName) {
                    Text(
                        text = mediaItem.name,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                // Time display
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatTime(currentTime.longValue),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp
                    )
                    Text(
                        text = formatTime(totalTime.longValue),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp
                    )
                }

                // Progress Slider
                Slider(
                    value = progress,
                    onValueChange = { newValue ->
                        if (!isDraggingSlider) {
                            isDraggingSlider = true
                            onSliderDragStart()
                        }
                        progress = newValue
                    },
                    onValueChangeFinished = {
                        isDraggingSlider = false
                        if (totalTime.longValue > 0) {
                            val seekTime = (progress * totalTime.longValue).toLong()
                            onSliderDragEnd(seekTime)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .height(24.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Violet400,
                        activeTrackColor = Violet500,
                        inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                    )
                )
            }
        }

        // Aspect Ratio Quick-Toggle Button (Fit / Fill)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(Motion.standard()),
            exit = fadeOut(Motion.standard()),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(bottom = 128.dp, end = 12.dp)
        ) {
            IconButton(
                onClick = { manualZoomOverride = !shouldZoom },
                modifier = Modifier
                    .size(40.dp)
                    .clip(SoftShape)
                    .background(Color.Black.copy(alpha = 0.4f))
            ) {
                // Fit ↔ fill: the glyph crossfades instead of snapping.
                Crossfade(
                    targetState = shouldZoom,
                    animationSpec = motionSpec(Motion.Fast),
                    label = "videoFitFillIcon",
                ) { zoom ->
                    Icon(
                        imageVector = if (zoom) Icons.Outlined.FitScreen else Icons.Outlined.Fullscreen,
                        contentDescription = if (zoom) "Fit to Screen" else "Fill Screen",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Mute button
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(Motion.standard()),
            exit = fadeOut(Motion.standard()),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(bottom = 80.dp, end = 12.dp)
        ) {
            IconButton(
                onClick = onMuteToggle,
                modifier = Modifier
                    .size(40.dp)
                    .clip(SoftShape)
                    .background(Color.Black.copy(alpha = 0.4f))
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                    contentDescription = if (isMuted) "Unmute" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun formatTime(millis: Long): String {
    if (millis <= 0) return "0:00"
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
