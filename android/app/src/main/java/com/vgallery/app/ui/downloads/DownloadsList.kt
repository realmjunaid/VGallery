package com.vgallery.app.ui.downloads

import com.vgallery.app.data.download.DownloadCategory
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadNotifier
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.data.download.progressFraction
import com.vgallery.app.data.download.progressText
import java.text.DateFormat
import java.util.Date

internal enum class DownloadsTab(val label: String) {
    ALL("All"), ACTIVE("Active"), FINISHED("Finished"), FAILED("Failed");

    fun holds(item: DownloadItem): Boolean = when (this) {
        ALL -> true
        ACTIVE -> item.status == DownloadStatus.RUNNING || item.status == DownloadStatus.QUEUED ||
            item.status == DownloadStatus.PAUSED
        FINISHED -> item.status == DownloadStatus.COMPLETED
        FAILED -> item.status == DownloadStatus.FAILED || item.status == DownloadStatus.CANCELLED
    }
}

internal enum class DownloadsSort(val label: String) { NEWEST("Newest first"), NAME("Name"), SIZE("Largest first") }

/** Null means both. */
internal enum class DownloadsKind(val label: String) { ALBUMS("Albums"), FILES("Files") }

private const val ALBUM_KEY = "album:"

/** The row of the album saved in [folder]; every other row is keyed by its download's id. */
internal fun albumKey(folder: String): String = ALBUM_KEY + folder

/** The folder of an album row, or null for the row of a single file. */
internal fun albumOf(key: String): String? = if (key.startsWith(ALBUM_KEY)) key.substring(ALBUM_KEY.length) else null

/**
 * What the screen itself draws from. It holds keys and counts but no progress, so a tick
 * leaves it equal and only the rows that moved are drawn again.
 */
internal data class DownloadsListState(
    /** A download's id, or an [albumKey]: an album is one row however many files it has. */
    val keys: List<String> = emptyList(),
    /** Every download behind [keys], with the files of the albums. */
    val ids: Set<String> = emptySet(),
    /** Rows, so an album counts once. */
    val counts: Map<DownloadsTab, Int> = emptyMap(),
    /** The album whose files are listed, or null for the whole list. */
    val album: String? = null,
    val hasAlbums: Boolean = false,
    val canPause: Boolean = false,
    val canResume: Boolean = false,
    val canClear: Boolean = false,
    /** Failed downloads only: a cancelled one was stopped on purpose. */
    val failed: Int = 0,
)

private class Row(val key: String, val name: String, val files: List<DownloadItem>) {
    val createdAt = files.maxOf { it.createdAt }
    val size = files.sumOf { it.totalBytes.coerceAtLeast(0L) }

    fun isIn(tab: DownloadsTab): Boolean = when (tab) {
        DownloadsTab.ALL -> true
        // An album is finished once nothing in it is left to wait for.
        DownloadsTab.FINISHED -> files.any(tab::holds) && files.none(DownloadsTab.ACTIVE::holds)
        else -> files.any(tab::holds)
    }
}

internal fun buildDownloadsList(
    items: List<DownloadItem>,
    tab: DownloadsTab,
    query: String,
    sort: DownloadsSort,
    kind: DownloadsKind? = null,
    album: String? = null,
): DownloadsListState {
    fun fileRow(item: DownloadItem) = Row(item.id, item.fileName, listOf(item))
    fun state(rows: List<Row>, all: List<Row>, scope: List<DownloadItem>, hasAlbums: Boolean) = DownloadsListState(
        keys = rows.map { it.key },
        ids = rows.flatMapTo(LinkedHashSet()) { row -> row.files.map { it.id } },
        counts = DownloadsTab.entries.associateWith { t -> all.count { it.isIn(t) } },
        album = album,
        hasAlbums = hasAlbums,
        canPause = scope.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED },
        canResume = scope.any { it.status == DownloadStatus.PAUSED },
        canClear = scope.any { it.status == DownloadStatus.COMPLETED },
        failed = scope.count { it.status == DownloadStatus.FAILED },
    )

    if (album != null) {
        val files = items.filter { it.subfolder == album }
        val rows = files.map(::fileRow)
        val sorted = when (sort) {
            // The order of the post itself.
            DownloadsSort.NEWEST -> rows.sortedBy { it.createdAt }
            else -> rows.sortedAs(sort)
        }
        return state(sorted, rows, files, hasAlbums = true)
    }

    val rows = items.groupBy { it.subfolder?.let(::albumKey) ?: it.id }
        .map { (key, files) -> albumOf(key)?.let { Row(key, it, files) } ?: fileRow(files.first()) }
    val words = query.trim().split(' ').filter { it.isNotEmpty() }
    fun Row.matches() = words.all { name.contains(it, ignoreCase = true) }
    val shown = rows.filter { row ->
        val isAlbum = albumOf(row.key) != null
        row.isIn(tab) && row.matches() && (kind == null || isAlbum == (kind == DownloadsKind.ALBUMS))
    }
    // A search also finds single files inside the albums that do not match by name.
    val inside = if (words.isEmpty() || kind == DownloadsKind.ALBUMS) {
        emptyList()
    } else {
        rows.filter { albumOf(it.key) != null && !it.matches() }
            .flatMap { it.files }.map(::fileRow).filter { it.isIn(tab) && it.matches() }
    }
    return state((shown + inside).sortedAs(sort), rows, items, hasAlbums = rows.any { albumOf(it.key) != null })
}

