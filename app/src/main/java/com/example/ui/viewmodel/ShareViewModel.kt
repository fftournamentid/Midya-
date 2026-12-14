package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.service.DiscoveredDevice
import com.example.service.NearbyTransferManager
import com.example.service.NearbyTransferUiState
import com.example.service.RadioReadiness
import com.example.service.ShareRadioHelper
import com.example.service.WifiDirectTransferManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * Two local transfer engines:
 * - FAST_WIFI: Zapya-style direct TCP socket streaming over same Wi-Fi or Phone Hotspot (no radio errors).
 * - NEARBY: Google Play Services Nearby Connections (Bluetooth + automatic Wi-Fi Direct upgrade).
 */
enum class ShareEngineMode {
    FAST_WIFI,
    NEARBY
}

/**
 * ViewModel for the Share tab orchestrating both Fast Wi-Fi/Hotspot and Nearby Connections transfers.
 */
class ShareViewModel(
    private val nearbyManager: NearbyTransferManager,
    private val wifiManager: WifiDirectTransferManager
) : ViewModel() {

    private val _engineMode = MutableStateFlow(ShareEngineMode.FAST_WIFI)
    val engineMode: StateFlow<ShareEngineMode> = _engineMode.asStateFlow()

    private val _radioReadiness = MutableStateFlow(RadioReadiness())
    val radioReadiness: StateFlow<RadioReadiness> = _radioReadiness.asStateFlow()

    val localHostAddress: StateFlow<String?> = wifiManager.localHostAddress
    val localPort: StateFlow<Int> = wifiManager.localPort

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<NearbyTransferUiState> = _engineMode
        .flatMapLatest { mode ->
            when (mode) {
                ShareEngineMode.FAST_WIFI -> wifiManager.state
                ShareEngineMode.NEARBY -> nearbyManager.state
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = NearbyTransferUiState()
        )

    fun refreshStatus(context: Context) {
        nearbyManager.refreshPlayServicesStatus()
        _radioReadiness.value = ShareRadioHelper.checkReadiness(context)
    }

    fun selectEngineMode(mode: ShareEngineMode) {
        if (_engineMode.value == mode) return
        // Cleanly stop any idle/failed/discovering session before switching engines
        if (!uiState.value.isTransferActive) {
            nearbyManager.resetToIdle()
            wifiManager.resetToIdle()
            _engineMode.value = mode
        }
    }

    /**
     * Switches directly to Fast Wi-Fi/Hotspot mode (e.g., if Nearby hit a radio error)
     * while preserving any already-picked files!
     */
    fun switchToFastWifiAndContinue() {
        val currentState = nearbyManager.state.value
        val previousRole = currentState.role
        val pickedUris = currentState.selectedFiles.mapNotNull { it.uriString?.let(Uri::parse) }
        nearbyManager.resetToIdle()
        _engineMode.value = ShareEngineMode.FAST_WIFI
        when {
            previousRole == com.example.service.ShareRole.SEND && pickedUris.isNotEmpty() -> {
                wifiManager.setSelectedSendFiles(pickedUris)
                wifiManager.startDiscovery()
            }
            previousRole == com.example.service.ShareRole.RECEIVE -> {
                wifiManager.startReceiving()
            }
        }
    }

    fun onFilesSelected(uris: List<Uri>) {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.setSelectedSendFiles(uris)
            ShareEngineMode.NEARBY -> nearbyManager.setSelectedSendFiles(uris)
        }
    }

    fun startDiscovery() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.startDiscovery()
            ShareEngineMode.NEARBY -> nearbyManager.startDiscovery()
        }
    }

    fun connectToReceiver(peer: DiscoveredDevice) {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.connectToPeer(peer.endpointId, peer.deviceName)
            ShareEngineMode.NEARBY -> nearbyManager.connectToReceiver(peer)
        }
    }

    fun connectByIpAddress(ipAddress: String) {
        if (_engineMode.value == ShareEngineMode.FAST_WIFI) {
            wifiManager.connectToPeer(ipAddress)
        }
    }

    fun startReceiving() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.startReceiving()
            ShareEngineMode.NEARBY -> nearbyManager.startReceiving()
        }
    }

    fun acceptIncoming() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.acceptIncomingTransfer()
            ShareEngineMode.NEARBY -> nearbyManager.acceptIncomingTransfer()
        }
    }

    fun rejectIncoming() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.rejectIncomingTransfer()
            ShareEngineMode.NEARBY -> nearbyManager.rejectIncomingTransfer()
        }
    }

    fun cancelTransfer() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.cancelTransfer()
            ShareEngineMode.NEARBY -> nearbyManager.cancelTransfer()
        }
    }

    fun retry() {
        when (_engineMode.value) {
            ShareEngineMode.FAST_WIFI -> wifiManager.retry()
            ShareEngineMode.NEARBY -> nearbyManager.retry()
        }
    }

    fun resetToIdle() {
        nearbyManager.resetToIdle()
        wifiManager.resetToIdle()
    }

    companion object {
        fun factory(
            nearbyManager: NearbyTransferManager,
            wifiManager: WifiDirectTransferManager
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ShareViewModel(nearbyManager, wifiManager) as T
            }
        }
    }
}
