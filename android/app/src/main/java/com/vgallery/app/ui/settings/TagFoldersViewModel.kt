package com.vgallery.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.gallery.TagFolder
import com.vgallery.app.data.gallery.decodeTagFolders
import com.vgallery.app.data.gallery.encodeTagFolders
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TagFoldersViewModel @Inject constructor(
    private val preferences: AppPreferences,
) : ViewModel() {

    val tags: StateFlow<List<TagFolder>> = preferences.tagFoldersJson
        .map { decodeTagFolders(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun createTag(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val list = decodeTagFolders(preferences.tagFoldersJson.first()).toMutableList()
            if (list.any { it.name.equals(trimmed, ignoreCase = true) }) return@launch
            list.add(0, TagFolder(name = trimmed))
            preferences.setTagFoldersJson(encodeTagFolders(list))
        }
    }

    fun renameTag(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val list = decodeTagFolders(preferences.tagFoldersJson.first())
            if (list.any { it.id != id && it.name.equals(trimmed, ignoreCase = true) }) return@launch
            preferences.setTagFoldersJson(
                encodeTagFolders(list.map { tag ->
                    if (tag.id == id) tag.copy(name = trimmed) else tag
                }),
            )
        }
    }

    fun deleteTag(id: String) {
        viewModelScope.launch {
            val list = decodeTagFolders(preferences.tagFoldersJson.first()).filterNot { it.id == id }
            preferences.setTagFoldersJson(encodeTagFolders(list))
        }
    }
}
