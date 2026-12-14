package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.service.DiscoveredDevice
import com.example.service.NearbyTransferManager
import com.example.service.NearbyTransferUiState
import kotlinx.coroutines.flow.StateFlow

/**
 * ViewModel for the Share tab orchestrating Google Nearby Connections transfers.
 */
class ShareViewModel(
    private val nearbyManager: NearbyTransferManager
) : ViewModel() {

    val uiState: StateFlow<NearbyTransferUiState> = nearbyManager.state

    fun refreshPlayServicesStatus() = nearbyManager.refreshPlayServicesStatus()

    fun onFilesSelected(uris: List<Uri>) {
        nearbyManager.setSelectedSendFiles(uris)
    }

    fun startDiscovery() = nearbyManager.startDiscovery()

    fun connectToReceiver(peer: DiscoveredDevice) = nearbyManager.connectToReceiver(peer)

    fun startReceiving() = nearbyManager.startReceiving()

    fun acceptIncoming() = nearbyManager.acceptIncomingTransfer()

    fun rejectIncoming() = nearbyManager.rejectIncomingTransfer()

    fun cancelTransfer() = nearbyManager.cancelTransfer()

    fun retry() = nearbyManager.retry()

    fun resetToIdle() = nearbyManager.resetToIdle()

    companion object {
        fun factory(manager: NearbyTransferManager): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ShareViewModel(manager) as T
                }
            }
    }
}
