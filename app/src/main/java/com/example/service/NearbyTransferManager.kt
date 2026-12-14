package com.example.service

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.MediaItemEntity
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.repository.MediaRepository
import com.example.domain.FormatUtils
import com.example.domain.StorageManager
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

enum class ShareRole {
    IDLE,
    SEND,
    RECEIVE
}

enum class SharePhase {
    IDLE,
    PICKING_FILES,
    DISCOVERING,
    ADVERTISING,
    CONNECTING,
    AWAITING_ACCEPTANCE,
    TRANSFERRING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class TransferFileItem(
    val uriString: String? = null,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String
)

data class DiscoveredDevice(
    val endpointId: String,
    val deviceName: String
)

data class NearbyTransferUiState(
    val playServicesAvailable: Boolean = true,
    val role: ShareRole = ShareRole.IDLE,
    val phase: SharePhase = SharePhase.IDLE,
    val localDeviceName: String = "",
    val selectedFiles: List<TransferFileItem> = emptyList(),
    val discoveredDevices: List<DiscoveredDevice> = emptyList(),
    val connectedEndpointId: String? = null,
    val connectedPeerName: String? = null,
    val connectionCode: String? = null,
    val incomingFiles: List<TransferFileItem> = emptyList(),
    val currentFileName: String? = null,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val completedFileCount: Int = 0,
    val totalFileCount: Int = 0,
    val errorDetail: String? = null
) {
    val isTransferActive: Boolean
        get() = phase == SharePhase.TRANSFERRING || phase == SharePhase.CONNECTING || phase == SharePhase.AWAITING_ACCEPTANCE

    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (transferredBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            if (phase == SharePhase.COMPLETED) 1f else 0f
        }
}

/**
 * Manages phone-to-phone file streaming using Google Play Services Nearby Connections
 * with Strategy.P2P_POINT_TO_POINT (automatic Wi-Fi Direct / hotspot bandwidth upgrade).
 * Streams files exclusively via Payload.fromFile and buffered FileInputStreams (10 GB+ safe).
 */
class NearbyTransferManager(
    private val context: Context,
    private val repository: MediaRepository,
    private val storageManager: StorageManager
) {

    companion object {
        private const val SERVICE_ID = "com.aistudio.mediasaver.NEARBY_TRANSFER"
        private const val BUFFER_SIZE = 64 * 1024
        private const val MSG_TYPE_MANIFEST = "MANIFEST"
        private const val MSG_TYPE_ACCEPT = "ACCEPT"
        private const val MSG_TYPE_REJECT = "REJECT"
        private const val MSG_TYPE_FILE_HEADER = "FILE_HEADER"
        const val ERROR_RADIO_UNAVAILABLE = "RADIO_ERROR"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        NearbyTransferUiState(playServicesAvailable = checkPlayServices())
    )
    val state: StateFlow<NearbyTransferUiState> = _state.asStateFlow()

    private val connectionsClient: ConnectionsClient? by lazy {
        if (checkPlayServices()) Nearby.getConnectionsClient(context) else null
    }

    // Track per-payload metadata and progress
    private data class PayloadTracker(
        val fileItem: TransferFileItem,
        val dbId: Long,
        var payload: Payload? = null,
        var bytesTransferred: Long = 0L,
        var completed: Boolean = false
    )

    private val payloadTrackers = ConcurrentHashMap<Long, PayloadTracker>()
    private val pendingFileHeaders = ConcurrentHashMap<Long, TransferFileItem>()

    private var transferStartTimeMs: Long = 0L
    private var lastSpeedTickMs: Long = 0L
    private var lastTickBytes: Long = 0L
    private var smoothedSpeed: Long = 0L

    fun checkPlayServices(): Boolean {
        return runCatching {
            GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }

    fun refreshPlayServicesStatus() {
        _state.update { it.copy(playServicesAvailable = checkPlayServices()) }
    }

    /**
     * Resolves file names, sizes, and MIME types from system picker URIs without reading contents.
     */
    fun setSelectedSendFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val items = uris.mapNotNull { uri -> queryUriMetadata(uri) }
            val total = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val deviceName = repository.currentSettings().deviceName
            _state.update {
                it.copy(
                    role = ShareRole.SEND,
                    phase = SharePhase.PICKING_FILES,
                    localDeviceName = deviceName,
                    selectedFiles = items,
                    totalBytes = total,
                    totalFileCount = items.size,
                    completedFileCount = 0,
                    transferredBytes = 0L,
                    errorDetail = null
                )
            }
        }
    }

