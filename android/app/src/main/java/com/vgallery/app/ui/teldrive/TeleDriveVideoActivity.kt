package com.vgallery.app.ui.teldrive

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.vgallery.app.data.telegram.TeleDriveDataSource
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.ui.theme.IconButton
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Plays a TeleDrive video while it is still in Telegram: ExoPlayer reads through
 * [TeleDriveDataSource], so playback starts and seeks jump to the right bytes instead of
 * waiting for a whole-file download. Square corners and the black VGallery background.
 */
@AndroidEntryPoint
class TeleDriveVideoActivity : ComponentActivity() {

    @Inject
    lateinit var repository: TeleDriveRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entryId = intent?.getStringExtra(EXTRA_ENTRY_ID)
        if (entryId.isNullOrBlank()) {
            finish()
            return
        }
        // Refuse early (with a message) when the index no longer knows the entry, instead of
        // crashing the player deep inside its loader thread.
        if (runCatching { repository.requireEntry(entryId) }.isFailure) {
            Toast.makeText(this, "That video is no longer in TeleDrive", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val mime = intent?.getStringExtra(EXTRA_MIME).orEmpty()
        val appContext = applicationContext
        enableEdgeToEdge()
        setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                StreamedVideo(
                    repository = repository,
                    mediaUri = TeleDriveDataSource.uri(entryId),
                    mime = mime,
                    onError = {
                        Toast.makeText(appContext, "Could not play this video", Toast.LENGTH_SHORT).show()
                        finish()
                    },
                )
                CloseButton(onClick = ::finish)
            }
        }
    }

    companion object {
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_MIME = "mime"
    }
}

@Composable
private fun BoxScope.CloseButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp),
    ) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Color.White)
    }
}

/** A real mime ("video/mp4"), not a wildcard or empty one: ExoPlayer sniffs those. */
private fun String.isConcreteMimeType(): Boolean =
    isNotBlank() && contains('/') && !endsWith("*")

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun StreamedVideo(
    repository: TeleDriveRepository,
    mediaUri: android.net.Uri,
    mime: String,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    // The listener outlives recompositions: always call the latest onError.
    val currentOnError = rememberUpdatedState(onError)
    val player = remember(mediaUri, mime) {
        runCatching {
            val factory = DefaultMediaSourceFactory(
                DataSource.Factory { TeleDriveDataSource(repository) }
            )
            ExoPlayer.Builder(context, factory).build().apply {
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(mediaUri)
                        .apply { if (mime.isConcreteMimeType()) setMimeType(mime) }
                        .build()
                )
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) = currentOnError.value()
                })
                playWhenReady = true
                prepare()
            }
        }.getOrNull()
    }
    if (player == null) {
        // A synchronous player failure is an error state, never a composition crash.
        LaunchedEffect(Unit) { onError() }
        return
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
    )
}
