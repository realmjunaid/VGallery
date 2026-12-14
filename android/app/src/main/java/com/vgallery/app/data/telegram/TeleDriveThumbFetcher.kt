package com.vgallery.app.data.telegram

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Coil data for a TeleDrive thumbnail: `teldrive-thumb://<entryId>`.
 *
 * The bytes come from [TeleDriveRepository.downloadThumbnail] (Telegram's own thumbnail, the
 * minithumbnail or a video frame, cached on disk), so a grid tile never downloads a whole file.
 */
data class TeleDriveThumb(val entryId: String) {
    val key: String get() = "$SCHEME://$entryId"

    companion object {
        const val SCHEME = "teldrive-thumb"

        fun uri(entryId: String): Uri = Uri.Builder().scheme(SCHEME).authority(entryId).build()
    }
}

/** Stable cache key for [TeleDriveThumb] requests. */
class TeleDriveThumbKeyer : Keyer<TeleDriveThumb> {
    override fun key(data: TeleDriveThumb, options: Options): String = data.key
}

/** Maps any `teldrive-thumb://` URI to a [TeleDriveThumb]. */
class TeleDriveThumbUriKeyer : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? =
        if (data.scheme == TeleDriveThumb.SCHEME) "${TeleDriveThumb.SCHEME}://${data.host}" else null
}

/** Fetches a [TeleDriveThumb] from the TeleDrive thumbnail cache, subsampled to the tile size. */
class TeleDriveThumbFetcher(
    private val data: TeleDriveThumb,
    private val options: Options,
    private val repository: TeleDriveRepository,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val file = repository.downloadThumbnail(data.entryId) ?: return null
        val targetPx = options.size.width.pxOrElse { 0 }
        val bitmap = withContext(Dispatchers.IO) { decodeSampled(file, targetPx) } ?: return null
        return ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    private fun decodeSampled(file: File, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        // Dimension.PX is already pixels; anything else (a fraction of the view) just means
        // "don't subsample", since the cached thumbnails are at most 320 px anyway.
        while (targetPx > 0 && max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) sample *= 2
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    @Singleton
    class Factory @Inject constructor(
        private val repository: TeleDriveRepository,
    ) : Fetcher.Factory<TeleDriveThumb> {
        override fun create(
            data: TeleDriveThumb,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = TeleDriveThumbFetcher(data, options, repository)
    }
}