    /**
     * Starts discovering nearby devices running MediaSaver (Sender mode).
     */
    fun startDiscovery(isRetryAfterRadioError: Boolean = false) {
        if (!ensurePlayServices()) return
        scope.launch {
            val readiness = ShareRadioHelper.checkReadiness(context)
            if (!readiness.isNearbyReady) {
                _state.update {
                    it.copy(
                        role = ShareRole.SEND,
                        phase = SharePhase.FAILED,
                        errorDetail = ERROR_RADIO_UNAVAILABLE
                    )
                }
                return@launch
            }

            val deviceName = repository.currentSettings().deviceName
            val client = connectionsClient ?: return@launch
            client.stopDiscovery()
            client.stopAdvertising()
            delay(if (isRetryAfterRadioError) 700L else 250L)

            _state.update {
                it.copy(
                    role = ShareRole.SEND,
                    phase = SharePhase.DISCOVERING,
                    localDeviceName = deviceName,
                    discoveredDevices = emptyList(),
                    connectedEndpointId = null,
                    connectedPeerName = null,
                    connectionCode = null,
                    errorDetail = null
                )
            }

            val options = DiscoveryOptions.Builder()
                .setStrategy(Strategy.P2P_POINT_TO_POINT)
                .setLowPower(false)
                .build()

            client.startDiscovery(SERVICE_ID, endpointDiscoveryCallback, options)
                .addOnFailureListener { err ->
                    val statusCode = (err as? ApiException)?.statusCode
                    if (statusCode == ConnectionsStatusCodes.STATUS_RADIO_ERROR && !isRetryAfterRadioError) {
                        client.stopAllEndpoints()
                        startDiscovery(isRetryAfterRadioError = true)
                    } else {
                        val friendly = if (statusCode == ConnectionsStatusCodes.STATUS_RADIO_ERROR) {
                            ERROR_RADIO_UNAVAILABLE
                        } else {
                            err.localizedMessage ?: "Discovery failed"
                        }
                        _state.update {
                            it.copy(phase = SharePhase.FAILED, errorDetail = friendly)
                        }
                    }
                }
        }
    }

    /**
     * Requests connection to a discovered receiver device.
     */
    fun connectToReceiver(peer: DiscoveredDevice) {
        if (!ensurePlayServices()) return
        val client = connectionsClient ?: return
        scope.launch {
            val deviceName = repository.currentSettings().deviceName
            client.stopDiscovery()
            _state.update {
                it.copy(
                    phase = SharePhase.CONNECTING,
                    connectedEndpointId = peer.endpointId,
                    connectedPeerName = peer.deviceName,
                    errorDetail = null
                )
            }
            client.requestConnection(deviceName, peer.endpointId, connectionLifecycleCallback)
                .addOnFailureListener { err ->
                    val statusCode = (err as? ApiException)?.statusCode
                    val friendly = if (statusCode == ConnectionsStatusCodes.STATUS_RADIO_ERROR) {
                        ERROR_RADIO_UNAVAILABLE
                    } else {
                        err.localizedMessage ?: "Connection request failed"
                    }
                    _state.update {
                        it.copy(phase = SharePhase.FAILED, errorDetail = friendly)
                    }
                }
        }
    }

