package com.vgallery.app

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.preferences.ThemeSettings
import com.vgallery.app.ui.main.MainDestination
import com.vgallery.app.ui.main.VGalleryBottomBar
import com.vgallery.app.ui.theme.VGalleryTheme
import com.vgallery.app.ui.theme.galleryColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DesignFoundationTest {

    @get:Rule
    val compose = createComposeRule()

    private fun sources() = File("src/main/java").walkTopDown().filter { it.extension == "kt" }

    @Test
    fun theBottomBarKeepsItsIconsAndMarksTheCurrentTab() {
        var picked: MainDestination? = null
        compose.setContent {
            VGalleryTheme(colors = galleryColors(dark = false)) {
                VGalleryBottomBar(selected = MainDestination.LOCAL, onSelect = { picked = it })
            }
        }

        compose.onNodeWithContentDescription("Local").assertIsSelected()
        compose.onNodeWithContentDescription("Browser").performClick()
        assertEquals(MainDestination.BROWSER, picked)
    }

    @Test
    fun textIsAStepSmallerThanThePhonesSetting() {
        var outer = 0f
        var inner = 0f
        compose.setContent {
            outer = LocalDensity.current.fontScale
            VGalleryTheme(settings = ThemeSettings()) { inner = LocalDensity.current.fontScale }
        }
        compose.waitForIdle()
        assertEquals(outer * 0.92f, inner, 0.001f)
    }

    /**
     * The owner's rule: one light corner everywhere. Every card, button, menu and bar takes
     * [com.vgallery.app.ui.theme.SoftShape]; no screen invents its own rounding or circles.
     */
    @Test
    fun noScreenInventsItsOwnCornerShape() {
        val rounded = Regex("""\b(RoundedCornerShape|CircleShape|drawRoundRect)\b""")
        val offenders = sources()
            .filter { it.name != "Components.kt" && rounded.containsMatchIn(it.readText()) }
            .map { it.name }
        assertEquals(emptyList<String>(), offenders.toList())
        val components = sources().first { it.name == "Components.kt" }.readText()
        assertEquals(1, Regex("""RoundedCornerShape\(""").findAll(components).count())
    }

    /** A dark fill written into these screens stays dark under the light theme's dark text. */
    @Test
    fun browserAndDownloadsTakeTheirSurfacesFromTheTheme() {
        val darkLiteral = Regex("""Color\(0x[0-9A-F]{2}(?:[0-3][0-9A-F]){3}\)""")
        val offenders = sources()
            .filter { it.name == "BrowserScreen.kt" || it.name == "DownloadsScreen.kt" }
            .flatMap { file -> darkLiteral.findAll(file.readText()).map { "${file.name} ${it.value}" } }
        assertEquals(emptyList<String>(), offenders.toList())
    }

    /** The new tab page's wordmark sits on the page background, which is white in the light theme. */
    @Test
    fun theNewTabWordmarkTakesItsColourFromTheTheme() {
        val browser = sources().first { it.name == "BrowserScreen.kt" }.readText()
        val whiteWordmark = Regex("""text = "Google",\s*color = Color\.White""")
        assertEquals(false, whiteWordmark.containsMatchIn(browser))
    }
}
