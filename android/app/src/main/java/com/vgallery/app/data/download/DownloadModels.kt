package com.vgallery.app.data.download

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}

enum class DownloadCategory {
    VIDEO,
    IMAGE,
    ARCHIVE,
    AUDIO,
    OTHER,
}

data class DownloadItem(
    val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val status: DownloadStatus,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val errorMessage: String?,
    val localUri: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** True after the user extracted a zip/rar into a chosen folder. */
    val extracted: Boolean = false,
    val category: DownloadCategory = DownloadCategory.OTHER,
    /** When > 0, stay queued until this epoch millis. */
    val scheduledAtMs: Long = 0L,
    /** Optional SHA-256 hex computed after completion (Verify). */
    val checksumSha256: String? = null,
    /** Persisted so pause/resume after process death still gets original CDN bytes (not 403 stubs). */
    val userAgent: String? = null,
    val cookies: String? = null,
    val referer: String? = null,
    /** Gallery album folder under Downloads/VGallery (post title). */
    val subfolder: String? = null,
    /** Set on social video downloads of versions 1.5.5 to 1.5.9, which can no longer run. */
    val format: String? = null,
)

fun DownloadItem.isArchive(): Boolean {
    val name = fileName.lowercase()
    return category == DownloadCategory.ARCHIVE ||
        name.endsWith(".zip") ||
        name.endsWith(".rar") ||
        mimeType == "application/zip" ||
        mimeType == "application/x-zip-compressed" ||
        mimeType == "application/vnd.rar" ||
        mimeType == "application/x-rar-compressed"
}

fun guessCategory(fileName: String, mimeType: String?): DownloadCategory {
    val name = fileName.lowercase()
    val mime = mimeType?.lowercase().orEmpty()
    return when {
        name.endsWith(".zip") || name.endsWith(".rar") ||
            mime.contains("zip") || mime.contains("rar") -> DownloadCategory.ARCHIVE
        mime.startsWith("video/") ||
            name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".webm") ||
            name.endsWith(".avi") || name.endsWith(".mov") -> DownloadCategory.VIDEO
        mime.startsWith("image/") ||
            name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
            name.endsWith(".gif") || name.endsWith(".webp") -> DownloadCategory.IMAGE
        mime.startsWith("audio/") ||
            name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".flac") ||
            name.endsWith(".wav") || name.endsWith(".aac") -> DownloadCategory.AUDIO
        else -> DownloadCategory.OTHER
    }
}

data class DownloadRequest(
    val url: String,
    val fileName: String? = null,
    val mimeType: String? = null,
    val userAgent: String? = null,
    val cookies: String? = null,
    /** Page URL that started the download — many CDNs require this or return HTTP 403. */
    val referer: String? = null,
    val scheduledAtMs: Long = 0L,
    val category: DownloadCategory? = null,
    /**
     * Base64url MEGA file key (32 bytes). When set, [url] is the encrypted CDN URL and
     * the engine AES-CTR decrypts to the original raw file (no recompress).
     */
    val megaKeyB64: String? = null,
    /** Known payload size (e.g. MEGA node size) when Content-Length is unavailable. */
    val contentLength: Long = -1L,
    /**
     * Optional subfolder under Downloads/VGallery (e.g. gallery title).
     * Used when grabbing a multi-image album into one folder.
     */
    val subfolder: String? = null,
    val format: String? = null,
)

data class PendingDownloadConfirm(
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val contentLength: Long,
    val userAgent: String?,
    val cookies: String?,
    val referer: String?,
)

data class BrowserBookmark(
    val id: String,
    val title: String,
    val url: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** New-tab page shortcut tile (Chrome-style most-visited / pinned). */
data class BrowserHomeShortcut(
    val id: String,
    val title: String,
    val url: String,
)

data class SavedPage(
    val id: String,
    val title: String,
    val url: String,
    val savedAt: Long = System.currentTimeMillis(),
    val archivePath: String? = null,
)

/** One visited page in the in-app browser history (newest first when listed). */
data class BrowserHistoryEntry(
    val id: String,
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis(),
)
