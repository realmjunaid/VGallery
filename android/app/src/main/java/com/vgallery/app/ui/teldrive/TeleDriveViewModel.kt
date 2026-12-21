package com.vgallery.app.ui.teldrive

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.data.telegram.TelegramClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/** Something the screen has to do outside Compose (open a viewer, show a toast). */
sealed interface TeleDriveEvent {
    data class OpenMedia(val file: File, val mime: String, val isVideo: Boolean) : TeleDriveEvent

    /** A video to play from Telegram as it downloads (range reads), not as a finished file. */
    data class StreamVideo(val entryId: String, val mime: String) : TeleDriveEvent

    data class Message(val text: String) : TeleDriveEvent
}

/**
 * TeleDrive's state: the shared index (polled from Telegram while the screen is visible), the
 * account, the current transfer, and the actions that change the library.
 */
@HiltViewModel
class TeleDriveViewModel @Inject constructor(
    private val repository: TeleDriveRepository,
    private val client: TelegramClient,
    appPreferences: com.vgallery.app.data.preferences.AppPreferences,
) : ViewModel() {

    val settings = appPreferences.settings

    /** A player that streams `teldrive://` items straight from Telegram. */
    fun newPlayer(context: android.content.Context) =
        com.vgallery.app.data.telegram.buildTeleDrivePlayer(context, repository)

    /** The whole file, downloaded once and cached (GIF playback and sharing need a file). */
    suspend fun file(entryId: String): File = repository.downloadFile(entryId)

    val authState: StateFlow<TelegramClient.AuthState> = client.authState
    val accountName: StateFlow<String?> = client.accountName
    val channelTitle: StateFlow<String?> = repository.channelTitle
    val progress = repository.progress
    val cacheSize = repository.cacheSize
    val cacheGeneration = repository.cacheGeneration

    /**
     * The merged index, live: a load, upload or delete updates it immediately, and the poll
     * refreshes it from the channel while the screen is visible.
     */
    val index: StateFlow<DriveIndex> = repository.index

    /** Polls the channel index while the screen is composed (cross-device sync). */
    fun pollIndex(): Flow<DriveIndex> = repository.pollIndex()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Non-fatal problems (an index that saved but could not be pinned). */
    val indexWarning: StateFlow<String?> = repository.indexWarning

    /**
     * Events for the screen. A buffered Channel, not a SharedFlow: an open() that finishes
     * while the screen is briefly not collecting must still open the viewer, not be dropped.
     */
    private val _events = Channel<TeleDriveEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** Entries whose download/open is already running, so repeated taps never race. */
    private val opening = ConcurrentHashMap.newKeySet<String>()

    /** Thumbnail failures already shown, so a grid of failing tiles shows one banner, not twenty. */
    private val reportedThumbFailures = ConcurrentHashMap.newKeySet<String>()

    fun start() {
        viewModelScope.launch {
            runCatching { client.start() }
                .onFailure { _error.value = it.message ?: "Telegram could not start" }
        }
    }

    fun retry() {
        viewModelScope.launch {
            runCatching { client.retry() }
                .onFailure { _error.value = it.message ?: "Telegram could not start" }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { repository.loadIndex(force = true) }
                .onFailure { _error.value = it.message ?: "Could not refresh TeleDrive" }
        }
    }

    fun clearError() {
        reportedThumbFailures.clear()
        _error.value = null
    }

    fun clearIndexWarning() {
        repository.clearIndexWarning()
    }

    /** Live entries of the current folder/tab/tag, read from the shared index. */
    fun entries(folder: String, kind: String?, tagId: String?): List<DriveEntry> =
        repository.entries(folder, kind, tagId)

    fun subfolders(folder: String): List<String> = repository.subfolders(folder)

    /**
     * Thumbnail file for a grid tile, downloaded once and cached. A TDLib or storage failure
     * becomes the error banner: an exception here would crash the composition that asked.
     */
    suspend fun thumbnail(entry: DriveEntry): File? =
        guardedThumbnail("thumb:${entry.id}") { repository.downloadThumbnail(entry.id) }

    /** Cover for a folder tile: the thumbnail of the first media inside it. */
    suspend fun folderCover(folder: String, kind: String? = null): File? =
        guardedThumbnail("cover:$folder:$kind") { repository.downloadFolderCover(folder, kind) }

    private suspend fun guardedThumbnail(key: String, block: suspend () -> File?): File? =
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (t: Throwable) {
            // Never let one tile's failure take the whole screen (or app) down.
            if (reportedThumbFailures.add(key)) {
                _error.value = t.message ?: "Could not load TeleDrive previews"
            }
            null
        }

    /** Deletes the downloaded media and thumbnails (never the index or the Telegram files). */
    fun clearCache() {
        viewModelScope.launch {
            runCatching { repository.clearCache() }
                .onFailure { _error.value = it.message ?: "Could not clear the cache" }
        }
    }

    /**
     * Opens an entry: videos stream from Telegram (the player reads ranges as it needs them,
     * so playback and seeking start without downloading the whole file), photos and other
     * files are downloaded first and handed to the viewer as a cached file.
     */
    fun open(entry: DriveEntry) {
        if (entry.kind == "video") {
            _events.trySend(TeleDriveEvent.StreamVideo(entry.id, entry.mime))
            return
        }
        viewModelScope.launch {
            // One open per entry: a second tap must not download into the same .part file.
            if (!opening.add(entry.id)) return@launch
            try {
                runCatching { repository.downloadFile(entry.id) }
                    .onSuccess { file ->
                        // The real type: ViewMediaActivity shows images/videos, the system
                        // chooser handles everything else (a PDF as an image would fail).
                        val mime = entry.mime.takeIf { it.contains('/') && it.isNotBlank() }
                            ?: when (entry.kind) {
                                "image" -> "image/*"
                                "video" -> "video/*"
                                "audio" -> "audio/*"
                                else -> "*/*"
                            }
                        _events.trySend(TeleDriveEvent.OpenMedia(file, mime, entry.kind == "video"))
                    }
                    .onFailure {
                        _events.trySend(TeleDriveEvent.Message(it.message ?: "Could not open the file"))
                    }
            } finally {
                opening.remove(entry.id)
            }
        }
    }

    /** Sends the phone number (used when switching from QR back to the phone flow). */
    fun sendPhone(phone: String) {
        if (phone.isBlank()) return
        viewModelScope.launch {
            runCatching { client.sendPhoneNumber(phone) }
                .onFailure { _events.trySend(TeleDriveEvent.Message(it.message ?: "Could not send the login code")) }
        }
    }

    /** Sets the password of a two-step-verification login from the TeleDrive card. */
    fun submitPassword(password: String) {
        if (password.isEmpty()) return
        viewModelScope.launch {
            runCatching { client.submitPassword(password) }
                .onFailure { _events.trySend(TeleDriveEvent.Message(it.message ?: "Could not sign in")) }
        }
    }

    /** Starts the QR login flow (TDLib then reports the link through authState). */
    fun requestQrLogin() {
        viewModelScope.launch {
            runCatching { client.requestQrCodeLogin() }
                .onFailure { _events.trySend(TeleDriveEvent.Message(it.message ?: "Could not start QR login")) }
        }
    }

    fun delete(entry: DriveEntry) {
        viewModelScope.launch {
            runCatching { repository.deleteEntries(listOf(entry.id)) }
                .onFailure { _error.value = it.message ?: "Could not delete the file" }
        }
    }

    fun deleteSelection(ids: Set<String>, folders: Set<String>) {
        viewModelScope.launch {
            runCatching { repository.deleteItems(ids, folders) }
                .onFailure { _error.value = it.message ?: "Could not delete the selection" }
        }
    }

    fun uploadUris(uris: List<Uri>, folder: String) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            runCatching { repository.uploadUris(uris, folder) }
                .onFailure { _error.value = it.message ?: "Upload failed" }
        }
    }

    fun uploadFolder(treeUri: Uri, folder: String) {
        viewModelScope.launch {
            runCatching { repository.uploadFolder(treeUri, folder) }
                .onFailure { _error.value = it.message ?: "Folder upload failed" }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            runCatching { client.logout() }
                .onFailure { _error.value = it.message ?: "Could not sign out of Telegram" }
        }
    }
}
