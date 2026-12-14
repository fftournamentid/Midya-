package com.example.domain

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Target handle representing a file opened for writing or resuming.
 */
data class StorageTarget(
    val uriString: String,
    val displayPath: String,
    val existingBytes: Long
)

/**
 * Manages saving files to Downloads/MediaSaver across Android versions:
 * - Android 10+ (API 29+): MediaStore.Downloads with RELATIVE_PATH = Download/MediaSaver and IS_PENDING.
 * - Android 8-9 (API 26-28): Public Downloads/MediaSaver folder + MediaScannerConnection scan.
 * - Custom user-selected SAF tree URI from Settings (if configured).
 */
class StorageManager(private val context: Context) {

    companion object {
        const val APP_FOLDER_NAME = "MediaSaver"
        val DEFAULT_RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/$APP_FOLDER_NAME"
    }

    /**
     * Prepares a new output file or reuses an existing partial file URI for resuming.
     */
    fun prepareTarget(
        fileName: String,
        mimeType: String,
        existingUri: String?,
        existingPath: String?,
        customTreeUri: String?
    ): StorageTarget {
        val safeName = FormatUtils.sanitizeFileName(fileName)

        // Attempt to resume existing target if present and valid
        if (!existingUri.isNullOrBlank()) {
            val size = queryExistingSize(existingUri, existingPath)
            if (size >= 0L) {
                return StorageTarget(
                    uriString = existingUri,
                    displayPath = existingPath ?: "$DEFAULT_RELATIVE_PATH/$safeName",
                    existingBytes = size
                )
            }
        }

        // 1. Custom SAF folder chosen by user
        if (!customTreeUri.isNullOrBlank()) {
            createSafTarget(customTreeUri, safeName, mimeType)?.let { return it }
        }

        // 2. Android 10+ (API 29+): MediaStore Downloads with IS_PENDING = 1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, DEFAULT_RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                return StorageTarget(
                    uriString = uri.toString(),
                    displayPath = "$DEFAULT_RELATIVE_PATH/$safeName",
                    existingBytes = 0L
                )
            }
        }

        // 3. Android 8-9 (API 26-28) or fallback: Public Downloads/MediaSaver
        @Suppress("DEPRECATION")
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            APP_FOLDER_NAME
        )
        val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
            publicDir
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), APP_FOLDER_NAME).apply {
                mkdirs()
            }
        }

        val outFile = uniqueFile(targetDir, safeName)
        if (!outFile.exists()) {
            outFile.createNewFile()
        }
        return StorageTarget(
            uriString = Uri.fromFile(outFile).toString(),
            displayPath = outFile.absolutePath,
            existingBytes = outFile.length()
        )
    }

    /**
     * Opens an OutputStream positioned either at the end (append = true) or start (append = false).
     * Streams directly to storage without loading files into memory (safe for 10 GB+).
     */
    fun openOutputStream(uriString: String, append: Boolean): OutputStream {
        val uri = Uri.parse(uriString)
        return if (uri.scheme == "file") {
            FileOutputStream(File(uri.path!!), append)
        } else {
            val mode = if (append) "wa" else "w"
            context.contentResolver.openOutputStream(uri, mode)
                ?: throw IllegalStateException("Cannot open output stream for $uriString")
        }
    }

    /**
     * Marks a completed file visible to Gallery / Music apps via MediaStore or MediaScanner.
     */
    fun finalizeTarget(uriString: String, localPath: String?, mimeType: String) {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Clear IS_PENDING for MediaStore entries
            if (uri.authority == MediaStore.AUTHORITY) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                runCatching { context.contentResolver.update(uri, values, null, null) }
            }
        } else if (uri.scheme == "file" || !localPath.isNullOrBlank()) {
            val filePath = uri.path ?: localPath
            if (!filePath.isNullOrBlank()) {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(filePath),
                    arrayOf(mimeType),
                    null
                )
            }
        }
    }

    /**
     * Deletes a file from MediaStore, SAF, or filesystem when the user deletes a record or cancels.
     */
    fun deleteFile(uriString: String?, localPath: String?) {
        if (!uriString.isNullOrBlank()) {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "content") {
                runCatching { context.contentResolver.delete(uri, null, null) }
                return
            } else if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                runCatching { File(uri.path!!).delete() }
                return
            }
        }
        if (!localPath.isNullOrBlank()) {
            runCatching { File(localPath).delete() }
        }
    }

    /**
     * Creates an ACTION_VIEW intent to open a completed file in an external media player.
     */
    fun buildOpenIntent(uriString: String?, localPath: String?, mimeType: String): Intent? {
        val shareableUri = resolveShareableUri(uriString, localPath) ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareableUri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Creates an ACTION_SEND intent to share a completed file with another app.
     */
    fun buildShareIntent(uriString: String?, localPath: String?, mimeType: String): Intent? {
        val shareableUri = resolveShareableUri(uriString, localPath) ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, shareableUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun resolveShareableUri(uriString: String?, localPath: String?): Uri? {
        if (!uriString.isNullOrBlank()) {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "content") return uri
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val file = File(uri.path!!)
                if (file.exists()) {
                    return FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                }
            }
        }
        if (!localPath.isNullOrBlank()) {
            val file = File(localPath)
            if (file.exists()) {
                return FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            }
        }
        return null
    }

    private fun queryExistingSize(uriString: String, localPath: String?): Long {
        val uri = Uri.parse(uriString)
        return when (uri.scheme) {
            "file" -> {
                val f = File(uri.path ?: return -1L)
                if (f.exists()) f.length() else -1L
            }
            "content" -> {
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        afd.length
                    } ?: -1L
                }.getOrDefault(-1L)
            }
            else -> {
                if (!localPath.isNullOrBlank()) {
                    val f = File(localPath)
                    if (f.exists()) f.length() else -1L
                } else {
                    -1L
                }
            }
        }
    }

    private fun createSafTarget(
        treeUriString: String,
        fileName: String,
        mimeType: String
    ): StorageTarget? {
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeType,
                fileName
            ) ?: return null
            StorageTarget(
                uriString = createdUri.toString(),
                displayPath = "$docId/$fileName",
                existingBytes = 0L
            )
        }.getOrNull()
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($index)$ext")
            index++
        }
        return candidate
    }
}
