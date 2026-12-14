package com.vgallery.app.ui.gallery

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.gallery.AUTOPLAY_DEFAULT_SECONDS
import com.vgallery.app.data.gallery.DeviceAlbum
import com.vgallery.app.data.gallery.DeviceGalleryRepository
import com.vgallery.app.data.gallery.DevicePhotoRow
import com.vgallery.app.data.gallery.HomeTab
import com.vgallery.app.data.gallery.TagFolder
import com.vgallery.app.data.gallery.TrashedItem
import com.vgallery.app.data.gallery.decodeTagFolders
import com.vgallery.app.data.gallery.encodeTagFolders
import com.vgallery.app.data.gallery.groupIntoAlbums
import com.vgallery.app.data.gallery.inTab
import com.vgallery.app.data.gallery.isTagAlbumKey
import com.vgallery.app.data.gallery.sortAlbumsForHome
import com.vgallery.app.data.gallery.sortDevicePhotos
import com.vgallery.app.data.gallery.tagAlbumKey
import com.vgallery.app.data.gallery.tagIdFromAlbumKey
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.data.preferences.SortOrder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Home card for a non-empty app-only tag folder. */
data class TagAlbumCard(
    val tag: TagFolder,
    val count: Int,
    val coverUri: Uri?,
)

data class DeviceGalleryUiState(
    val albums: List<DeviceAlbum> = emptyList(),
    val photos: List<DevicePhotoRow> = emptyList(),
    /** null = album list; non-null = inside one device folder or a tag. */
    val selectedAlbum: String? = null,
    val selectedTab: HomeTab = HomeTab.PHOTOS,
    val isLoading: Boolean = true,
    val hasPermission: Boolean = false,
    val totalCount: Int = 0,
    val newFolders: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    val searchQuery: String = "",
    val groupSimilarFolders: Boolean = false,
    val autoplaySeconds: Int = AUTOPLAY_DEFAULT_SECONDS,
    val allTags: List<TagFolder> = emptyList(),
    val tagAlbums: List<TagAlbumCard> = emptyList(),
    val tagMemberFolders: List<DeviceAlbum> = emptyList(),
)

