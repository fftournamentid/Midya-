package com.example.data.repository

import com.example.data.local.MediaItemDao
import com.example.data.local.MediaItemEntity
import com.example.data.local.MediaKind
import com.example.data.local.TransferStatus
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.AppThemeStyle
import com.example.data.preferences.SettingsStore
import com.example.data.preferences.UserSettings
import kotlinx.coroutines.flow.Flow

/**
 * Single source of truth for media transfer history and user preferences.
 */
class MediaRepository(
    private val dao: MediaItemDao,
    private val settingsStore: SettingsStore
) {
    val activeItems: Flow<List<MediaItemEntity>> = dao.observeActive()
    val musicItems: Flow<List<MediaItemEntity>> = dao.observeHistoryByKind(MediaKind.AUDIO)
    val videoItems: Flow<List<MediaItemEntity>> = dao.observeHistoryByKind(MediaKind.VIDEO)
    val fileItems: Flow<List<MediaItemEntity>> = dao.observeHistoryByKind(MediaKind.OTHER)
    val allItems: Flow<List<MediaItemEntity>> = dao.observeAll()
    val settings: Flow<UserSettings> = settingsStore.settingsFlow

    suspend fun currentSettings(): UserSettings = settingsStore.current()

    suspend fun getById(id: Long): MediaItemEntity? = dao.getById(id)

    suspend fun getQueuedDownloads(): List<MediaItemEntity> = dao.getQueuedDownloads()

    suspend fun insert(item: MediaItemEntity): Long = dao.insert(item)

    suspend fun update(item: MediaItemEntity) = dao.update(item)

    suspend fun updateProgress(
        id: Long,
        transferredBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        status: TransferStatus
    ) {
        dao.updateProgress(
            id = id,
            transferredBytes = transferredBytes,
            totalBytes = totalBytes,
            speedBytesPerSec = speedBytesPerSec,
            etaSeconds = etaSeconds,
            status = status
        )
    }

    suspend fun updateStatus(
        id: Long,
        status: TransferStatus,
        errorMessage: String? = null
    ) {
        dao.updateStatus(id = id, status = status, errorMessage = errorMessage)
    }

    suspend fun updateStorageLocation(id: Long, localUri: String?, localPath: String?) {
        dao.updateStorageLocation(id = id, localUri = localUri, localPath = localPath)
    }

    suspend fun deleteItem(id: Long) {
        dao.deleteById(id)
    }

    suspend fun clearHistory() {
        dao.clearFinishedHistory()
    }

    suspend fun recoverInterruptedOnStartup() {
        dao.pauseInterruptedDownloads()
        dao.failInterruptedNearbyTransfers()
    }

    suspend fun setThemeStyle(style: AppThemeStyle) = settingsStore.setThemeStyle(style)
    suspend fun setThemeMode(mode: AppThemeMode) = settingsStore.setThemeMode(mode)
    suspend fun setWifiOnlyDownloads(enabled: Boolean) = settingsStore.setWifiOnlyDownloads(enabled)
    suspend fun setMaxParallelDownloads(count: Int) = settingsStore.setMaxParallelDownloads(count)
    suspend fun setDownloadFolder(uri: String?, label: String?) =
        settingsStore.setDownloadFolder(uri, label)
    suspend fun setDeviceName(name: String) = settingsStore.setDeviceName(name)
}
