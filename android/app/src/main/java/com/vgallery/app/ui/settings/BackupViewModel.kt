package com.vgallery.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.backup.AppBackup
import com.vgallery.app.data.preferences.AppPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val preferences: AppPreferences,
) : ViewModel() {

    suspend fun exportBackupJson(): String = AppBackup.exportJson(preferences)

    suspend fun importBackupJson(json: String): Boolean = AppBackup.importJson(preferences, json)
}