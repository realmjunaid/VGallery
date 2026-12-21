package com.vgallery.app.util.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Size
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Coil data for folder/grid image tiles. Uses the OS MediaStore thumbnail when available
 * so multi‑MB photos open instantly instead of decoding the full file.
 */
data class GridImageThumb(val uri: Uri) {
    val key: String get() = "git1|$uri|$THUMB_PX"
}

class GridImageThumbKeyer : Keyer<GridImageThumb> {
    override fun key(data: GridImageThumb, options: Options): String = data.key
}

class GridImageThumbFetcher(
    private val data: GridImageThumb,
    private val options: Options,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val bitmap = withContext(Dispatchers.IO) {
            loadThumbnail(options.context, data.uri, THUMB_PX)
                ?: throw IllegalStateException("No thumbnail for ${data.uri}")
        }
        return ImageFetchResult(
            image = bitmap.asImage(),
            isSampled = true,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<GridImageThumb> {
        override fun create(
            data: GridImageThumb,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = GridImageThumbFetcher(data, options)
    }
}

/** Shared request for every still-image tile (grid, list, album cover, trash). */
fun gridImageRequest(context: Context, uri: Uri): ImageRequest {
    val data = GridImageThumb(uri)
    return ImageRequest.Builder(context)
        .data(data)
        .size(THUMB_PX, THUMB_PX)
        .memoryCacheKey(data.key)
        .diskCacheKey(data.key)
        .crossfade(false)
        .build()
}

private fun loadThumbnail(context: Context, uri: Uri, px: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(px, px), null)
        }.getOrNull()?.let { return it }
    }
    return decodeSampled(context, uri, px)
}

/** Fallback: subsample the full file so a 10 MB JPEG still only costs a ~[px] bitmap. */
private fun decodeSampled(context: Context, uri: Uri, px: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    // decodeStream returns null when it only reads the size, so only a missing stream ends here.
    val input = context.contentResolver.openInputStream(uri) ?: return null
    input.use { BitmapFactory.decodeStream(it, null, bounds) }
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return null
    val sample = max(1, max(w, h) / px)
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    }
}
