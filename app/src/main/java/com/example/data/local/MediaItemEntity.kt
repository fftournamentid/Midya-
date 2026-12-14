package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

/**
 * Categorizes media and data items for the Library screen (Music, Video, and Files).
 */
enum class MediaKind {
    AUDIO,
    VIDEO,
    OTHER
}

/**
 * Identifies how the item entered or left the device.
 */
enum class TransferDirection {
    DOWNLOAD,
    NEARBY_RECEIVE,
    NEARBY_SEND
}

/**
 * Lifecycle state of a download or phone-to-phone transfer.
 */
enum class TransferStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isActive: Boolean
        get() = this == QUEUED || this == RUNNING || this == PAUSED
}

/**
 * Room entity representing a downloaded or transferred media item.
 * Byte counts use Long to safely support files of 10 GB and larger.
 */
@Entity(tableName = "media_items")
data class MediaItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fileName: String,
    val sourceUrl: String? = null,
    val peerName: String? = null,
    val mimeType: String = "application/octet-stream",
    val mediaKind: MediaKind = MediaKind.VIDEO,
    val direction: TransferDirection = TransferDirection.DOWNLOAD,
    val status: TransferStatus = TransferStatus.QUEUED,
    val totalBytes: Long = -1L,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val localUri: String? = null,
    val localPath: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (transferredBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            if (status == TransferStatus.COMPLETED) 1f else 0f
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

/**
 * Room TypeConverters for enum columns.
 */
class MediaTypeConverters {
    @TypeConverter
    fun fromMediaKind(value: MediaKind): String = value.name

    @TypeConverter
    fun toMediaKind(value: String): MediaKind =
        runCatching { MediaKind.valueOf(value) }.getOrDefault(MediaKind.VIDEO)

    @TypeConverter
    fun fromTransferDirection(value: TransferDirection): String = value.name

    @TypeConverter
    fun toTransferDirection(value: String): TransferDirection =
        runCatching { TransferDirection.valueOf(value) }.getOrDefault(TransferDirection.DOWNLOAD)

    @TypeConverter
    fun fromTransferStatus(value: TransferStatus): String = value.name

    @TypeConverter
    fun toTransferStatus(value: String): TransferStatus =
        runCatching { TransferStatus.valueOf(value) }.getOrDefault(TransferStatus.FAILED)
}
