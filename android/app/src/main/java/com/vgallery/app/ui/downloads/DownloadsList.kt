package com.vgallery.app.ui.downloads

import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadNotifier
import com.vgallery.app.data.download.DownloadStatus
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

/**
 * What the screen itself draws from. It holds ids and counts but no progress, so a tick
 * leaves it equal and only the rows that moved are drawn again.
 */
internal data class DownloadsListState(
    val ids: List<String> = emptyList(),
    val counts: Map<DownloadsTab, Int> = emptyMap(),
    val canPause: Boolean = false,
    val canResume: Boolean = false,
    /** Failed downloads only: a cancelled one was stopped on purpose. */
    val failed: Int = 0,
)

internal fun buildDownloadsList(
    items: List<DownloadItem>,
    tab: DownloadsTab,
    query: String,
    sort: DownloadsSort,
): DownloadsListState {
    val words = query.trim().split(' ').filter { it.isNotEmpty() }
    val shown = items.filter { item ->
        tab.holds(item) && words.all { item.fileName.contains(it, ignoreCase = true) }
    }
    val sorted = when (sort) {
        // Files of one album share a timestamp; the later one in the list is the newer one.
        DownloadsSort.NEWEST -> shown.asReversed().sortedByDescending { it.createdAt }
        DownloadsSort.NAME -> shown.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.fileName })
        // Not the bytes so far: rows would keep trading places while they download.
        DownloadsSort.SIZE -> shown.sortedByDescending { it.totalBytes }
    }
    return DownloadsListState(
        ids = sorted.map { it.id },
        counts = DownloadsTab.entries.associateWith { t -> items.count(t::holds) },
        canPause = items.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED },
        canResume = items.any { it.status == DownloadStatus.PAUSED },
        failed = items.count { it.status == DownloadStatus.FAILED },
    )
}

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
