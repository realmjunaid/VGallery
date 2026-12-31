package com.vgallery.app.ui.downloads

/** A gallery/post page being read. Once its files are queued, the album's own card takes over. */
data class GalleryJobProgress(
    val id: String,
    val title: String,
    /** Viewer pages resolved while grabbing links. */
    val grabDone: Int = 0,
    /** Total files expected on the post (from Length / discovered). */
    val grabTotal: Int = 0,
    val message: String = "",
    /** Set when the page could not be read (to its end). */
    val error: String? = null,
) {
    val progressFraction: Float
        get() = if (grabTotal <= 0) 0f else (grabDone.toFloat() / grabTotal).coerceIn(0f, 1f)

    val statusLine: String
        get() = when {
            error != null -> error
            grabTotal > 0 -> "Grabbing $grabDone / $grabTotal files…"
            grabDone > 0 -> "Grabbing links… ($grabDone)"
            else -> message.ifBlank { "Scanning post…" }
        }
}
