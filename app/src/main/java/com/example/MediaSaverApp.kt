package com.example

import android.app.Application
import com.example.data.local.AppDatabase
import com.example.data.preferences.SettingsStore
import com.example.data.repository.MediaRepository
import com.example.domain.DirectLinkChecker
import com.example.domain.StorageManager
import com.example.service.DownloadEngine
import com.example.service.NearbyTransferManager
import com.example.service.WifiDirectTransferManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point wiring manual dependency injection (Room, OkHttp, Nearby, Fast Wi-Fi).
 */
class MediaSaverApp : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var repository: MediaRepository
        private set
    lateinit var linkChecker: DirectLinkChecker
        private set
    lateinit var storageManager: StorageManager
        private set
    lateinit var downloadEngine: DownloadEngine
        private set
    lateinit var nearbyTransferManager: NearbyTransferManager
        private set
    lateinit var wifiDirectTransferManager: WifiDirectTransferManager
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.create(this)
        settingsStore = SettingsStore(this)
        repository = MediaRepository(database.mediaItemDao(), settingsStore)
        linkChecker = DirectLinkChecker(this)
        storageManager = StorageManager(this)
        downloadEngine = DownloadEngine(this, repository, storageManager, linkChecker)
        nearbyTransferManager = NearbyTransferManager(this, repository, storageManager)
        wifiDirectTransferManager = WifiDirectTransferManager(this, repository, storageManager)

        appScope.launch {
            repository.recoverInterruptedOnStartup()
        }
    }
}
