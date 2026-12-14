package com.example.service

import android.content.Context
import com.example.data.local.MediaItemEntity
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.repository.MediaRepository
import com.example.domain.DirectFileCandidate
import com.example.domain.DirectLinkChecker
import com.example.domain.StorageManager
import com.example.domain.UrlValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * OkHttp download engine supporting HTTP Range resume, parallel download limits (1..3),
 * Wi-Fi only enforcement, and streaming directly to storage (safe for 10 GB+ files).
 */
class DownloadEngine(
    private val context: Context,
    private val repository: MediaRepository,
    private val storageManager: StorageManager,
    private val linkChecker: DirectLinkChecker
) {

    companion object {
        const val ERROR_WIFI_REQUIRED = "WIFI_REQUIRED"
        const val ERROR_NO_INTERNET = "NO_INTERNET"
        const val ERROR_BLOCKED_SOURCE = "BLOCKED_SOURCE"
        const val ERROR_SERVER = "SERVER_ERROR"
        const val ERROR_STORAGE = "STORAGE_ERROR"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_UPDATE_INTERVAL_MS = 500L
        private const val MAX_AUTO_RETRIES = 2
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val schedulerMutex = Mutex()

    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val activeCalls = ConcurrentHashMap<Long, Call>()
    private val pauseRequestedIds = ConcurrentHashMap.newKeySet<Long>()
    private val cancelRequestedIds = ConcurrentHashMap.newKeySet<Long>()

    /**
     * Inserts a new download record into Room and starts/queues it via the foreground service.
     */
    suspend fun enqueue(candidate: DirectFileCandidate): Long {
        val entity = MediaItemEntity(
            fileName = candidate.fileName,
            sourceUrl = candidate.url,
            mimeType = candidate.mimeType,
            mediaKind = candidate.mediaKind,
            direction = TransferDirection.DOWNLOAD,
            status = TransferStatus.QUEUED,
            totalBytes = candidate.sizeBytes,
            transferredBytes = 0L
        )
        val id = repository.insert(entity)
        TransferForegroundService.start(context)
        pumpQueue()
        return id
    }

    /**
     * Pauses a running or queued download while preserving partially downloaded bytes.
     */
    fun pause(itemId: Long) {
        scope.launch {
            pauseRequestedIds.add(itemId)
            activeCalls.remove(itemId)?.cancel()
            activeJobs.remove(itemId)?.cancel()
            repository.updateStatus(itemId, TransferStatus.PAUSED, null)
            pumpQueue()
        }
    }

    /**
     * Resumes a paused download from its saved byte offset using HTTP Range requests.
     */
    fun resume(itemId: Long) {
        scope.launch {
            pauseRequestedIds.remove(itemId)
            cancelRequestedIds.remove(itemId)
            val existing = repository.getById(itemId) ?: return@launch
            if (existing.direction != TransferDirection.DOWNLOAD) return@launch
            repository.updateStatus(itemId, TransferStatus.QUEUED, null)
            TransferForegroundService.start(context)
            pumpQueue()
        }
    }

    /**
     * Retries a failed or cancelled download from its existing partial file (or from scratch).
     */
    fun retry(itemId: Long) {
        resume(itemId)
    }

    /**
     * Cancels a download and deletes its partial file.
     */
    fun cancel(itemId: Long) {
        scope.launch {
            cancelRequestedIds.add(itemId)
            pauseRequestedIds.remove(itemId)
            activeCalls.remove(itemId)?.cancel()
            activeJobs.remove(itemId)?.cancel()
            val item = repository.getById(itemId)
            if (item != null) {
                storageManager.deleteFile(item.localUri, item.localPath)
                repository.updateStatus(itemId, TransferStatus.CANCELLED, null)
            }
            pumpQueue()
        }
    }

    /**
     * Cancels all active downloads (e.g., from notification Cancel action).
     */
    fun cancelAllActive() {
        scope.launch {
            val runningIds = activeJobs.keys.toList()
            runningIds.forEach { id ->
                pauseRequestedIds.add(id)
                activeCalls.remove(id)?.cancel()
                activeJobs.remove(id)?.cancel()
                repository.updateStatus(id, TransferStatus.PAUSED, null)
            }
        }
    }

    fun hasRunningOrQueued(): Boolean = activeJobs.isNotEmpty()

    /**
     * Launches queued downloads up to the configured maximum parallel limit (1..3).
     */
    fun pumpQueue() {
        scope.launch {
            schedulerMutex.withLock {
                val settings = repository.currentSettings()
                val maxParallel = settings.maxParallelDownloads.coerceIn(1, 3)
                val queued = repository.getQueuedDownloads()
                for (item in queued) {
                    if (activeJobs.size >= maxParallel) break
                    if (activeJobs.containsKey(item.id)) continue
                    if (item.direction != TransferDirection.DOWNLOAD) continue

                    val job = scope.launch {
                        executeDownload(item.id)
                    }
                    activeJobs[item.id] = job
                }
            }
        }
    }

    private suspend fun executeDownload(itemId: Long) {
        try {
            var attempt = 0
            while (true) {
                val item = repository.getById(itemId) ?: return
                val url = item.sourceUrl
                if (url.isNullOrBlank() || UrlValidator.isBlockedUrl(url)) {
                    repository.updateStatus(itemId, TransferStatus.FAILED, ERROR_BLOCKED_SOURCE)
                    return
                }

                val settings = repository.currentSettings()
                if (!linkChecker.isNetworkAvailable()) {
                    repository.updateStatus(itemId, TransferStatus.PAUSED, ERROR_NO_INTERNET)
                    return
                }
                if (settings.wifiOnlyDownloads && !linkChecker.isWifiConnected()) {
                    repository.updateStatus(itemId, TransferStatus.PAUSED, ERROR_WIFI_REQUIRED)
                    return
                }

                val target = try {
                    storageManager.prepareTarget(
                        fileName = item.fileName,
                        mimeType = item.mimeType,
                        existingUri = item.localUri,
                        existingPath = item.localPath,
                        customTreeUri = settings.downloadFolderUri
                    )
                } catch (_: Exception) {
                    repository.updateStatus(itemId, TransferStatus.FAILED, ERROR_STORAGE)
                    return
                }

                repository.updateStorageLocation(itemId, target.uriString, target.displayPath)
                var currentBytes = target.existingBytes

                repository.updateProgress(
                    id = itemId,
                    transferredBytes = currentBytes,
                    totalBytes = item.totalBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    status = TransferStatus.RUNNING
                )

                val requestBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "MediaSaver/1.0 (Android)")

                if (currentBytes > 0L) {
                    requestBuilder.header("Range", "bytes=$currentBytes-")
                }

                val call = okHttpClient.newCall(requestBuilder.build())
                activeCalls[itemId] = call

                try {
                    call.execute().use { response ->
                        if (UrlValidator.isBlockedHost(response.request.url.host)) {
                            storageManager.deleteFile(target.uriString, target.displayPath)
                            repository.updateStatus(itemId, TransferStatus.FAILED, ERROR_BLOCKED_SOURCE)
                            return
                        }

                        // Handle 416 Range Not Satisfiable (already fully downloaded)
                        if (response.code == 416 && item.totalBytes > 0L && currentBytes >= item.totalBytes) {
                            storageManager.finalizeTarget(target.uriString, target.displayPath, item.mimeType)
                            repository.updateProgress(
                                id = itemId,
                                transferredBytes = currentBytes,
                                totalBytes = currentBytes,
                                speedBytesPerSec = 0L,
                                etaSeconds = 0L,
                                status = TransferStatus.COMPLETED
                            )
                            return
                        }

                        if (!response.isSuccessful && response.code != 206) {
                            repository.updateStatus(
                                itemId,
                                TransferStatus.FAILED,
                                "$ERROR_SERVER:${response.code}"
                            )
                            return
                        }

                        val isPartialResponse = response.code == 206 && currentBytes > 0L
                        val appendMode = isPartialResponse
                        if (!appendMode) {
                            currentBytes = 0L
                        }

                        val body = response.body
                        if (body == null) {
                            repository.updateStatus(itemId, TransferStatus.FAILED, ERROR_SERVER)
                            return
                        }

                        val resolvedTotal = resolveTotalBytes(
                            responseCode = response.code,
                            contentRange = response.header("Content-Range"),
                            contentLength = body.contentLength(),
                            existingOffset = currentBytes,
                            fallbackTotal = item.totalBytes
                        )

                        val buffer = ByteArray(BUFFER_SIZE)
                        var lastUpdateTime = System.currentTimeMillis()
                        var bytesSinceLastTick = 0L
                        var smoothedSpeed = 0L

                        storageManager.openOutputStream(target.uriString, append = appendMode).use { output ->
                            body.byteStream().use { input ->
                                while (true) {
                                    if (pauseRequestedIds.contains(itemId)) {
                                        output.flush()
                                        repository.updateProgress(
                                            id = itemId,
                                            transferredBytes = currentBytes,
                                            totalBytes = resolvedTotal,
                                            speedBytesPerSec = 0L,
                                            etaSeconds = -1L,
                                            status = TransferStatus.PAUSED
                                        )
                                        return
                                    }
                                    if (cancelRequestedIds.contains(itemId)) {
                                        return
                                    }

                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    currentBytes += read
                                    bytesSinceLastTick += read

                                    val now = System.currentTimeMillis()
                                    val elapsedMs = now - lastUpdateTime
                                    if (elapsedMs >= PROGRESS_UPDATE_INTERVAL_MS) {
                                        val instantSpeed = (bytesSinceLastTick * 1000L) / elapsedMs.coerceAtLeast(1L)
                                        smoothedSpeed = if (smoothedSpeed == 0L) {
                                            instantSpeed
                                        } else {
                                            (smoothedSpeed * 7L + instantSpeed * 3L) / 10L
                                        }
                                        val remaining = (resolvedTotal - currentBytes).coerceAtLeast(0L)
                                        val eta = if (resolvedTotal > 0L && smoothedSpeed > 0L) {
                                            remaining / smoothedSpeed
                                        } else {
                                            -1L
                                        }

                                        repository.updateProgress(
                                            id = itemId,
                                            transferredBytes = currentBytes,
                                            totalBytes = resolvedTotal,
                                            speedBytesPerSec = smoothedSpeed,
                                            etaSeconds = eta,
                                            status = TransferStatus.RUNNING
                                        )
                                        lastUpdateTime = now
                                        bytesSinceLastTick = 0L
                                    }
                                }
                                output.flush()
                            }
                        }

                        // Finalize in MediaStore / MediaScanner
                        storageManager.finalizeTarget(target.uriString, target.displayPath, item.mimeType)
                        val finalTotal = if (resolvedTotal > 0L) resolvedTotal else currentBytes
                        repository.updateProgress(
                            id = itemId,
                            transferredBytes = currentBytes,
                            totalBytes = finalTotal,
                            speedBytesPerSec = 0L,
                            etaSeconds = 0L,
                            status = TransferStatus.COMPLETED
                        )
                        return
                    }
                } catch (e: IOException) {
                    if (pauseRequestedIds.contains(itemId)) {
                        repository.updateStatus(itemId, TransferStatus.PAUSED, null)
                        return
                    }
                    if (cancelRequestedIds.contains(itemId)) {
                        return
                    }
                    // Automatic Range-resume retry on transient network drops
                    if (attempt < MAX_AUTO_RETRIES && linkChecker.isNetworkAvailable()) {
                        attempt++
                        delay(1500L * attempt)
                        continue
                    }
                    repository.updateStatus(
                        itemId,
                        TransferStatus.FAILED,
                        if (!linkChecker.isNetworkAvailable()) ERROR_NO_INTERNET else ERROR_SERVER
                    )
                    return
                }
            }
        } catch (_: CancellationException) {
            // Handled explicitly by pause() or cancel()
        } catch (_: Exception) {
            if (!pauseRequestedIds.contains(itemId) && !cancelRequestedIds.contains(itemId)) {
                repository.updateStatus(itemId, TransferStatus.FAILED, ERROR_SERVER)
            }
        } finally {
            activeCalls.remove(itemId)
            activeJobs.remove(itemId)
            pauseRequestedIds.remove(itemId)
            cancelRequestedIds.remove(itemId)
            pumpQueue()
        }
    }

    private fun resolveTotalBytes(
        responseCode: Int,
        contentRange: String?,
        contentLength: Long,
        existingOffset: Long,
        fallbackTotal: Long
    ): Long {
        if (!contentRange.isNullOrBlank()) {
            val totalPart = contentRange.substringAfter('/', "").trim()
            totalPart.toLongOrNull()?.let { if (it > 0L) return it }
        }
        if (responseCode == 206 && contentLength > 0L) {
            return existingOffset + contentLength
        }
        if (contentLength > 0L) return contentLength
        return fallbackTotal
    }
}
