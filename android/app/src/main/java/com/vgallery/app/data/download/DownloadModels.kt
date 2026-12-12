package com.vgallery.app.data.download

enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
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
)

data class DownloadRequest(
    val url: String,
    val fileName: String? = null,
    val mimeType: String? = null,
    val userAgent: String? = null,
    val cookies: String? = null,
)