package com.vgallery.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.vgallery.app.data.download.DownloadItem
import com.vgallery.app.data.download.DownloadStatus
import com.vgallery.app.ui.downloads.AlbumAction
import com.vgallery.app.ui.downloads.AlbumHeader
import com.vgallery.app.ui.downloads.AlbumRow
import com.vgallery.app.ui.downloads.DownloadsKind
import com.vgallery.app.ui.downloads.KindChips
import com.vgallery.app.ui.downloads.buildAlbums
import com.vgallery.app.ui.downloads.DownloadRow
import com.vgallery.app.ui.downloads.DownloadsHeader
import com.vgallery.app.ui.downloads.DownloadsSort
import com.vgallery.app.ui.downloads.DownloadsTab
import com.vgallery.app.ui.downloads.RowAction
import com.vgallery.app.ui.downloads.buildDownloadsList
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.VGalleryTheme
import com.vgallery.app.ui.theme.galleryColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel5)
class DownloadRowsTest {

    @get:Rule
    val compose = createComposeRule()

    private val mb = 1024L * 1024L
    private val items = listOf(
        download("prep", DownloadStatus.RUNNING, name = "A long name of a video.mp4"),
        download("run", DownloadStatus.RUNNING, done = 120 * mb, total = 268 * mb, speed = 4 * mb, name = "Holiday.mp4"),
        download("pause", DownloadStatus.PAUSED, done = 40 * mb, total = 90 * mb, name = "Archive.zip"),
        download("wait", DownloadStatus.QUEUED, name = "Song.mp3"),
        download("fail", DownloadStatus.FAILED, name = "Report.pdf",
            error = "The site refused this download (403). Open its page in the browser, then retry."),
        download("done", DownloadStatus.COMPLETED, done = 3 * mb, total = 3 * mb, name = "Notes.txt"),
        download("gone", DownloadStatus.COMPLETED, done = 3 * mb, total = 3 * mb, name = "Deleted.txt"),
    )

    private fun show(dark: Boolean, onAction: (RowAction, DownloadItem) -> Unit = { _, _ -> }) = compose.setContent {
        VGalleryTheme(colors = galleryColors(dark = dark)) {
            Column(Modifier.fillMaxSize().background(Black)) {
                DownloadsHeader(
                    list = buildDownloadsList(items, DownloadsTab.ALL, "", DownloadsSort.NEWEST),
                    tab = DownloadsTab.ALL, onTab = {}, query = null, onQuery = {}, menu = {},
                )
                items.forEach {
                    DownloadRow(it, missing = it.id == "gone", selectionMode = false, selected = false, onAction = onAction)
                }
            }
        }
    }

    @Test
    fun rowsSayWhatIsGoingOnAndOfferTheWayOut() {
        val taken = mutableListOf<Pair<RowAction, String>>()
        show(dark = true) { action, item -> taken += action to item.id }

        compose.onNodeWithText("Connecting…").assertExists()
        compose.onNodeWithContentDescription("Retry").performClick()
        compose.onNodeWithContentDescription("Redownload").performClick()
        compose.onNodeWithContentDescription("Resume").performClick()

        assertEquals(
            listOf(RowAction.RETRY to "fail", RowAction.RETRY to "gone", RowAction.START to "pause"),
            taken,
        )
        compose.onRoot().captureRoboImage("build/roborazzi/downloads_dark.png")
    }

    @Test
    fun rowsInTheLightTheme() {
        show(dark = false)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/roborazzi/downloads_light.png")
    }

    @Test
    fun albumRowsOpenPauseAndRetry() {
        val files = (1..3).map {
            download("a$it", DownloadStatus.COMPLETED, done = 3 * mb, total = 3 * mb, name = "$it.jpg").copy(subfolder = "Summer in the hills")
        }
        val running = files + download("a4", DownloadStatus.RUNNING, done = mb, total = 2 * mb, speed = mb).copy(subfolder = "Summer in the hills")
        val broken = listOf(download("b1", DownloadStatus.FAILED).copy(subfolder = "Broken"))
        val taken = mutableListOf<Pair<AlbumAction, String>>()
        val rows = buildAlbums(running + broken).values
        compose.setContent {
            VGalleryTheme(colors = galleryColors(dark = false)) {
                Column(Modifier.fillMaxSize().background(Black)) {
                    AlbumHeader("Summer in the hills", 4, onBack = {}, menu = {})
                    KindChips(DownloadsKind.ALBUMS) {}
                    rows.forEach { AlbumRow(it, selectionMode = false, selected = false) { action, album -> taken += action to album.folder } }
                }
            }
        }
        compose.onNodeWithText("3 / 4 · 1 downloading · 1.0 MB/s").assertExists().performClick()
        compose.onNodeWithContentDescription("Pause album").performClick()
        compose.onNodeWithContentDescription("Retry album").performClick()
        assertEquals(
            listOf(
                AlbumAction.OPEN to "Summer in the hills", AlbumAction.PAUSE to "Summer in the hills",
                AlbumAction.RETRY to "Broken",
            ),
            taken,
        )
        compose.onRoot().captureRoboImage("build/roborazzi/downloads_albums.png")
    }
}
