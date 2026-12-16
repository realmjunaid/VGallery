package com.vgallery.app.ui.teldrive

import com.vgallery.app.data.telegram.DriveEntry

/** URI scheme of a TeleDrive file in the viewer: `teldrive://<entryId>` (see TeleDriveDataSource). */
const val TELDRIVE_VIEWER_SCHEME = "teldrive"

/**
 * One TeleDrive entry as the in-app viewer needs it. Deliberately free of Android types (the URI
 * is a plain string), so the grid → viewer mapping stays unit-testable on the JVM.
 */
data class TeleDriveViewerItem(
    val entryId: String,
    val uri: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val dateModified: Long,
    val isVideo: Boolean,
)

/** The viewer URI of an entry: exactly the `teldrive://<entryId>` the player and Coil resolve. */
fun teldriveViewerUri(entryId: String): String = "$TELDRIVE_VIEWER_SCHEME://$entryId"

/** The entry id inside a `teldrive://<entryId>` URI, or null for any other URI. */
fun teldriveEntryId(uri: String): String? {
    val prefix = "$TELDRIVE_VIEWER_SCHEME://"
    if (!uri.startsWith(prefix)) return null
    return uri.removePrefix(prefix)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .ifEmpty { null }
}

/**
 * The grid's entries as viewer items, in the same order: the viewer shows exactly the list the
 * grid showed (folder, Photos/Videos tab kind and tag filter are already applied by the caller).
 */
fun teldriveViewerItems(entries: List<DriveEntry>): List<TeleDriveViewerItem> = entries.map { entry ->
    TeleDriveViewerItem(
        entryId = entry.id,
        uri = teldriveViewerUri(entry.id),
        name = entry.name,
        mimeType = entry.mime,
        size = entry.size,
        dateModified = entry.modifiedAt,
        isVideo = entry.kind == "video",
    )
}
