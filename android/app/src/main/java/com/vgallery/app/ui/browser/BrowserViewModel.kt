package com.vgallery.app.ui.browser

import android.net.Uri
import android.webkit.URLUtil
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vgallery.app.data.download.DownloadRepository
import com.vgallery.app.data.download.DownloadRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class BrowserUiState(
    val addressBar: String = BrowserViewModel.DEFAULT_HOME_URL,
    val pageTitle: String = "",
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isLoading: Boolean = false,
    val loadProgress: Int = 0,
    val desktopSite: Boolean = false,
    val downloadQueuedMessage: String? = null,
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    fun onAddressBarChange(value: String) {
        _uiState.update { it.copy(addressBar = value) }
    }

    fun resolveLoadUrl(): String = normalizeUrl(_uiState.value.addressBar)

    fun onAddressCommitted(url: String?) {
        val display = url?.takeIf { it.isNotBlank() } ?: return
        _uiState.update { it.copy(addressBar = display) }
    }

    fun onTitleChanged(title: String?) {
        _uiState.update { it.copy(pageTitle = title.orEmpty()) }
    }

    fun onLoadingChanged(loading: Boolean) {
        _uiState.update {
            it.copy(
                isLoading = loading,
                loadProgress = if (loading) it.loadProgress.coerceAtLeast(1) else 0,
            )
        }
    }

    fun onProgressChanged(progress: Int) {
        _uiState.update {
            it.copy(
                isLoading = progress < 100,
                loadProgress = progress.coerceIn(0, 100),
            )
        }
    }

    fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {
        _uiState.update { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    fun setDesktopSite(enabled: Boolean) {
        _uiState.update { it.copy(desktopSite = enabled) }
    }

    fun currentPageUrl(): String = _uiState.value.addressBar

    fun onDownloadRequestedWithCookies(
        url: String,
        suggestedFileName: String?,
        mimeType: String?,
        userAgent: String?,
        contentDisposition: String?,
        cookies: String?,
    ) {
        val fileName = suggestedFileName?.takeIf { it.isNotBlank() }
            ?: URLUtil.guessFileName(url, contentDisposition, mimeType)
        downloadRepository.enqueue(
            DownloadRequest(
                url = url,
                fileName = fileName,
                mimeType = mimeType,
                userAgent = userAgent,
                cookies = cookies,
            ),
        )
        _uiState.update {
            it.copy(downloadQueuedMessage = "Download added")
        }
    }

    fun clearDownloadQueuedMessage() {
        _uiState.update { it.copy(downloadQueuedMessage = null) }
    }

    companion object {
        const val DEFAULT_HOME_URL = "https://duckduckgo.com/"

        fun normalizeUrl(input: String): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return DEFAULT_HOME_URL
            if (trimmed.contains(' ') && !trimmed.contains("://")) {
                val query = Uri.encode(trimmed)
                return "https://duckduckgo.com/?q=$query"
            }
            return if (trimmed.contains("://")) trimmed else "https://$trimmed"
        }

        fun desktopUserAgent(mobileDefault: String): String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun userAgentFor(webViewDefault: String, desktopSite: Boolean): String =
            if (desktopSite) desktopUserAgent(webViewDefault) else webViewDefault
    }
}