    /**
     * Starts advertising this device so a nearby sender can find it (Receiver mode).
     */
    fun startReceiving(isRetryAfterRadioError: Boolean = false) {
        if (!ensurePlayServices()) return
        scope.launch {
            val readiness = ShareRadioHelper.checkReadiness(context)
            if (!readiness.isNearbyReady) {
                _state.update {
                    it.copy(
                        role = ShareRole.RECEIVE,
                        phase = SharePhase.FAILED,
                        errorDetail = ERROR_RADIO_UNAVAILABLE
                    )
                }
                return@launch
            }

            val deviceName = repository.currentSettings().deviceName
            val client = connectionsClient ?: return@launch
            client.stopDiscovery()
            client.stopAdvertising()
            clearTrackers()
            delay(if (isRetryAfterRadioError) 700L else 250L)

            _state.update {
                it.copy(
                    role = ShareRole.RECEIVE,
                    phase = SharePhase.ADVERTISING,
                    localDeviceName = deviceName,
                    incomingFiles = emptyList(),
                    connectedEndpointId = null,
                    connectedPeerName = null,
                    connectionCode = null,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    completedFileCount = 0,
                    totalFileCount = 0,
                    errorDetail = null
                )
            }

            val options = AdvertisingOptions.Builder()
                .setStrategy(Strategy.P2P_POINT_TO_POINT)
                .setLowPower(false)
                .build()

            client.startAdvertising(deviceName, SERVICE_ID, connectionLifecycleCallback, options)
                .addOnFailureListener { err ->
                    val statusCode = (err as? ApiException)?.statusCode
                    if (statusCode == ConnectionsStatusCodes.STATUS_RADIO_ERROR && !isRetryAfterRadioError) {
                        client.stopAllEndpoints()
                        startReceiving(isRetryAfterRadioError = true)
                    } else {
                        val friendly = if (statusCode == ConnectionsStatusCodes.STATUS_RADIO_ERROR) {
                            ERROR_RADIO_UNAVAILABLE
                        } else {
                            err.localizedMessage ?: "Advertising failed"
                        }
                        _state.update {
                            it.copy(phase = SharePhase.FAILED, errorDetail = friendly)
                        }
                    }
                }
        }
    }

