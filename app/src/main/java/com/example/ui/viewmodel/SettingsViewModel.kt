package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.AppThemeStyle
import com.example.data.preferences.UserSettings
import com.example.data.repository.MediaRepository
import com.example.service.DownloadEngine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel for the Settings screen managing theme, folder picker, Wi-Fi only,
 * parallel download limit (1..3), device name, and history clearing.
 */
class SettingsViewModel(
    private val repository: MediaRepository,
    private val downloadEngine: DownloadEngine
) : ViewModel() {

    val settings: StateFlow<UserSettings> = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UserSettings()
    )

    fun setThemeStyle(style: AppThemeStyle) {
        viewModelScope.launch { repository.setThemeStyle(style) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { repository.setWifiOnlyDownloads(enabled) }
    }

    fun setMaxParallelDownloads(count: Int) {
        viewModelScope.launch {
            repository.setMaxParallelDownloads(count)
            downloadEngine.pumpQueue()
        }
    }

    fun setDownloadFolder(uriString: String?, label: String?) {
        viewModelScope.launch { repository.setDownloadFolder(uriString, label) }
    }

    fun setDeviceName(name: String) {
        viewModelScope.launch { repository.setDeviceName(name) }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    companion object {
        fun factory(
            repository: MediaRepository,
            downloadEngine: DownloadEngine
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(repository, downloadEngine) as T
            }
        }
    }
}
