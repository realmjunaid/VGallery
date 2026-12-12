package com.vgallery.app.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.vgallery.app.data.gallery.HomeTab
import com.vgallery.app.ui.browser.BrowserScreen
import com.vgallery.app.ui.downloads.DownloadsScreen
import com.vgallery.app.ui.gallery.DeviceGalleryScreen
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.Violet500

/** Top-level home destinations shown as icon-only bottom navigation. */
enum class MainDestination {
    IMAGE,
    VIDEO,
    BROWSER,
    DOWNLOADS,
}

private data class DestSpec(
    val dest: MainDestination,
    val icon: ImageVector,
    val label: String,
)

private val Destinations = listOf(
    DestSpec(MainDestination.IMAGE, Icons.Outlined.Image, "Image"),
    DestSpec(MainDestination.VIDEO, Icons.Outlined.Videocam, "Video"),
    DestSpec(MainDestination.BROWSER, Icons.Outlined.Language, "Browser"),
    DestSpec(MainDestination.DOWNLOADS, Icons.Outlined.Download, "Downloads"),
)

/**
 * Home shell: icon-only bottom bar for Image / Video / Browser / Downloads.
 * Secondary screens (settings, viewer, trash) live above this route and hide the bar.
 */
@Composable
fun MainScaffold(
    onSettingsClick: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(MainDestination.IMAGE) }

    Scaffold(
        containerColor = Black,
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceElevated,
                contentColor = Violet500,
            ) {
                Destinations.forEach { spec ->
                    val selected = destination == spec.dest
                    NavigationBarItem(
                        selected = selected,
                        onClick = { destination = spec.dest },
                        icon = {
                            Icon(
                                imageVector = spec.icon,
                                contentDescription = spec.label,
                            )
                        },
                        label = null,
                        alwaysShowLabel = false,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Violet500,
                            unselectedIconColor = TextMuted,
                            indicatorColor = Color.Transparent,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (destination) {
                MainDestination.IMAGE -> DeviceGalleryScreen(
                    onBack = {},
                    onSettingsClick = onSettingsClick,
                    isHome = true,
                    homeTab = HomeTab.PHOTOS,
                )
                MainDestination.VIDEO -> DeviceGalleryScreen(
                    onBack = {},
                    onSettingsClick = onSettingsClick,
                    isHome = true,
                    homeTab = HomeTab.VIDEOS,
                )
                MainDestination.BROWSER -> BrowserScreen(
                    onOpenDownloads = { destination = MainDestination.DOWNLOADS },
                )
                MainDestination.DOWNLOADS -> DownloadsScreen()
            }
        }
    }
}