@HiltViewModel
class DeviceGalleryViewModel @Inject constructor(
    private val repository: DeviceGalleryRepository,
    private val preferences: AppPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DeviceGalleryUiState())
    val uiState: StateFlow<DeviceGalleryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferences.settings.collect { settings ->
                _uiState.update {
                    it.copy(
                        groupSimilarFolders = settings.groupSimilarFolders,
                        autoplaySeconds = settings.autoAdvanceDelaySeconds,
                    )
                }
            }
        }
        viewModelScope.launch {
            preferences.tagFoldersJson.collect { json ->
                val tags = decodeTagFolders(json)
                _uiState.update { state ->
                    derive(state.copy(allTags = tags), repository.cachedSnapshot())
                }
            }
        }
    }

    fun requiredPermissions(): Array<String> = repository.requiredPermissions()

    fun refresh(hasPermission: Boolean) {
        _uiState.update { it.copy(hasPermission = hasPermission) }
        if (!hasPermission) {
            _uiState.update { it.copy(isLoading = false, albums = emptyList(), photos = emptyList()) }
            return
        }
        loadAlbums()
    }

    fun loadAlbums() {
        val keepVisible = _uiState.value.albums.isNotEmpty() || repository.cachedSnapshot().isNotEmpty()
        _uiState.update { it.copy(isLoading = !keepVisible, isRefreshing = false) }
        viewModelScope.launch { reload() }
    }

    fun pullRefresh() {
        val state = _uiState.value
        if (state.isLoading || state.isRefreshing || !state.hasPermission) return
        _uiState.update { it.copy(isRefreshing = true) }
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        val rows = repository.loadAllPhotos(fresh = true)
        val newFolders = repository.newFolderNames()
        _uiState.update { state ->
            derive(
                state.copy(
                    isLoading = false,
                    isRefreshing = false,
                    hasPermission = repository.hasPermission(),
                    newFolders = newFolders,
                ),
                rows,
            )
        }
        refreshAnimatedFlags()
    }

    private suspend fun refreshAnimatedFlags() {
        val snapshot = repository.cachedSnapshot()
        if (snapshot.isEmpty()) return
        val refreshed = repository.sniffAnimatedWebps(snapshot)
        if (refreshed === snapshot) return
        // Regrouping the whole library is CPU work: keep it off the main thread.
        val next = withContext(Dispatchers.Default) { derive(_uiState.value, refreshed) }
        _uiState.value = next
    }

    private fun derive(state: DeviceGalleryUiState, rows: List<DevicePhotoRow>): DeviceGalleryUiState {
        val tabRows = rows.filter { it.inTab(state.selectedTab) }
        val albums = sortAlbumsForHome(groupIntoAlbums(tabRows), state.newFolders)
        val selected = state.selectedAlbum
        val tagCards = state.allTags.mapNotNull { tag ->
            val matching = rowsInTag(tag, tabRows)
            if (matching.isEmpty()) return@mapNotNull null
            TagAlbumCard(
                tag = tag,
                count = matching.size,
                coverUri = matching.maxByOrNull { it.dateModified }?.uri,
            )
        }
        val photos: List<DevicePhotoRow>
        val tagMemberFolders: List<DeviceAlbum>
        when {
            selected == null -> {
                photos = emptyList()
                tagMemberFolders = emptyList()
            }
            isTagAlbumKey(selected) -> {
                val tag = state.allTags.find { it.id == tagIdFromAlbumKey(selected) }
                val folderSet = tag?.folderNames?.map { it.ifBlank { "Unknown" } }?.toSet().orEmpty()
                // Folder-tagged albums show as folders inside the tag — not flattened files.
                tagMemberFolders = albums.filter { it.name in folderSet }
                // Only individually tagged media that are not already covered by a tagged folder.
                val loose = if (tag == null) {
                    emptyList()
                } else {
                    tabRows.filter { row ->
                        row.uri.toString() in tag.mediaUris &&
                            row.bucketName.ifBlank { "Unknown" } !in folderSet
                    }
                }
                photos = sortDevicePhotos(loose, SortOrder.NAME_ASC)
            }
            else -> {
                photos = sortDevicePhotos(
                    tabRows.filter { row ->
                        row.bucketName.ifBlank { "Unknown" } == selected ||
                            selected == DeviceGalleryRepository.ALL_PHOTOS_ALBUM
                    },
                    SortOrder.NAME_ASC,
                )
                tagMemberFolders = emptyList()
            }
        }
        return state.copy(
            albums = albums,
            totalCount = albums.sumOf { it.count },
            photos = photos,
            tagAlbums = tagCards,
            tagMemberFolders = tagMemberFolders,
        )
    }

    private fun rowsInTag(tag: TagFolder, tabRows: List<DevicePhotoRow>): List<DevicePhotoRow> {
        if (tag.isEmpty) return emptyList()
        val folders = tag.folderNames.map { it.ifBlank { "Unknown" } }.toSet()
        return tabRows.filter { row ->
            row.uri.toString() in tag.mediaUris ||
                row.bucketName.ifBlank { "Unknown" } in folders
        }
    }

    fun openAlbum(name: String?) {
        if (name == null) {
            _uiState.update {
                derive(
                    it.copy(
                        selectedAlbum = null,
                        photos = emptyList(),
                        searchQuery = "",
                        tagMemberFolders = emptyList(),
                    ),
                    repository.cachedSnapshot(),
                )
            }
            return
        }
        val instant = _uiState.value.albums.isNotEmpty() || _uiState.value.tagAlbums.isNotEmpty()
        val openingRealFolder = !isTagAlbumKey(name)
        _uiState.update {
            it.copy(
                selectedAlbum = name,
                isLoading = !instant,
                searchQuery = "",
                newFolders = if (openingRealFolder) it.newFolders - name else it.newFolders,
            )
        }
        viewModelScope.launch {
            if (openingRealFolder) repository.markFolderOpened(name)
            val rows = repository.loadAllPhotos(fresh = false)
            // Grouping and sorting the library is CPU work: keep it off the main thread.
            val next = withContext(Dispatchers.Default) {
                derive(_uiState.value.copy(isLoading = false), rows)
            }
            _uiState.value = next
        }
    }

    fun openTag(tagId: String) = openAlbum(tagAlbumKey(tagId))

    fun addSelectionToTag(
        tagId: String,
        mediaUris: Collection<String> = emptyList(),
        folderNames: Collection<String> = emptyList(),
    ) {
        if (mediaUris.isEmpty() && folderNames.isEmpty()) return
        viewModelScope.launch {
            val list = decodeTagFolders(preferences.tagFoldersJson.first()).map { tag ->
                if (tag.id != tagId) {
                    tag
                } else {
                    tag.copy(
                        mediaUris = tag.mediaUris + mediaUris,
                        folderNames = tag.folderNames + folderNames.map { it.ifBlank { "Unknown" } },
                    )
                }
            }
            preferences.setTagFoldersJson(encodeTagFolders(list))
        }
    }

    fun selectTab(tab: HomeTab) {
        if (_uiState.value.selectedTab == tab) return
        _uiState.update {
            derive(
                it.copy(selectedTab = tab, selectedAlbum = null, searchQuery = ""),
                repository.cachedSnapshot(),
            )
        }
    }

    fun backToAlbums() = openAlbum(null)

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun visiblePhotos(photos: List<DevicePhotoRow>, query: String): List<DevicePhotoRow> =
        if (query.isBlank()) photos
        else photos.filter { it.name.contains(query.trim(), ignoreCase = true) }

    fun refreshAfterDelete() {
        viewModelScope.launch { reload() }
    }

    fun moveToTrash(rows: List<DevicePhotoRow>, onDone: (Boolean, String) -> Unit) {
        if (rows.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val items = rows.map {
                TrashedItem(it.uri.toString(), it.name, it.mimeType, now)
            }
            val ok = repository.trashMedia(items)
            reload()
            val label = if (rows.size > 1) "Moved ${rows.size} items to trash" else "Moved to trash"
            onDone(ok, if (ok) label else "Couldn't move to trash")
        }
    }

    fun photosInFolders(names: Set<String>): List<DevicePhotoRow> {
        if (names.isEmpty()) return emptyList()
        val normalized = names.map { it.ifBlank { "Unknown" } }.toSet()
        val tab = _uiState.value.selectedTab
        return repository.cachedSnapshot()
            .filter { it.bucketName.ifBlank { "Unknown" } in normalized && it.inTab(tab) }
    }
}