    /**
     * Receiver explicitly accepts the incoming files after verifying the 4-digit code & file list.
     */
    fun acceptIncomingTransfer() {
        val endpointId = _state.value.connectedEndpointId ?: return
        val client = connectionsClient ?: return
        transferStartTimeMs = System.currentTimeMillis()
        lastSpeedTickMs = transferStartTimeMs
        lastTickBytes = 0L
        smoothedSpeed = 0L

        _state.update { it.copy(phase = SharePhase.TRANSFERRING) }
        TransferForegroundService.start(context)

        val msg = JSONObject().put("type", MSG_TYPE_ACCEPT).toString()
        client.sendPayload(endpointId, Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
    }

    /**
     * Receiver rejects the incoming files and disconnects cleanly.
     */
    fun rejectIncomingTransfer() {
        val endpointId = _state.value.connectedEndpointId
        val client = connectionsClient
        if (endpointId != null && client != null) {
            val msg = JSONObject().put("type", MSG_TYPE_REJECT).toString()
            client.sendPayload(endpointId, Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
            client.disconnectFromEndpoint(endpointId)
        }
        resetToIdle()
    }

    /**
     * Cancels an active or pending Nearby session.
     */
    fun cancelTransfer() {
        val client = connectionsClient
        val current = _state.value
        client?.stopDiscovery()
        client?.stopAdvertising()
        current.connectedEndpointId?.let { client?.disconnectFromEndpoint(it) }
        client?.stopAllEndpoints()

        scope.launch {
            payloadTrackers.values.forEach { tracker ->
                if (!tracker.completed) {
                    repository.updateStatus(tracker.dbId, TransferStatus.CANCELLED, null)
                }
            }
            clearTrackers()
        }

        _state.update {
            it.copy(
                phase = SharePhase.CANCELLED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L
            )
        }
    }

    /**
     * Retries after a dropped connection or failure.
     */
    fun retry() {
        val current = _state.value
        when (current.role) {
            ShareRole.SEND -> {
                if (current.selectedFiles.isNotEmpty()) {
                    startDiscovery()
                } else {
                    resetToIdle()
                }
            }
            ShareRole.RECEIVE -> startReceiving()
            ShareRole.IDLE -> resetToIdle()
        }
    }

    /**
     * Stops all Nearby endpoints and returns the Share tab to idle.
     */
    fun resetToIdle() {
        connectionsClient?.apply {
            stopDiscovery()
            stopAdvertising()
            stopAllEndpoints()
        }
        clearTrackers()
        _state.value = NearbyTransferUiState(playServicesAvailable = checkPlayServices())
    }

    private fun ensurePlayServices(): Boolean {
        val available = checkPlayServices()
        _state.update { it.copy(playServicesAvailable = available) }
        return available
    }

    private fun clearTrackers() {
        payloadTrackers.clear()
        pendingFileHeaders.clear()
        smoothedSpeed = 0L
        lastTickBytes = 0L
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            _state.update { current ->
                val updated = current.discoveredDevices
                    .filterNot { it.endpointId == endpointId } +
                    DiscoveredDevice(endpointId = endpointId, deviceName = info.endpointName)
                current.copy(discoveredDevices = updated)
            }
        }

        override fun onEndpointLost(endpointId: String) {
            _state.update { current ->
                current.copy(
                    discoveredDevices = current.discoveredDevices.filterNot { it.endpointId == endpointId }
                )
            }
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Establish encrypted Nearby channel so we can exchange the file manifest;
            // no file payloads are ever transmitted until the receiver explicitly taps Accept.
            _state.update {
                it.copy(
                    connectedEndpointId = endpointId,
                    connectedPeerName = info.endpointName,
                    connectionCode = info.authenticationDigits,
                    phase = SharePhase.AWAITING_ACCEPTANCE
                )
            }
            connectionsClient?.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            when (result.status.statusCode) {
                ConnectionsStatusCodes.STATUS_OK -> {
                    connectionsClient?.stopAdvertising()
                    connectionsClient?.stopDiscovery()
                    if (_state.value.role == ShareRole.SEND) {
                        sendManifest(endpointId)
                    }
                }
                ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                    _state.update {
                        it.copy(phase = SharePhase.CANCELLED, errorDetail = "Rejected")
                    }
                }
                else -> {
                    markFailed("Connection failed (${result.status.statusCode})")
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            val current = _state.value
            if (current.phase == SharePhase.TRANSFERRING ||
                current.phase == SharePhase.AWAITING_ACCEPTANCE ||
                current.phase == SharePhase.CONNECTING
            ) {
                markFailed("Connection lost")
            }
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val text = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                    handleControlMessage(endpointId, text)
                }
                Payload.Type.FILE -> {
                    val fileMeta = pendingFileHeaders.remove(payload.id) ?: TransferFileItem(
                        name = "received_${payload.id}.bin",
                        sizeBytes = -1L,
                        mimeType = "application/octet-stream"
                    )
                    scope.launch {
                        val dbId = repository.insert(
                            MediaItemEntity(
                                fileName = fileMeta.name,
                                peerName = _state.value.connectedPeerName,
                                mimeType = fileMeta.mimeType,
                                mediaKind = FormatUtils.inferMediaKind(fileMeta.mimeType, fileMeta.name),
                                direction = TransferDirection.NEARBY_RECEIVE,
                                status = TransferStatus.RUNNING,
                                totalBytes = fileMeta.sizeBytes
                            )
                        )
                        payloadTrackers[payload.id] = PayloadTracker(
                            fileItem = fileMeta,
                            dbId = dbId,
                            payload = payload
                        )
                        _state.update { it.copy(currentFileName = fileMeta.name) }
                    }
                }
                else -> Unit
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val tracker = payloadTrackers[update.payloadId] ?: return
            when (update.status) {
                PayloadTransferUpdate.Status.IN_PROGRESS -> {
                    tracker.bytesTransferred = update.bytesTransferred
                    updateAggregateTransferMetrics(tracker, update)
                }
                PayloadTransferUpdate.Status.SUCCESS -> {
                    tracker.bytesTransferred = if (update.totalBytes > 0L) {
                        update.totalBytes
                    } else {
                        tracker.fileItem.sizeBytes.coerceAtLeast(update.bytesTransferred)
                    }
                    if (_state.value.role == ShareRole.RECEIVE) {
                        saveReceivedFileStream(tracker)
                    } else {
                        tracker.completed = true
                        scope.launch {
                            repository.updateProgress(
                                id = tracker.dbId,
                                transferredBytes = tracker.bytesTransferred,
                                totalBytes = tracker.bytesTransferred,
                                speedBytesPerSec = 0L,
                                etaSeconds = 0L,
                                status = TransferStatus.COMPLETED
                            )
                            checkAllFilesCompleted()
                        }
                    }
                }
                PayloadTransferUpdate.Status.FAILURE -> {
                    scope.launch {
                        repository.updateStatus(tracker.dbId, TransferStatus.FAILED, "Transfer failed")
                    }
                    markFailed("File transfer failed")
                }
                PayloadTransferUpdate.Status.CANCELED -> {
                    scope.launch {
                        repository.updateStatus(tracker.dbId, TransferStatus.CANCELLED, null)
                    }
                }
            }
        }
    }

    private fun handleControlMessage(endpointId: String, rawJson: String) {
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        when (json.optString("type")) {
            MSG_TYPE_MANIFEST -> {
                val arr = json.optJSONArray("files") ?: JSONArray()
                val incoming = mutableListOf<TransferFileItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    incoming.add(
                        TransferFileItem(
                            name = obj.optString("name", "file_$i"),
                            sizeBytes = obj.optLong("size", 0L),
                            mimeType = obj.optString("mime", "application/octet-stream")
                        )
                    )
                }
                val total = incoming.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                _state.update {
                    it.copy(
                        incomingFiles = incoming,
                        totalBytes = total,
                        totalFileCount = incoming.size,
                        completedFileCount = 0,
                        phase = SharePhase.AWAITING_ACCEPTANCE
                    )
                }
            }
            MSG_TYPE_ACCEPT -> {
                if (_state.value.role == ShareRole.SEND) {
                    beginSendingFiles(endpointId)
                }
            }
            MSG_TYPE_REJECT -> {
                connectionsClient?.disconnectFromEndpoint(endpointId)
                _state.update {
                    it.copy(phase = SharePhase.CANCELLED, errorDetail = "Rejected by receiver")
                }
            }
            MSG_TYPE_FILE_HEADER -> {
                val payloadId = json.optLong("payloadId", -1L)
                if (payloadId != -1L) {
                    pendingFileHeaders[payloadId] = TransferFileItem(
                        name = json.optString("name", "received_file"),
                        sizeBytes = json.optLong("size", -1L),
                        mimeType = json.optString("mime", "application/octet-stream")
                    )
                }
            }
        }
    }

