package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.MediaSaverApp
import com.example.R
import com.example.data.local.MediaItemEntity
import com.example.data.local.TransferStatus
import com.example.domain.FormatUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * DataSync foreground service keeping OkHttp downloads and Nearby Connections
 * phone-to-phone transfers running reliably in the background with a progress notification.
 */
class TransferForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "mediasaver_transfers"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_START = "com.example.action.START_TRANSFERS"
        const val ACTION_CANCEL_ALL = "com.example.action.CANCEL_ALL_TRANSFERS"

        fun start(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as MediaSaverApp

        if (intent?.action == ACTION_CANCEL_ALL) {
            app.downloadEngine.cancelAllActive()
            if (app.nearbyTransferManager.state.value.isTransferActive) {
                app.nearbyTransferManager.cancelTransfer()
            }
            stopForegroundCompat()
            return START_NOT_STICKY
        }

        startForegroundWithNotification(
            buildNotification(
                title = getString(R.string.notification_preparing),
                subtitle = getString(R.string.app_name),
                progressPercent = -1
            )
        )

        if (!observerStarted) {
            observerStarted = true
            observeTransfers(app)
        }

        return START_STICKY
    }

    private fun observeTransfers(app: MediaSaverApp) {
        serviceScope.launch {
            combine(
                app.repository.activeItems,
                app.nearbyTransferManager.state
            ) { activeDbItems, nearbyState ->
                Pair(activeDbItems, nearbyState)
            }.collect { (activeDbItems, nearbyState) ->
                val runningItems = activeDbItems.filter {
                    it.status == TransferStatus.RUNNING || it.status == TransferStatus.QUEUED
                }

                if (runningItems.isEmpty() && !nearbyState.isTransferActive) {
                    stopForegroundCompat()
                    return@collect
                }

                val notification = when {
                    nearbyState.phase == SharePhase.TRANSFERRING -> {
                        val pct = (nearbyState.progressFraction * 100f).toInt().coerceIn(0, 100)
                        val title = nearbyState.currentFileName ?: getString(R.string.notification_nearby_transfer)
                        val speed = FormatUtils.formatSpeed(nearbyState.speedBytesPerSec)
                        val eta = FormatUtils.formatEta(nearbyState.etaSeconds)
                        buildNotification(
                            title = title,
                            subtitle = "$pct% • $speed • $eta",
                            progressPercent = pct
                        )
                    }
                    runningItems.isNotEmpty() -> {
                        buildDownloadNotification(runningItems)
                    }
                    else -> {
                        buildNotification(
                            title = getString(R.string.notification_nearby_transfer),
                            subtitle = nearbyState.connectedPeerName ?: getString(R.string.app_name),
                            progressPercent = -1
                        )
                    }
                }

                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildDownloadNotification(runningItems: List<MediaItemEntity>): Notification {
        val primary = runningItems.firstOrNull { it.status == TransferStatus.RUNNING } ?: runningItems.first()
        val title = if (runningItems.size > 1) {
            getString(R.string.notification_multi_title, runningItems.size)
        } else {
            primary.fileName
        }
        val speed = FormatUtils.formatSpeed(primary.speedBytesPerSec)
        val eta = FormatUtils.formatEta(primary.etaSeconds)
        val pct = if (primary.totalBytes > 0L) primary.progressPercent else -1
        val subtitle = if (pct >= 0) {
            "$pct% • $speed • $eta"
        } else {
            "${FormatUtils.formatBytes(primary.transferredBytes)} • $speed"
        }
        return buildNotification(title = title, subtitle = subtitle, progressPercent = pct)
    }

    private fun buildNotification(
        title: String,
        subtitle: String,
        progressPercent: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .setProgress(100, progressPercent.coerceAtLeast(0), progressPercent < 0)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_cancel),
                cancelPendingIntent
            )
            .build()
    }

    private fun startForegroundWithNotification(notification: Notification) {
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
