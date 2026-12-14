package com.example.service

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.OpenableColumns
import com.example.data.local.MediaItemEntity
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.repository.MediaRepository
import com.example.domain.FormatUtils
import com.example.domain.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Zapya-style Fast Wi-Fi / Hotspot TCP socket streaming transfer engine.
 * - Zero Google Play Services radio errors (works purely over local Wi-Fi or Phone Hotspot).
 * - Auto-discovers nearby phones on the same Wi-Fi/Hotspot via UDP broadcast + supports direct IP connect.
 * - Streams ANY file type (video of any length, music, APKs, archives, 10 GB+) with 256 KB buffers.
 */
class WifiDirectTransferManager(
    private val context: Context,
    private val repository: MediaRepository,
    private val storageManager: StorageManager
) {

    companion object {
        private const val DISCOVERY_PORT = 49153
        private const val DEFAULT_TCP_PORT = 49152
        private const val BUFFER_SIZE = 256 * 1024 // 256 KB for maximum local Wi-Fi throughput
        private const val SOCKET_BUFFER_SIZE = 512 * 1024
        private const val MAGIC_HEADER = "MSVR1"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(NearbyTransferUiState(playServicesAvailable = true))
    val state: StateFlow<NearbyTransferUiState> = _state.asStateFlow()

    private val _localHostAddress = MutableStateFlow<String?>(null)
    val localHostAddress: StateFlow<String?> = _localHostAddress.asStateFlow()

    private val _localPort = MutableStateFlow(DEFAULT_TCP_PORT)
    val localPort: StateFlow<Int> = _localPort.asStateFlow()

    private var activeJob: Job? = null
    private var beaconJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var activeSocket: Socket? = null
    private var udpSocket: DatagramSocket? = null

    private val discoveredMap = ConcurrentHashMap<String, Pair<DiscoveredDevice, Long>>()

    @Volatile
    private var receiverDecision: Boolean? = null

    @Volatile
    private var cancelledFlag: Boolean = false

    fun setSelectedSendFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val items = uris.mapNotNull { queryUriMetadata(it) }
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
     * Listens for UDP beacons broadcast by MediaSaver receivers on the same Wi-Fi or Hotspot.
     */
    fun startDiscovery() {
        stopActiveSockets()
        cancelledFlag = false
        discoveredMap.clear()

        activeJob = scope.launch {
            val deviceName = repository.currentSettings().deviceName
            val ip = ShareRadioHelper.findLocalLanOrHotspotIp()
            _localHostAddress.value = ip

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

            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = runCatching {
                wifiManager?.createMulticastLock("mediasaver_udp_discovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1000
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                udpSocket = socket

                val buf = ByteArray(1024)
                while (isActive && _state.value.phase == SharePhase.DISCOVERING) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                        val senderIp = packet.address.hostAddress ?: continue
                        if (senderIp == ip) continue
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                        if (json.optString("app") != "MediaSaver") continue

                        val peerName = json.optString("name", senderIp)
                        val tcpPort = json.optInt("port", DEFAULT_TCP_PORT)
                        val endpointKey = "$senderIp:$tcpPort"

                        discoveredMap[endpointKey] = Pair(
                            DiscoveredDevice(endpointId = endpointKey, deviceName = peerName),
                            System.currentTimeMillis()
                        )
                    } catch (_: SocketTimeoutException) {
                        // Refresh list and prune stale peers
                    }

                    val now = System.currentTimeMillis()
                    discoveredMap.entries.removeIf { now - it.value.second > 5000L }
                    val list = discoveredMap.values.map { it.first }
                    _state.update { it.copy(discoveredDevices = list) }
                }
            } catch (_: CancellationException) {
                // Normal cancellation
            } catch (e: Exception) {
                if (!cancelledFlag && _state.value.phase == SharePhase.DISCOVERING) {
                    // Even if UDP bind fails on a restricted device, keep screen in DISCOVERING so manual IP connect works!
                    _state.update { it.copy(errorDetail = null) }
                }
            } finally {
                runCatching { udpSocket?.close() }
                udpSocket = null
                runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
            }
        }
    }

    /**
     * Connects to a discovered peer (endpointId = "ip:port") or manually typed IP.
     */
    fun connectToPeer(hostAndPort: String, displayName: String? = null) {
        val cleaned = hostAndPort.trim()
        if (cleaned.isEmpty()) return
        val host = cleaned.substringBefore(':')
        val port = cleaned.substringAfter(':', DEFAULT_TCP_PORT.toString())
            .toIntOrNull() ?: DEFAULT_TCP_PORT

        stopActiveSockets()
        cancelledFlag = false

        activeJob = scope.launch {
            val files = _state.value.selectedFiles
            if (files.isEmpty()) return@launch
            val senderName = repository.currentSettings().deviceName

            _state.update {
                it.copy(
                    role = ShareRole.SEND,
                    phase = SharePhase.CONNECTING,
                    connectedEndpointId = "$host:$port",
                    connectedPeerName = displayName ?: host,
                    errorDetail = null
                )
            }

            var currentDbId = -1L
            try {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.sendBufferSize = SOCKET_BUFFER_SIZE
                socket.receiveBufferSize = SOCKET_BUFFER_SIZE
                socket.connect(InetSocketAddress(host, port), 8000)
                activeSocket = socket

                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE))
                val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 16 * 1024))

                // 1. Send protocol header + manifest
                output.writeUTF(MAGIC_HEADER)
                val filesArray = JSONArray()
                files.forEach { file ->
                    filesArray.put(
                        JSONObject()
                            .put("name", file.name)
                            .put("size", file.sizeBytes)
                            .put("mime", file.mimeType)
                    )
                }
                val manifest = JSONObject()
                    .put("deviceName", senderName)
                    .put("files", filesArray)
                    .toString()
                output.writeUTF(manifest)
                output.flush()

                // 2. Read receiver info & 4-digit pairing PIN
                val waitJson = JSONObject(input.readUTF())
                val receiverName = waitJson.optString("deviceName", displayName ?: host)
                val pin = waitJson.optString("pin", "----")

                _state.update {
                    it.copy(
                        connectedPeerName = receiverName,
                        connectionCode = pin,
                        phase = SharePhase.AWAITING_ACCEPTANCE
                    )
                }

                // 3. Wait for receiver Accept/Reject decision
                val decision = input.readUTF()
                if (decision != "ACCEPT") {
                    _state.update {
                        it.copy(phase = SharePhase.CANCELLED, errorDetail = "Rejected by receiver")
                    }
                    return@launch
                }

                // 4. Stream all files sequentially at full local Wi-Fi speed
                val totalBatchBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                _state.update {
                    it.copy(
                        phase = SharePhase.TRANSFERRING,
                        totalBytes = totalBatchBytes,
                        transferredBytes = 0L,
                        completedFileCount = 0,
                        totalFileCount = files.size
                    )
                }
                TransferForegroundService.start(context)

                val buffer = ByteArray(BUFFER_SIZE)
                var batchTransferred = 0L
                var lastTickMs = System.currentTimeMillis()
                var lastTickBytes = 0L
                var smoothedSpeed = 0L

                files.forEachIndexed { index, fileItem ->
                    if (cancelledFlag || !isActive) throw CancellationException()

                    val uriStr = fileItem.uriString
                        ?: throw IllegalStateException("Missing file URI for ${fileItem.name}")

                    currentDbId = repository.insert(
                        MediaItemEntity(
                            fileName = fileItem.name,
                            peerName = receiverName,
                            mimeType = fileItem.mimeType,
                            mediaKind = FormatUtils.inferMediaKind(fileItem.mimeType, fileItem.name),
                            direction = TransferDirection.NEARBY_SEND,
                            status = TransferStatus.RUNNING,
                            totalBytes = fileItem.sizeBytes,
                            localUri = uriStr
                        )
                    )

                    _state.update { it.copy(currentFileName = fileItem.name) }

                    // Resolve exact readable byte length for framing
                    val exactLength = resolveReadableLength(Uri.parse(uriStr), fileItem.sizeBytes)
                    output.writeInt(index)
                    output.writeLong(exactLength)

                    var fileSent = 0L
                    context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { fileIn ->
                        while (fileSent < exactLength) {
                            if (cancelledFlag || !isActive) throw CancellationException()
                            val toRead = minOf(buffer.size.toLong(), exactLength - fileSent).toInt()
                            val read = fileIn.read(buffer, 0, toRead)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            fileSent += read
                            batchTransferred += read

                            val now = System.currentTimeMillis()
                            val elapsedMs = now - lastTickMs
                            if (elapsedMs >= 400L) {
                                val delta = (batchTransferred - lastTickBytes).coerceAtLeast(0L)
                                val instant = (delta * 1000L) / elapsedMs.coerceAtLeast(1L)
                                smoothedSpeed = if (smoothedSpeed == 0L) {
                                    instant
                                } else {
                                    (smoothedSpeed * 7L + instant * 3L) / 10L
                                }
                                val rem = (totalBatchBytes - batchTransferred).coerceAtLeast(0L)
                                val eta = if (smoothedSpeed > 0L) rem / smoothedSpeed else -1L
                                lastTickMs = now
                                lastTickBytes = batchTransferred

                                _state.update {
                                    it.copy(
                                        transferredBytes = batchTransferred,
                                        totalBytes = totalBatchBytes.coerceAtLeast(batchTransferred),
                                        speedBytesPerSec = smoothedSpeed,
                                        etaSeconds = eta
                                    )
                                }
                                repository.updateProgress(
                                    id = currentDbId,
                                    transferredBytes = fileSent,
                                    totalBytes = exactLength,
                                    speedBytesPerSec = smoothedSpeed,
                                    etaSeconds = if (smoothedSpeed > 0L) {
                                        (exactLength - fileSent).coerceAtLeast(0L) / smoothedSpeed
                                    } else -1L,
                                    status = TransferStatus.RUNNING
                                )
                            }
                        }
                    } ?: throw IllegalStateException("Cannot open ${fileItem.name}")

                    output.flush()

                    // Wait for receiver ACK per file to ensure everything flushed to storage
                    val ack = input.readUTF()
                    if (ack != "OK") {
                        throw IllegalStateException("Receiver failed saving ${fileItem.name}")
                    }

                    repository.updateProgress(
                        id = currentDbId,
                        transferredBytes = fileSent,
                        totalBytes = fileSent,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        status = TransferStatus.COMPLETED
                    )
                    currentDbId = -1L

                    _state.update {
                        it.copy(
                            completedFileCount = index + 1,
                            transferredBytes = batchTransferred
                        )
                    }
                }

                _state.update {
                    it.copy(
                        phase = SharePhase.COMPLETED,
                        completedFileCount = files.size,
                        transferredBytes = totalBatchBytes.coerceAtLeast(batchTransferred),
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L
                    )
                }
            } catch (_: CancellationException) {
                if (currentDbId != -1L) {
                    repository.updateStatus(currentDbId, TransferStatus.CANCELLED, null)
                }
                _state.update { it.copy(phase = SharePhase.CANCELLED, speedBytesPerSec = 0L, etaSeconds = -1L) }
            } catch (e: Exception) {
                if (currentDbId != -1L) {
                    repository.updateStatus(currentDbId, TransferStatus.FAILED, e.localizedMessage)
                }
                if (!cancelledFlag) {
                    _state.update {
                        it.copy(
                            phase = SharePhase.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            errorDetail = e.localizedMessage ?: "Connection lost"
                        )
                    }
                }
            } finally {
                stopActiveSockets()
            }
        }
    }

    /**
     * Starts local TCP receiver server + UDP discovery beacon (Zapya Receive mode).
     */
    fun startReceiving() {
        stopActiveSockets()
        cancelledFlag = false
        receiverDecision = null

        activeJob = scope.launch {
            val deviceName = repository.currentSettings().deviceName
            val localIp = ShareRadioHelper.findLocalLanOrHotspotIp()
            _localHostAddress.value = localIp

            val server = openServerSocket()
            if (server == null) {
                _state.update {
                    it.copy(
                        role = ShareRole.RECEIVE,
                        phase = SharePhase.FAILED,
                        errorDetail = "Could not start local transfer server"
                    )
                }
                return@launch
            }
            serverSocket = server
            val boundPort = server.localPort
            _localPort.value = boundPort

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

            // Start UDP beacon so senders on same Wi-Fi/Hotspot discover this phone automatically
            startUdpBeacon(deviceName, boundPort)

            var currentDbId = -1L
            try {
                val client = server.accept()
                beaconJob?.cancel()
                activeSocket = client
                client.tcpNoDelay = true
                client.sendBufferSize = SOCKET_BUFFER_SIZE
                client.receiveBufferSize = SOCKET_BUFFER_SIZE

                val input = DataInputStream(BufferedInputStream(client.getInputStream(), BUFFER_SIZE))
                val output = DataOutputStream(BufferedOutputStream(client.getOutputStream(), 16 * 1024))

                val magic = input.readUTF()
                if (magic != MAGIC_HEADER) {
                    throw IllegalStateException("Incompatible sender protocol")
                }

                val manifestJson = JSONObject(input.readUTF())
                val senderName = manifestJson.optString("deviceName", client.inetAddress.hostAddress ?: "Phone")
                val filesArr = manifestJson.optJSONArray("files") ?: JSONArray()
                val incoming = mutableListOf<TransferFileItem>()
                for (i in 0 until filesArr.length()) {
                    val obj = filesArr.optJSONObject(i) ?: continue
                    incoming.add(
                        TransferFileItem(
                            name = FormatUtils.sanitizeFileName(obj.optString("name", "file_$i")),
                            sizeBytes = obj.optLong("size", 0L),
                            mimeType = obj.optString("mime", "application/octet-stream")
                        )
                    )
                }

                val totalBatchBytes = incoming.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                val pin = Random.nextInt(1000, 10000).toString()

                // Send receiver name & 4-digit PIN back to sender
                val waitMsg = JSONObject()
                    .put("deviceName", deviceName)
                    .put("pin", pin)
                    .toString()
                output.writeUTF(waitMsg)
                output.flush()

                _state.update {
                    it.copy(
                        connectedPeerName = senderName,
                        connectionCode = pin,
                        incomingFiles = incoming,
                        totalBytes = totalBatchBytes,
                        totalFileCount = incoming.size,
                        phase = SharePhase.AWAITING_ACCEPTANCE
                    )
                }

                // Wait for user to tap Accept or Reject in UI
                while (isActive && receiverDecision == null && !cancelledFlag) {
                    delay(120L)
                }

                if (cancelledFlag || receiverDecision != true) {
                    runCatching {
                        output.writeUTF("REJECT")
                        output.flush()
                    }
                    _state.update { it.copy(phase = SharePhase.CANCELLED) }
                    return@launch
                }

                output.writeUTF("ACCEPT")
                output.flush()

                _state.update {
                    it.copy(
                        phase = SharePhase.TRANSFERRING,
                        transferredBytes = 0L,
                        completedFileCount = 0
                    )
                }
                TransferForegroundService.start(context)

                val settings = repository.currentSettings()
                val buffer = ByteArray(BUFFER_SIZE)
                var batchReceived = 0L
                var lastTickMs = System.currentTimeMillis()
                var lastTickBytes = 0L
                var smoothedSpeed = 0L

                for (i in incoming.indices) {
                    if (cancelledFlag || !isActive) throw CancellationException()

                    val fileIndex = input.readInt()
                    val fileSize = input.readLong()
                    val meta = incoming.getOrElse(fileIndex) { incoming[i] }

                    val target = storageManager.prepareTarget(
                        fileName = meta.name,
                        mimeType = meta.mimeType,
                        existingUri = null,
                        existingPath = null,
                        customTreeUri = settings.downloadFolderUri
                    )

                    currentDbId = repository.insert(
                        MediaItemEntity(
                            fileName = meta.name,
                            peerName = senderName,
                            mimeType = meta.mimeType,
                            mediaKind = FormatUtils.inferMediaKind(meta.mimeType, meta.name),
                            direction = TransferDirection.NEARBY_RECEIVE,
                            status = TransferStatus.RUNNING,
                            totalBytes = fileSize,
                            localUri = target.uriString,
                            localPath = target.displayPath
                        )
                    )

                    _state.update { it.copy(currentFileName = meta.name) }

                    var fileReceived = 0L
                    storageManager.openOutputStream(target.uriString, append = false).use { fileOut ->
                        while (fileReceived < fileSize) {
                            if (cancelledFlag || !isActive) throw CancellationException()
                            val toRead = minOf(buffer.size.toLong(), fileSize - fileReceived).toInt()
                            val read = input.read(buffer, 0, toRead)
                            if (read == -1) throw IllegalStateException("Connection dropped mid-file")
                            fileOut.write(buffer, 0, read)
                            fileReceived += read
                            batchReceived += read

                            val now = System.currentTimeMillis()
                            val elapsedMs = now - lastTickMs
                            if (elapsedMs >= 400L) {
                                val delta = (batchReceived - lastTickBytes).coerceAtLeast(0L)
                                val instant = (delta * 1000L) / elapsedMs.coerceAtLeast(1L)
                                smoothedSpeed = if (smoothedSpeed == 0L) {
                                    instant
                                } else {
                                    (smoothedSpeed * 7L + instant * 3L) / 10L
                                }
                                val rem = (totalBatchBytes - batchReceived).coerceAtLeast(0L)
                                val eta = if (smoothedSpeed > 0L) rem / smoothedSpeed else -1L
                                lastTickMs = now
                                lastTickBytes = batchReceived

                                _state.update {
                                    it.copy(
                                        transferredBytes = batchReceived,
                                        totalBytes = totalBatchBytes.coerceAtLeast(batchReceived),
                                        speedBytesPerSec = smoothedSpeed,
                                        etaSeconds = eta
                                    )
                                }
                                repository.updateProgress(
                                    id = currentDbId,
                                    transferredBytes = fileReceived,
                                    totalBytes = fileSize,
                                    speedBytesPerSec = smoothedSpeed,
                                    etaSeconds = if (smoothedSpeed > 0L) {
                                        (fileSize - fileReceived).coerceAtLeast(0L) / smoothedSpeed
                                    } else -1L,
                                    status = TransferStatus.RUNNING
                                )
                            }
                        }
                        fileOut.flush()
                    }

                    storageManager.finalizeTarget(target.uriString, target.displayPath, meta.mimeType)
                    repository.updateProgress(
                        id = currentDbId,
                        transferredBytes = fileReceived,
                        totalBytes = fileReceived,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        status = TransferStatus.COMPLETED
                    )
                    currentDbId = -1L

                    output.writeUTF("OK")
                    output.flush()

                    _state.update {
                        it.copy(
                            completedFileCount = i + 1,
                            transferredBytes = batchReceived
                        )
                    }
                }

                _state.update {
                    it.copy(
                        phase = SharePhase.COMPLETED,
                        completedFileCount = incoming.size,
                        transferredBytes = totalBatchBytes.coerceAtLeast(batchReceived),
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L
                    )
                }
            } catch (_: CancellationException) {
                if (currentDbId != -1L) {
                    repository.updateStatus(currentDbId, TransferStatus.CANCELLED, null)
                }
                _state.update { it.copy(phase = SharePhase.CANCELLED, speedBytesPerSec = 0L, etaSeconds = -1L) }
            } catch (e: Exception) {
                if (currentDbId != -1L) {
                    repository.updateStatus(currentDbId, TransferStatus.FAILED, e.localizedMessage)
                }
                if (!cancelledFlag) {
                    _state.update {
                        it.copy(
                            phase = SharePhase.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = -1L,
                            errorDetail = e.localizedMessage ?: "Transfer failed"
                        )
                    }
                }
            } finally {
                stopActiveSockets()
            }
        }
    }

    fun acceptIncomingTransfer() {
        receiverDecision = true
    }

    fun rejectIncomingTransfer() {
        receiverDecision = false
        cancelledFlag = true
        stopActiveSockets()
        resetToIdle()
    }

    fun cancelTransfer() {
        cancelledFlag = true
        receiverDecision = false
        stopActiveSockets()
        _state.update {
            it.copy(
                phase = SharePhase.CANCELLED,
                speedBytesPerSec = 0L,
                etaSeconds = -1L
            )
        }
    }

    fun retry() {
        when (_state.value.role) {
            ShareRole.SEND -> {
                if (_state.value.selectedFiles.isNotEmpty()) startDiscovery() else resetToIdle()
            }
            ShareRole.RECEIVE -> startReceiving()
            ShareRole.IDLE -> resetToIdle()
        }
    }

    fun resetToIdle() {
        cancelledFlag = true
        receiverDecision = null
        stopActiveSockets()
        _state.value = NearbyTransferUiState(playServicesAvailable = true)
    }

    private fun startUdpBeacon(deviceName: String, tcpPort: Int) {
        beaconJob?.cancel()
        beaconJob = scope.launch {
            val payload = JSONObject()
                .put("app", "MediaSaver")
                .put("name", deviceName)
                .put("port", tcpPort)
                .toString()
                .toByteArray(Charsets.UTF_8)

            val socket = runCatching {
                DatagramSocket().apply { broadcast = true }
            }.getOrNull() ?: return@launch

            try {
                while (isActive && _state.value.phase == SharePhase.ADVERTISING) {
                    _localHostAddress.value = ShareRadioHelper.findLocalLanOrHotspotIp()
                    val targets = ShareRadioHelper.findBroadcastAddresses()
                    for (addrStr in targets) {
                        runCatching {
                            val addr = InetAddress.getByName(addrStr)
                            val packet = DatagramPacket(payload, payload.size, addr, DISCOVERY_PORT)
                            socket.send(packet)
                        }
                    }
                    delay(1200L)
                }
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    private fun openServerSocket(): ServerSocket? {
        return runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(DEFAULT_TCP_PORT))
            }
        }.getOrElse {
            runCatching { ServerSocket(0) }.getOrNull()
        }
    }

    private fun stopActiveSockets() {
        beaconJob?.cancel()
        beaconJob = null
        activeJob?.cancel()
        activeJob = null
        runCatching { activeSocket?.close() }
        activeSocket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { udpSocket?.close() }
        udpSocket = null
    }

    private fun resolveReadableLength(uri: Uri, fallback: Long): Long {
        if (fallback > 0L) return fallback
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        }.getOrDefault(0L)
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
            size = resolveReadableLength(uri, 0L)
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
