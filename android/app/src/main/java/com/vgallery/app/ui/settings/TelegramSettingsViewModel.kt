package com.vgallery.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.preferences.AppPreferences
import com.vgallery.app.data.telegram.TeleDriveRepository
import com.vgallery.app.data.telegram.TelegramClient
import com.vgallery.app.data.telegram.TelegramSecretCipher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The Telegram section of Settings: the api credentials (api_hash protected by the Keystore
 * cipher), the phone → code → password login, the account status and sign-out.
 */
@HiltViewModel
class TelegramSettingsViewModel @Inject constructor(
    private val preferences: AppPreferences,
    private val client: TelegramClient,
    private val cipher: TelegramSecretCipher,
    private val repository: TeleDriveRepository,
) : ViewModel() {

    val authState: StateFlow<TelegramClient.AuthState> = client.authState
    val accountName: StateFlow<String?> = client.accountName
    val channelTitle: StateFlow<String?> = repository.channelTitle
    val cacheSize: StateFlow<Long> = repository.cacheSize
    val indexWarning: StateFlow<String?> = repository.indexWarning

    val apiId: StateFlow<String> = preferences.telegramApiId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val hasApiHash: StateFlow<Boolean> = preferences.telegramApiHashEncrypted
        .map { it.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    init {
        viewModelScope.launch { client.start() }
    }

    fun clearError() {
        _actionError.value = null
    }

    /** Saves api_id/api_hash (hash only when a new one was typed) and (re)starts TDLib. */
    fun saveCredentials(apiId: String, apiHash: String) {
        viewModelScope.launch {
            val id = apiId.trim()
            if (id.toIntOrNull() == null || id.toInt() <= 0) {
                _actionError.value = "api_id must be the number my.telegram.org shows."
                return@launch
            }
            val hash = apiHash.trim().lowercase()
            if (hash.isNotEmpty() && !API_HASH.matches(hash)) {
                _actionError.value = "api_hash must be the 32-character hex code from my.telegram.org."
                return@launch
            }
            val storedId = preferences.telegramApiId.first()
            val storedEncrypted = preferences.telegramApiHashEncrypted.first()
            val storedHash = cipher.decrypt(storedEncrypted)
            val nextEncrypted = if (hash.isEmpty()) storedEncrypted else cipher.encrypt(hash)
            if (nextEncrypted.isNullOrBlank()) {
                _actionError.value = "This device could not protect api_hash. Try again."
                return@launch
            }
            preferences.updateTelegramApiId(id)
            preferences.updateTelegramApiHashEncrypted(nextEncrypted)
            val changed = id != storedId || (hash.isNotEmpty() && hash != storedHash)
            if (changed) client.restart() else client.start()
        }
    }

    fun sendPhone(phone: String) {
        if (phone.isBlank()) return
        viewModelScope.launch {
            runCatching { client.sendPhoneNumber(phone) }
                .onFailure { _actionError.value = it.message ?: "Could not send the login code." }
        }
    }

    /**
     * Asks TDLib for a QR login link. Once it answers, [authState] is
     * [TelegramClient.AuthState.WaitOtherDevice] and the link refreshes by itself.
     */
    fun requestQrLogin() {
        viewModelScope.launch {
            runCatching { client.requestQrCodeLogin() }
                .onFailure { _actionError.value = it.message ?: "Could not start QR login." }
        }
    }

    fun submitCode(code: String) {
        if (code.isBlank()) return
        viewModelScope.launch {
            runCatching { client.submitCode(code) }
                .onFailure { _actionError.value = it.message ?: "Could not sign in." }
        }
    }

    fun submitPassword(password: String) {
        if (password.isEmpty()) return
        viewModelScope.launch {
            runCatching { client.submitPassword(password) }
                .onFailure { _actionError.value = it.message ?: "Could not sign in." }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            runCatching { client.logout() }
                .onFailure { _actionError.value = it.message ?: "Could not sign out of Telegram." }
        }
    }

    /** Deletes downloaded TeleDrive media and thumbnails; the index and Telegram files stay. */
    fun clearCache() {
        viewModelScope.launch { repository.clearCache() }
    }

    fun retry() {
        viewModelScope.launch { client.retry() }
    }

    private companion object {
        val API_HASH = Regex("[0-9a-f]{32}")
    }
}
