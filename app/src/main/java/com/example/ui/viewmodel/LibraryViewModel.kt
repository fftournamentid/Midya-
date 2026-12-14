package com.example.ui.viewmodel

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.MediaItemEntity
import com.example.data.local.TransferDirection
import com.example.data.repository.MediaRepository
import com.example.domain.StorageManager
import com.example.service.DownloadEngine
import com.example.service.NearbyTransferManager
import com.example.service.WifiDirectTransferManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val activeItems: List<MediaItemEntity> = emptyList(),
    val musicItems: List<MediaItemEntity> = emptyList(),
    val videoItems: List<MediaItemEntity> = emptyList(),
    val fileItems: List<MediaItemEntity> = emptyList()
)

/**
 * ViewModel for the Library tab exposing Active transfers, Music, Video, and Files from Room.
 */
class LibraryViewModel(
    private val repository: MediaRepository,
    private val downloadEngine: DownloadEngine,
    private val nearbyManager: NearbyTransferManager,
    private val wifiManager: WifiDirectTransferManager,
    private val storageManager: StorageManager
) : ViewModel() {

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.activeItems,
        repository.musicItems,
        repository.videoItems,
        repository.fileItems
    ) { active, music, video, files ->
        LibraryUiState(
            activeItems = active,
            musicItems = music,
            videoItems = video,
            fileItems = files
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = LibraryUiState()
    )

    fun pauseItem(item: MediaItemEntity) {
        if (item.direction == TransferDirection.DOWNLOAD) {
            downloadEngine.pause(item.id)
        }
    }

    fun resumeItem(item: MediaItemEntity) {
        if (item.direction == TransferDirection.DOWNLOAD) {
            downloadEngine.resume(item.id)
        }
    }

    fun cancelItem(item: MediaItemEntity) {
        if (item.direction == TransferDirection.DOWNLOAD) {
            downloadEngine.cancel(item.id)
        } else {
            nearbyManager.cancelTransfer()
            wifiManager.cancelTransfer()
        }
    }

    fun retryItem(item: MediaItemEntity) {
        if (item.direction == TransferDirection.DOWNLOAD) {
            downloadEngine.retry(item.id)
        }
    }

    fun deleteItem(item: MediaItemEntity, deleteUnderlyingFile: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            if (deleteUnderlyingFile && item.direction != TransferDirection.NEARBY_SEND) {
                storageManager.deleteFile(item.localUri, item.localPath)
            }
            repository.deleteItem(item.id)
        }
    }

    fun buildOpenIntent(item: MediaItemEntity): Intent? =
        storageManager.buildOpenIntent(item.localUri, item.localPath, item.mimeType)

    fun buildShareIntent(item: MediaItemEntity): Intent? =
        storageManager.buildShareIntent(item.localUri, item.localPath, item.mimeType)

    companion object {
        fun factory(
            repository: MediaRepository,
            downloadEngine: DownloadEngine,
            nearbyManager: NearbyTransferManager,
            wifiManager: WifiDirectTransferManager,
            storageManager: StorageManager
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LibraryViewModel(
                    repository,
                    downloadEngine,
                    nearbyManager,
                    wifiManager,
                    storageManager
                ) as T
            }
        }
    }
}
