package com.vgallery.app.ui.downloads

/** Live progress for a gallery/post album grab shown in the download list. */
data class GalleryJobProgress(
    val id: String,
    val title: String,
    val galleryUrl: String,
    val phase: Phase,
    /** Viewer pages resolved while grabbing links. */
    val grabDone: Int = 0,
    /** Total files expected on the post (from Length / discovered). */
    val grabTotal: Int = 0,
    val downloadCompleted: Int = 0,
    val downloadRunning: Int = 0,
    val downloadQueued: Int = 0,
    val downloadFailed: Int = 0,
    val downloadTotal: Int = 0,
    val message: String = "",
    val error: String? = null,
) {
    enum class Phase { SCANNING, DOWNLOADING, DONE, FAILED }

    val downloadProgressFraction: Float
        get() = when {
            downloadTotal <= 0 -> 0f
            else -> (downloadCompleted.toFloat() / downloadTotal.toFloat()).coerceIn(0f, 1f)
        }

    val grabProgressFraction: Float
        get() = when {
            grabTotal <= 0 -> 0f
            else -> (grabDone.toFloat() / grabTotal.toFloat()).coerceIn(0f, 1f)
        }

    val statusLine: String = when (phase) {
        Phase.SCANNING -> when {
            grabTotal > 0 -> "Grabbing $grabDone / $grabTotal files…"
            grabDone > 0 -> "Grabbing links… ($grabDone)"
            else -> message.ifBlank { "Scanning post…" }
        }
        Phase.DOWNLOADING -> buildString {
            append("Downloaded $downloadCompleted / $downloadTotal")
            if (downloadRunning > 0) append(" · $downloadRunning downloading")
            if (downloadQueued > 0) append(" · $downloadQueued queued")
            if (downloadFailed > 0) append(" · $downloadFailed failed")
        }
        Phase.DONE -> "Done — $downloadCompleted / $downloadTotal saved"
        Phase.FAILED -> error?.takeIf { it.isNotBlank() } ?: message.ifBlank { "Failed" }
    }
}
