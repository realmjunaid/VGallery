package com.vgallery.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.data.telegram.TelegramClient
import com.vgallery.app.data.telegram.TelegramSecretCipher
import com.vgallery.app.di.createSettingsDataStore
import com.vgallery.app.ui.teldrive.TeleDriveScreen
import com.vgallery.app.ui.teldrive.TeleDriveViewModel
import com.vgallery.app.ui.theme.VGalleryTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The TeleDrive tab must open even when Telegram answers with an error: a thumbnail producer
 * that throws used to take the whole composition (and app) down. Here the client is "signed
 * in" but has no TDLib connection, so every Telegram request fails with a TdException; the
 * screen has to show it as a banner instead of crashing.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TelegramTeleDriveScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var storeScope: CoroutineScope
    private lateinit var viewModel: TeleDriveViewModel

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = createSettingsDataStore(storeScope) {
            File(context.filesDir, "telegram-screen-${System.nanoTime()}.preferences_pb")
        }
        val client = TelegramClient(
            context, AppPreferences(store), TelegramSecretCipher(), scope,
        )
        val repository = TeleDriveRepository(context, client, scope)
        viewModel = TeleDriveViewModel(repository, client, AppPreferences(store))

        // Signed in, but the TDLib client was never created: every send() fails.
        client.forceAuthState(TelegramClient.AuthState.Ready)
        // One photo in the library, so the grid composes a tile (and asks for its thumbnail).
        repository.forceIndex(
            DriveIndex(
                entries = listOf(
                    DriveEntry(
                        id = "m1",
                        folder = "/",
                        name = "photo.jpg",
                        mime = "image/jpeg",
                        kind = "image",
                        size = 4,
                        msgId = 1,
                        createdAt = 1,
                        modifiedAt = 2,
                    )
                )
            )
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        storeScope.cancel()
    }

    @Test
    fun aFailingThumbnailShowsTheErrorInsteadOfCrashingTheScreen() {
        composeRule.setContent {
            VGalleryTheme {
                TeleDriveScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeRule.waitForIdle()

        assertNotNull("The failure must reach the error state", viewModel.error.value)
        composeRule.onNodeWithText("Telegram is not connected").assertIsDisplayed()
    }

    private fun TelegramClient.forceAuthState(state: TelegramClient.AuthState) {
        val field = TelegramClient::class.java.getDeclaredField("_authState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(this) as MutableStateFlow<TelegramClient.AuthState>).value = state
    }

    private fun TeleDriveRepository.forceIndex(index: DriveIndex) {
        val field = TeleDriveRepository::class.java.getDeclaredField("_index")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(this) as MutableStateFlow<DriveIndex>).value = index
    }
}