    private fun sendManifest(endpointId: String) {
        val files = _state.value.selectedFiles
        val arr = JSONArray()
        files.forEach { file ->
            arr.put(
                JSONObject()
                    .put("name", file.name)
                    .put("size", file.sizeBytes)
                    .put("mime", file.mimeType)
            )
        }
        val payloadJson = JSONObject()
            .put("type", MSG_TYPE_MANIFEST)
            .put("files", arr)
            .toString()

        connectionsClient?.sendPayload(
            endpointId,
            Payload.fromBytes(payloadJson.toByteArray(Charsets.UTF_8))
        )
    }

    private fun beginSendingFiles(endpointId: String) {
        val client = connectionsClient ?: return
        val files = _state.value.selectedFiles
        val peerName = _state.value.connectedPeerName
        transferStartTimeMs = System.currentTimeMillis()
        lastSpeedTickMs = transferStartTimeMs
        lastTickBytes = 0L
        smoothedSpeed = 0L

        _state.update {
            it.copy(
                phase = SharePhase.TRANSFERRING,
                completedFileCount = 0,
                totalFileCount = files.size,
                transferredBytes = 0L
            )
        }
        TransferForegroundService.start(context)

        scope.launch {
            for (fileItem in files) {
                if (_state.value.phase != SharePhase.TRANSFERRING) break
                val uriStr = fileItem.uriString ?: continue
                val pfd = runCatching {
                    context.contentResolver.openFileDescriptor(Uri.parse(uriStr), "r")
                }.getOrNull()

                if (pfd == null) {
                    markFailed("Unable to open ${fileItem.name}")
                    return@launch
                }

                // Stream directly from ParcelFileDescriptor — never loads file into memory
                val filePayload = Payload.fromFile(pfd)
                val dbId = repository.insert(
                    MediaItemEntity(
                        fileName = fileItem.name,
                        peerName = peerName,
                        mimeType = fileItem.mimeType,
                        mediaKind = FormatUtils.inferMediaKind(fileItem.mimeType, fileItem.name),
                        direction = TransferDirection.NEARBY_SEND,
                        status = TransferStatus.RUNNING,
                        totalBytes = fileItem.sizeBytes,
                        localUri = uriStr
                    )
                )

                payloadTrackers[filePayload.id] = PayloadTracker(
                    fileItem = fileItem,
                    dbId = dbId,
                    payload = filePayload
                )

                // Send lightweight JSON header mapping payloadId -> filename/size/mime
                val headerJson = JSONObject()
                    .put("type", MSG_TYPE_FILE_HEADER)
                    .put("payloadId", filePayload.id)
                    .put("name", fileItem.name)
                    .put("size", fileItem.sizeBytes)
                    .put("mime", fileItem.mimeType)
                    .toString()

                _state.update { it.copy(currentFileName = fileItem.name) }
                client.sendPayload(endpointId, Payload.fromBytes(headerJson.toByteArray(Charsets.UTF_8)))
                client.sendPayload(endpointId, filePayload)
            }
        }
    }

