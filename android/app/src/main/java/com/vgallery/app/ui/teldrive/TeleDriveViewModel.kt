package com.vgallery.app.ui.teldrive

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.telegram.DriveEntry
import com.vgallery.app.data.telegram.DriveIndex
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.data.telegram.TelegramClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/** Something the screen has to do outside Compose (open a viewer, show a toast). */
sealed interface TeleDriveEvent {
    data class OpenMedia(val file: File, val mime: String, val isVideo: Boolean) : TeleDriveEvent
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
) : ViewModel() {

    val authState: StateFlow<TelegramClient.AuthState> = client.authState
    val accountName: StateFlow<String?> = client.accountName
    val channelTitle: StateFlow<String?> = repository.channelTitle
    val progress = repository.progress
    val cacheSize = repository.cacheSize
    val cacheGeneration = repository.cacheGeneration

    /** The merged index; the poll refreshes it every ~12 s while someone is looking. */
    val index: StateFlow<DriveIndex> = repository.pollIndex()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repository.index.value)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _events = MutableSharedFlow<TeleDriveEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun start() {
        viewModelScope.launch { client.start() }
    }

    fun retry() {
        viewModelScope.launch { client.retry() }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { repository.loadIndex(force = true) }
                .onFailure { _error.value = it.message ?: "Could not refresh TeleDrive" }
        }
    }

    fun clearError() {
        _error.value = null
    }

    /** Live entries of the current folder/tab/tag, read from the shared index. */
    fun entries(folder: String, kind: String?, tagId: String?): List<DriveEntry> =
        repository.entries(folder, kind, tagId)

    fun subfolders(folder: String): List<String> = repository.subfolders(folder)

    /** Thumbnail file for a grid tile, downloaded once and cached. */
    suspend fun thumbnail(entry: DriveEntry): File? = repository.downloadThumbnail(entry.id)

    /** Cover for a folder tile: the thumbnail of the first media inside it. */
    suspend fun folderCover(folder: String): File? = repository.downloadFolderCover(folder)

    /** Deletes the downloaded media and thumbnails (never the index or the Telegram files). */
    fun clearCache() {
        viewModelScope.launch { repository.clearCache() }
    }

    /** Downloads the entry (all parts) and asks the screen to open it in the viewer. */
    fun open(entry: DriveEntry) {
        viewModelScope.launch {
            runCatching { repository.downloadFile(entry.id) }
                .onSuccess { file ->
                    val mime = when {
                        entry.mime.startsWith("image/") || entry.mime.startsWith("video/") -> entry.mime
                        entry.kind == "video" -> "video/*"
                        else -> "image/*"
                    }
                    _events.tryEmit(TeleDriveEvent.OpenMedia(file, mime, entry.kind == "video"))
                }
                .onFailure { _events.tryEmit(TeleDriveEvent.Message(it.message ?: "Could not open the file")) }
        }
    }

    fun delete(entry: DriveEntry) {
        viewModelScope.launch {
            runCatching { repository.deleteEntries(listOf(entry.id)) }
                .onFailure { _error.value = it.message ?: "Could not delete the file" }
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
        viewModelScope.launch { client.logout() }
    }
}
