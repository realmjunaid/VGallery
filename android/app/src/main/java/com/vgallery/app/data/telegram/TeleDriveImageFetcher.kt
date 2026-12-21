package com.vgallery.app.data.telegram

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Coil fetcher for a TeleDrive image: `teldrive://<entryId>`.
 *
 * The bytes come from [TeleDriveRepository.downloadFile] (the whole file, cached on disk by the
 * repository), decoded subsampled to the requested size. `ImagePage` then loads it unchanged -
 * it only ever knows the media item's URI.
 */
class TeleDriveImageFetcher(
    private val entryId: String,
    private val options: Options,
    private val repository: TeleDriveRepository,
    /** One lock per entry: the foreground and the blurred backdrop ask for the same file at once. */
    private val downloadLocks: ConcurrentHashMap<String, Mutex>,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        // downloadFile resumes a shared .part file, so two requests for one entry must not
        // write it at the same time; the second one waits and then finds the cached file.
        val file = downloadLocks.getOrPut(entryId) { Mutex() }.withLock {
            repository.downloadFile(entryId)
        }
        // A request without an explicit size still decodes at screen width, never full-res.
        val targetPx = options.size.width.pxOrElse {
            options.context.resources.displayMetrics.widthPixels
        }
        val bitmap = withContext(Dispatchers.IO) { decodeSampled(file, targetPx) } ?: return null
        return ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    private fun decodeSampled(file: File, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (targetPx > 0 && max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return bitmap.orientedFromExif(file)
    }

    /** BitmapFactory ignores EXIF orientation: without this a camera photo shows sideways. */
    private fun Bitmap.orientedFromExif(file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return this
        }
        val oriented = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
        if (oriented !== this) recycle()
        return oriented
    }

    /**
     * Handles every `teldrive://<entryId>` URI; anything else falls through to Coil's own
     * fetchers.
     *
     * The data type is [coil3.Uri], not `android.net.Uri`: Coil's own AndroidUriMapper turns every
     * `android.net.Uri` model into a `coil3.Uri` before it looks for a fetcher, so a factory
     * registered for the Android type is never asked and the viewer's image stays blank.
     */
    @Singleton
    class Factory @Inject constructor(
        private val repository: TeleDriveRepository,
    ) : Fetcher.Factory<Uri> {
        private val downloadLocks = ConcurrentHashMap<String, Mutex>()

        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            val entryId = teleDriveEntryIdOf(data) ?: return null
            return TeleDriveImageFetcher(entryId, options, repository, downloadLocks)
        }
    }
}

/**
 * The entry id of a `teldrive://<entryId>` URI as Coil sees it after its own AndroidUriMapper
 * (a [coil3.Uri]), or null for any other URI.
 */
internal fun teleDriveEntryIdOf(data: Uri): String? =
    if (data.scheme == TeleDriveDataSource.SCHEME) data.authority?.takeIf { it.isNotEmpty() } else null