    /**
     * Streams a completed Nearby Payload.File directly into Downloads/MediaSaver using a 64 KB buffer.
     * Supports 10 GB+ files without loading contents into memory.
     */
    private fun saveReceivedFileStream(tracker: PayloadTracker) {
        scope.launch {
            try {
                val settings = repository.currentSettings()
                val filePayload = tracker.payload?.asFile()
                val pfd = filePayload?.asParcelFileDescriptor()
                if (pfd == null) {
                    repository.updateStatus(tracker.dbId, TransferStatus.FAILED, "Missing file stream")
                    markFailed("Failed to read incoming file")
                    return@launch
                }

                val target = storageManager.prepareTarget(
                    fileName = tracker.fileItem.name,
                    mimeType = tracker.fileItem.mimeType,
                    existingUri = null,
                    existingPath = null,
                    customTreeUri = settings.downloadFolderUri
                )

                var copied = 0L
                val buffer = ByteArray(BUFFER_SIZE)
                pfd.use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).use { input ->
                        storageManager.openOutputStream(target.uriString, append = false).use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                copied += read
                            }
                            output.flush()
                        }
                    }
                }

                // Clean up Nearby temporary cache file immediately to free disk space
                @Suppress("DEPRECATION")
                runCatching { filePayload.asJavaFile()?.delete() }

                storageManager.finalizeTarget(target.uriString, target.displayPath, tracker.fileItem.mimeType)
                repository.updateStorageLocation(tracker.dbId, target.uriString, target.displayPath)
                repository.updateProgress(
                    id = tracker.dbId,
                    transferredBytes = copied,
                    totalBytes = copied,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    status = TransferStatus.COMPLETED
                )
                tracker.completed = true
                checkAllFilesCompleted()
            } catch (e: Exception) {
                repository.updateStatus(tracker.dbId, TransferStatus.FAILED, e.localizedMessage)
                markFailed("Failed saving ${tracker.fileItem.name}")
            }
        }
    }

    private fun updateAggregateTransferMetrics(
        tracker: PayloadTracker,
        update: PayloadTransferUpdate
    ) {
        val now = System.currentTimeMillis()
        val elapsedMs = now - lastSpeedTickMs
        if (elapsedMs < 400L) return

        val totalTransferred = payloadTrackers.values.sumOf { it.bytesTransferred }
        val deltaBytes = (totalTransferred - lastTickBytes).coerceAtLeast(0L)
        val instantSpeed = (deltaBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
        smoothedSpeed = if (smoothedSpeed == 0L) {
            instantSpeed
        } else {
            (smoothedSpeed * 7L + instantSpeed * 3L) / 10L
        }

        val totalBytes = _state.value.totalBytes.coerceAtLeast(totalTransferred)
        val remaining = (totalBytes - totalTransferred).coerceAtLeast(0L)
        val eta = if (smoothedSpeed > 0L) remaining / smoothedSpeed else -1L

        lastSpeedTickMs = now
        lastTickBytes = totalTransferred

        _state.update {
            it.copy(
                currentFileName = tracker.fileItem.name,
                transferredBytes = totalTransferred,
                totalBytes = totalBytes,
                speedBytesPerSec = smoothedSpeed,
                etaSeconds = eta
            )
        }

        scope.launch {
            val fileTotal = update.totalBytes.takeIf { it > 0L } ?: tracker.fileItem.sizeBytes
            val fileRemaining = (fileTotal - update.bytesTransferred).coerceAtLeast(0L)
            val fileEta = if (fileTotal > 0L && smoothedSpeed > 0L) fileRemaining / smoothedSpeed else -1L
            repository.updateProgress(
                id = tracker.dbId,
                transferredBytes = update.bytesTransferred,
                totalBytes = fileTotal,
                speedBytesPerSec = smoothedSpeed,
                etaSeconds = fileEta,
                status = TransferStatus.RUNNING
            )
        }
    }

    private fun checkAllFilesCompleted() {
        val completedCount = payloadTrackers.values.count { it.completed }
        val expectedCount = _state.value.totalFileCount
        val totalTransferred = payloadTrackers.values.sumOf { it.bytesTransferred }

        if (expectedCount > 0 && completedCount >= expectedCount) {
            _state.update {
                it.copy(
                    phase = SharePhase.COMPLETED,
                    completedFileCount = completedCount,
                    transferredBytes = it.totalBytes.coerceAtLeast(totalTransferred),
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L
                )
            }
            connectionsClient?.stopAllEndpoints()
        } else {
            _state.update {
                it.copy(
                    completedFileCount = completedCount,
                    transferredBytes = totalTransferred
                )
            }
        }
    }

    private fun markFailed(reason: String) {
        scope.launch {
            payloadTrackers.values.forEach { tracker ->
                if (!tracker.completed) {
                    repository.updateStatus(tracker.dbId, TransferStatus.FAILED, reason)
                }
            }
        }
        connectionsClient?.stopAllEndpoints()
        _state.update {
            it.copy(
                phase = SharePhase.FAILED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L,
                errorDetail = reason
            )
        }
    }

    private fun queryUriMetadata(uri: Uri): TransferFileItem? {
        var name = "file_${System.currentTimeMillis()}"
        var size = -1L
        val mime = context.contentResolver.getType(uri)

        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }

        if (size < 0L) {
            size = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
            }.getOrDefault(0L)
        }

        val resolvedMime = mime ?: FormatUtils.inferMimeFromExtension(name)
        return TransferFileItem(
            uriString = uri.toString(),
            name = FormatUtils.sanitizeFileName(name),
            sizeBytes = size.coerceAtLeast(0L),
            mimeType = resolvedMime
        )
    }
}