private fun List<Row>.sortedAs(sort: DownloadsSort): List<Row> = when (sort) {
    // Files queued together share a timestamp; the later one in the list is the newer one.
    DownloadsSort.NEWEST -> asReversed().sortedByDescending { it.createdAt }
    DownloadsSort.NAME -> sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    // Not the bytes so far: rows would keep trading places while they download.
    DownloadsSort.SIZE -> sortedByDescending { it.size }
}

/** What an album's one row shows of its files. */
internal data class DownloadAlbum(
    val folder: String,
    val ids: Set<String>,
    /** Files the post has; more than [ids] while its page is still being read. */
    val total: Int,
    val saved: Int,
    val running: Int,
    val queued: Int,
    val paused: Int,
    val failed: Int,
    /** Saved files that have since been deleted or moved. */
    val missing: Int,
    val fraction: Float,
    val bytes: Long,
    val speed: Long,
    val updatedAt: Long,
    /** The first picture or video that is there to be shown. */
    val coverUri: String?,
) {
    val active: Boolean get() = running + queued > 0

    val statusText: String
        get() = when {
            active -> listOfNotNull(
                "$saved / $total",
                if (running > 0) "$running downloading" else "waiting",
                speed.takeIf { it > 0L }?.let { DownloadNotifier.formatBytes(it) + "/s" },
                failedText,
            ).joinToString(" · ")
            paused > 0 -> listOfNotNull("$saved / $total", "paused", failedText).joinToString(" · ")
            missing > 0 && missing == saved -> "Files missing. They were deleted or moved."
            else -> listOfNotNull(
                if (saved == total) "$saved ${if (saved == 1) "file" else "files"}" else "$saved / $total saved",
                failedText,
                if (missing > 0) "$missing missing" else null,
                bytes.takeIf { it > 0L }?.let(DownloadNotifier::formatBytes),
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(updatedAt)),
            ).joinToString(" · ")
        }

    private val failedText get() = if (failed > 0) "$failed failed" else null
}

/** By [albumKey]. [expected] is how many files the posts still being read will have, by folder. */
internal fun buildAlbums(
    items: List<DownloadItem>,
    missing: Set<String> = emptySet(),
    expected: Map<String, Int> = emptyMap(),
): Map<String, DownloadAlbum> = items.filter { it.subfolder != null }.groupBy { it.subfolder!! }
    .map { (folder, files) ->
        fun count(status: DownloadStatus) = files.count { it.status == status }
        val total = maxOf(files.size, expected[folder] ?: 0)
        val saved = count(DownloadStatus.COMPLETED)
        val parts = files.filter { it.status != DownloadStatus.COMPLETED }
            .sumOf { (it.progressFraction ?: 0f).toDouble() }
        DownloadAlbum(
            folder = folder,
            ids = files.mapTo(LinkedHashSet()) { it.id },
            total = total,
            saved = saved,
            running = count(DownloadStatus.RUNNING),
            queued = count(DownloadStatus.QUEUED),
            paused = count(DownloadStatus.PAUSED),
            failed = count(DownloadStatus.FAILED) + count(DownloadStatus.CANCELLED),
            missing = files.count { it.status == DownloadStatus.COMPLETED && it.id in missing },
            fraction = ((saved + parts) / total).toFloat().coerceIn(0f, 1f),
            bytes = files.sumOf { if (it.status == DownloadStatus.COMPLETED) maxOf(it.totalBytes, it.bytesDownloaded) else 0L },
            speed = files.sumOf { if (it.status == DownloadStatus.RUNNING) it.speedBytesPerSec else 0L },
            updatedAt = files.maxOf { it.updatedAt },
            coverUri = files.sortedBy { it.createdAt }.firstOrNull {
                it.status == DownloadStatus.COMPLETED && it.localUri != null && it.id !in missing &&
                    (it.category == DownloadCategory.IMAGE || it.category == DownloadCategory.VIDEO)
            }?.localUri,
        )
    }.associateBy { albumKey(it.folder) }

/** The one line under a file's name. */
internal fun rowStatusText(item: DownloadItem, missing: Boolean, nowMs: Long = System.currentTimeMillis()): String =
    when (item.status) {
        DownloadStatus.RUNNING, DownloadStatus.PAUSED -> item.progressText()
        DownloadStatus.QUEUED -> if (item.scheduledAtMs > nowMs) {
            "Starts " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(item.scheduledAtMs))
        } else {
            "Waiting"
        }
        DownloadStatus.COMPLETED -> if (missing) {
            "File missing. It was deleted or moved."
        } else {
            listOfNotNull(
                maxOf(item.totalBytes, item.bytesDownloaded).takeIf { it > 0L }?.let(DownloadNotifier::formatBytes),
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.updatedAt)),
            ).joinToString(" · ")
        }
        DownloadStatus.FAILED -> item.errorMessage ?: "The download failed."
        DownloadStatus.CANCELLED -> "Cancelled"
    }
