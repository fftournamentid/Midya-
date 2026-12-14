package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for media downloads and Nearby transfer history.
 */
@Dao
interface MediaItemDao {

    @Query("SELECT * FROM media_items ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE status IN ('QUEUED', 'RUNNING', 'PAUSED') ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE mediaKind = :kind AND status NOT IN ('QUEUED', 'RUNNING', 'PAUSED') ORDER BY updatedAt DESC")
    fun observeHistoryByKind(kind: MediaKind): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE id = :id")
    suspend fun getById(id: Long): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE status = 'QUEUED' ORDER BY createdAt ASC")
    suspend fun getQueuedDownloads(): List<MediaItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: MediaItemEntity): Long

    @Update
    suspend fun update(item: MediaItemEntity)

    @Query(
        """
        UPDATE media_items
        SET transferredBytes = :transferredBytes,
            totalBytes = :totalBytes,
            speedBytesPerSec = :speedBytesPerSec,
            etaSeconds = :etaSeconds,
            status = :status,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateProgress(
        id: Long,
        transferredBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        status: TransferStatus,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE media_items
        SET status = :status,
            speedBytesPerSec = 0,
            etaSeconds = -1,
            errorMessage = :errorMessage,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateStatus(
        id: Long,
        status: TransferStatus,
        errorMessage: String? = null,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE media_items
        SET localUri = :localUri,
            localPath = :localPath,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateStorageLocation(
        id: Long,
        localUri: String?,
        localPath: String?,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM media_items WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinishedHistory()

    @Query(
        """
        UPDATE media_items
        SET status = 'PAUSED', speedBytesPerSec = 0, etaSeconds = -1
        WHERE status = 'RUNNING' AND direction = 'DOWNLOAD'
        """
    )
    suspend fun pauseInterruptedDownloads()

    @Query(
        """
        UPDATE media_items
        SET status = 'FAILED', speedBytesPerSec = 0, etaSeconds = -1
        WHERE status IN ('RUNNING', 'QUEUED') AND direction != 'DOWNLOAD'
        """
    )
    suspend fun failInterruptedNearbyTransfers()
}
