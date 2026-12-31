package com.vgallery.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.video.VideoFrameDecoder
import coil3.request.crossfade
import com.vgallery.app.data.gallery.scheduleTrashMaintenance
import com.vgallery.app.data.telegram.TeleDriveImageFetcher
import com.vgallery.app.data.telegram.TeleDriveThumbFetcher
import com.vgallery.app.data.telegram.TeleDriveThumbKeyer
import com.vgallery.app.data.telegram.TeleDriveThumbUriKeyer
import com.vgallery.app.di.ApplicationScope
import com.vgallery.app.util.thumbnail.GridImageThumbFetcher
import com.vgallery.app.util.thumbnail.GridImageThumbKeyer
import com.vgallery.app.util.thumbnail.VideoThumbnailFetcher
import com.vgallery.app.util.thumbnail.VideoThumbnailKeyer
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class VGalleryApp : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var videoThumbnailFetcherFactory: VideoThumbnailFetcher.Factory

    @Inject
    lateinit var teleDriveThumbFetcherFactory: TeleDriveThumbFetcher.Factory

    @Inject
    lateinit var teleDriveImageFetcherFactory: TeleDriveImageFetcher.Factory

    @Inject
    @field:ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // Daily: drop trash entries whose files are already gone. Expired files wait for the
        // user — Android will not delete them from the background.
        scheduleTrashMaintenance(this)
        applicationScope.launch(Dispatchers.IO) {
            // The pre-1.3 thumbnail store (unbounded, keyed on the URI only). Replaced by
            // noBackupFilesDir/video_thumbs.
            File(filesDir, LEGACY_THUMBNAIL_DIR).deleteRecursively()
            // Python, ffmpeg and yt-dlp as versions 1.5.5 to 1.5.9 unpacked them: often over 100 MB.
            listOf("youtubedl-android", "yt-dlp-update", "yt-dlp-next")
                .forEach { File(noBackupFilesDir, it).deleteRecursively() }
            listOf("yt-dlp", "social-readings").forEach { File(cacheDir, it).deleteRecursively() }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                // Animated WebP/GIF first, so motion photos play instead of freezing.
                add(AnimatedImageDecoder.Factory())
                // Video tiles decode a frame thumbnail from the video URI.
                add(VideoFrameDecoder.Factory())
                // Video tiles use VideoThumbnail data; images keep Coil's native pipeline.
                add(VideoThumbnailKeyer())
                add(videoThumbnailFetcherFactory)
                // Folder/grid stills: MediaStore thumbnails (or subsampled decode) — not full 10MB files.
                add(GridImageThumbKeyer())
                add(GridImageThumbFetcher.Factory())
                // TeleDrive tiles: teldrive-thumb://<entryId> reads the cached Telegram thumbnail.
                add(TeleDriveThumbKeyer())
                add(TeleDriveThumbUriKeyer())
                add(teleDriveThumbFetcherFactory)
                // TeleDrive viewer: teldrive://<entryId> downloads (once) and decodes the full image.
                add(teleDriveImageFetcherFactory)
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(250L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
    }

    private companion object {
        const val LEGACY_THUMBNAIL_DIR = "app_thumbnails"
    }
}
