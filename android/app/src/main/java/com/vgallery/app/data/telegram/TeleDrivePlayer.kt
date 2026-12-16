package com.vgallery.app.data.telegram

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * The player of the TeleDrive viewer: every item streams through [TeleDriveDataSource] (range
 * reads straight from Telegram), buffered for a network source instead of a local file - enough
 * ahead to survive a slow moment, small enough that a seek does not wait for megabytes.
 */
@OptIn(UnstableApi::class)
fun buildTeleDrivePlayer(context: Context, repository: TeleDriveRepository): ExoPlayer {
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            2_000, // minimum buffer
            20_000, // maximum buffer
            500, // buffer for playback
            1_000, // buffer for playback after a rebuffer
        )
        .setTargetBufferBytes(32 * 1024 * 1024)
        .build()
    val renderersFactory = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(TeleDriveMediaSourceFactory(repository))
        .setLoadControl(loadControl)
        .setRenderersFactory(renderersFactory)
        .build()
}

/**
 * A [MediaSource.Factory] over TeleDrive that stamps the entry's concrete mime type onto each
 * media item before [DefaultMediaSourceFactory] picks the source type: the player pool builds
 * its media items from the URI alone, and a `teldrive://` URI has no extension to sniff.
 */
@OptIn(UnstableApi::class)
class TeleDriveMediaSourceFactory(
    private val repository: TeleDriveRepository,
) : MediaSource.Factory {

    private val delegate: MediaSource.Factory =
        DefaultMediaSourceFactory(TeleDriveDataSource.Factory(repository))

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory =
        apply { delegate.setDrmSessionManagerProvider(provider) }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply { delegate.setLoadErrorHandlingPolicy(policy) }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val mime = mediaItem.localConfiguration?.uri?.host
            ?.let { entryId -> runCatching { repository.requireEntry(entryId) }.getOrNull() }
            ?.mime
            ?.takeIf { it.isConcreteMimeType() }
        val enriched = if (mime != null && mediaItem.localConfiguration?.mimeType == null) {
            mediaItem.buildUpon().setMimeType(mime).build()
        } else {
            mediaItem
        }
        return delegate.createMediaSource(enriched)
    }

    /** A real mime ("video/mp4"), not a wildcard or empty one: the player sniffs those. */
    private fun String.isConcreteMimeType(): Boolean =
        isNotBlank() && contains('/') && !endsWith("*")
}
