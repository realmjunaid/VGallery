package com.vgallery.app.data.telegram

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking

/**
 * A Media3 [DataSource] over TeleDrive, so ExoPlayer plays and seeks a Telegram video without
 * downloading the whole file first: each read is a TDLib range download of exactly the bytes
 * the player asked for ([TeleDriveRepository.readRange], split across parts when needed).
 *
 * Its URIs are `teldrive://<entryId>`, where `<entryId>` is a [DriveEntry.id].
 *
 * The blocking bridge is safe here: Media3 calls a DataSource from its loading thread, never
 * from the main thread, and every failure below is rethrown as a [DataSourceException] (an
 * IOException) so the player reports a playback error instead of crashing.
 */
class TeleDriveDataSource(private val repository: TeleDriveRepository) : BaseDataSource(true) {

    private var uri: Uri? = null
    private var entryId: String? = null

    /** Where the next read continues in the file. */
    private var position = 0L

    /** What is left of the requested window, or null when the player asked for everything. */
    private var bytesRemaining: Long? = null

    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        return try {
            val id = dataSpec.uri.host ?: dataSpec.uri.path?.trim('/')
            if (id.isNullOrBlank()) {
                throw DataSourceException(
                    "Not a TeleDrive URI: ${dataSpec.uri}", PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                )
            }
            entryId = id
            uri = dataSpec.uri
            position = dataSpec.position
            val window = dataSpec.length.takeIf { it != C.LENGTH_UNSET.toLong() }
            bytesRemaining = window
            val length = window ?: runBlocking { repository.entrySize(id) }
            opened = true
            transferStarted(dataSpec)
            length
        } catch (e: Exception) {
            throw asDataSourceException(e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val remaining = bytesRemaining
        if (remaining != null && remaining <= 0) return C.RESULT_END_OF_INPUT
        val want = minOf(remaining ?: Long.MAX_VALUE, length.toLong())
        val id = entryId ?: return C.RESULT_END_OF_INPUT
        val bytes = try {
            runBlocking { repository.readRange(id, position, want) }
        } catch (e: Exception) {
            throw asDataSourceException(e)
        }
        if (bytes.isEmpty()) return C.RESULT_END_OF_INPUT
        val take = minOf(bytes.size, length)
        System.arraycopy(bytes, 0, buffer, offset, take)
        position += take
        if (remaining != null) bytesRemaining = remaining - take
        bytesTransferred(take)
        return take
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        uri = null
        entryId = null
        position = 0
        bytesRemaining = null
    }

    /** Every TeleDrive failure is an I/O error to the player, never an uncaught exception. */
    private fun asDataSourceException(e: Exception): DataSourceException =
        if (e is DataSourceException) {
            e
        } else {
            DataSourceException(
                "TeleDrive could not read the file: ${e.message}",
                e,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            )
        }

    /** Builds a fresh [TeleDriveDataSource] for every media item ExoPlayer opens. */
    class Factory(private val repository: TeleDriveRepository) : DataSource.Factory {
        override fun createDataSource(): DataSource = TeleDriveDataSource(repository)
    }

    companion object {
        const val SCHEME = "teldrive"

        /** The streaming URI of an entry: `teldrive://<entryId>`. */
        fun uri(entryId: String): Uri = Uri.Builder().scheme(SCHEME).authority(entryId).build()
    }
}
