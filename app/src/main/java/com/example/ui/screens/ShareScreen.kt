package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.FormatUtils
import com.example.service.DiscoveredDevice
import com.example.service.NearbyTransferManager
import com.example.service.NearbyTransferUiState
import com.example.service.RadioReadiness
import com.example.service.SharePhase
import com.example.service.ShareRadioHelper
import com.example.service.ShareRole
import com.example.service.TransferFileItem
import com.example.ui.components.PermissionRationaleDialog
import com.example.ui.components.SectionCard
import com.example.ui.theme.LocalMediaSaverColors
import com.example.ui.viewmodel.ShareEngineMode
import com.example.ui.viewmodel.ShareViewModel

/**
 * Tab 2: High-speed Phone-to-Phone transfer supporting both Zapya-style Fast Wi-Fi/Hotspot
 * streaming and Google Nearby Connections with guided radio setup.
 */
@Composable
fun ShareScreen(viewModel: ShareViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val engineMode by viewModel.engineMode.collectAsStateWithLifecycle()
    val readiness by viewModel.radioReadiness.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val localHostIp by viewModel.localHostAddress.collectAsStateWithLifecycle()
    val localPort by viewModel.localPort.collectAsStateWithLifecycle()

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showRationale by remember { mutableStateOf(false) }
    var permissionDeniedNotice by remember { mutableStateOf(false) }
    var showRadioSetupNotice by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onFilesSelected(uris)
            viewModel.startDiscovery()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            permissionDeniedNotice = false
            pendingAction?.invoke()
            pendingAction = null
        } else {
            permissionDeniedNotice = true
            pendingAction = null
        }
    }

    val systemSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshStatus(context)
        showRadioSetupNotice = false
    }

    // Auto-refresh Wi-Fi / Bluetooth / Hotspot status whenever the screen resumes
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.refreshStatus(context)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestPermissionsThenRun(action: () -> Unit) {
        viewModel.refreshStatus(context)
        val currentReadiness = ShareRadioHelper.checkReadiness(context)

        if (engineMode == ShareEngineMode.NEARBY && !currentReadiness.isNearbyReady) {
            showRadioSetupNotice = true
            return
        }
        if (engineMode == ShareEngineMode.FAST_WIFI && !currentReadiness.isFastWifiReady) {
            showRadioSetupNotice = true
            return
        }
        showRadioSetupNotice = false

        val missing = if (engineMode == ShareEngineMode.NEARBY) {
            requiredNearbyPermissions(context)
        } else {
            requiredFastWifiPermissions(context)
        }

        if (missing.isEmpty()) {
            permissionDeniedNotice = false
            action()
        } else {
            pendingAction = action
            showRationale = true
        }
    }

    if (showRationale) {
        val rationaleMessage = when {
            engineMode == ShareEngineMode.FAST_WIFI ->
                stringResource(R.string.perm_fast_wifi_reason)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                stringResource(R.string.perm_nearby_reason_api33)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                stringResource(R.string.perm_nearby_reason_api31)
            else ->
                stringResource(R.string.perm_nearby_reason_legacy)
        }
        PermissionRationaleDialog(
            title = stringResource(R.string.perm_nearby_title),
            message = rationaleMessage,
            onContinue = {
                showRationale = false
                val perms = if (engineMode == ShareEngineMode.NEARBY) {
                    requiredNearbyPermissions(context)
                } else {
                    requiredFastWifiPermissions(context)
                }
                permissionLauncher.launch(perms.toTypedArray())
            },
            onDismiss = {
                showRationale = false
                pendingAction = null
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Engine mode selector (visible when not mid-transfer)
            if (!uiState.isTransferActive) {
                EngineModeSwitcher(
                    selected = engineMode,
                    onSelect = {
                        showRadioSetupNotice = false
                        viewModel.selectEngineMode(it)
                        viewModel.refreshStatus(context)
                    }
                )
            }

            if (engineMode == ShareEngineMode.NEARBY && !uiState.playServicesAvailable) {
                PlayServicesUnavailableCard(
                    onSwitchToFastWifi = { viewModel.selectEngineMode(ShareEngineMode.FAST_WIFI) }
                )
                return@Column
            }

            // Guided Radio Setup Card whenever Wi-Fi/Bluetooth/Hotspot needs enabling
            if (!uiState.isTransferActive && (showRadioSetupNotice ||
                    (engineMode == ShareEngineMode.NEARBY && !readiness.isNearbyReady) ||
                    (engineMode == ShareEngineMode.FAST_WIFI && !readiness.isFastWifiReady))
            ) {
                RadioSetupCard(
                    mode = engineMode,
                    readiness = readiness,
                    onEnableWifi = {
                        runCatching {
                            systemSettingsLauncher.launch(ShareRadioHelper.buildWifiSettingsIntent())
                        }
                    },
                    onEnableBluetooth = {
                        runCatching {
                            systemSettingsLauncher.launch(ShareRadioHelper.buildBluetoothEnableIntent())
                        }
                    },
                    onEnableLocation = {
                        runCatching {
                            systemSettingsLauncher.launch(ShareRadioHelper.buildLocationSettingsIntent())
                        }
                    },
                    onOpenHotspot = {
                        runCatching {
                            systemSettingsLauncher.launch(ShareRadioHelper.buildHotspotSettingsIntent())
                        }
                    }
                )
            }

            if (permissionDeniedNotice) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.perm_nearby_denied),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = uiState.phase,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "share_phase_transition"
            ) { phase ->
                when (phase) {
                    SharePhase.IDLE -> {
                        ShareIdleView(
                            mode = engineMode,
                            readiness = readiness,
                            onSendClick = {
                                requestPermissionsThenRun {
                                    filePickerLauncher.launch(arrayOf("*/*"))
                                }
                            },
                            onReceiveClick = {
                                requestPermissionsThenRun {
                                    viewModel.startReceiving()
                                }
                            }
                        )
                    }
                    SharePhase.PICKING_FILES,
                    SharePhase.DISCOVERING,
                    SharePhase.CONNECTING -> {
                        SenderDiscoveryView(
                            mode = engineMode,
                            uiState = uiState,
                            onSelectDevice = viewModel::connectToReceiver,
                            onConnectByIp = viewModel::connectByIpAddress,
                            onPickMoreFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                            onCancel = viewModel::resetToIdle
                        )
                    }
                    SharePhase.ADVERTISING -> {
                        ReceiverWaitingView(
                            mode = engineMode,
                            deviceName = uiState.localDeviceName,
                            hostIp = localHostIp,
                            hostPort = localPort,
                            onCancel = viewModel::resetToIdle
                        )
                    }
                    SharePhase.AWAITING_ACCEPTANCE -> {
                        ConfirmationView(
                            uiState = uiState,
                            onAccept = viewModel::acceptIncoming,
                            onReject = viewModel::rejectIncoming,
                            onCancel = viewModel::cancelTransfer
                        )
                    }
                    SharePhase.TRANSFERRING -> {
                        TransferProgressView(
                            uiState = uiState,
                            onCancel = viewModel::cancelTransfer
                        )
                    }
                    SharePhase.COMPLETED -> {
                        TransferCompletedView(
                            uiState = uiState,
                            onDone = viewModel::resetToIdle
                        )
                    }
                    SharePhase.FAILED,
                    SharePhase.CANCELLED -> {
                        TransferFailedView(
                            mode = engineMode,
                            uiState = uiState,
                            onRetry = {
                                viewModel.refreshStatus(context)
                                viewModel.retry()
                            },
                            onSwitchToFastWifi = viewModel::switchToFastWifiAndContinue,
                            onBack = viewModel::resetToIdle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineModeSwitcher(
    selected: ShareEngineMode,
    onSelect: (ShareEngineMode) -> Unit
) {
    val extended = LocalMediaSaverColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = extended.cardContainer,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ModePill(
                modifier = Modifier
                    .weight(1f)
                    .testTag("share_mode_fast_wifi"),
                icon = Icons.Rounded.Bolt,
                label = stringResource(R.string.share_mode_fast_wifi),
                selected = selected == ShareEngineMode.FAST_WIFI,
                onClick = { onSelect(ShareEngineMode.FAST_WIFI) }
            )
            ModePill(
                modifier = Modifier
                    .weight(1f)
                    .testTag("share_mode_nearby"),
                icon = Icons.Rounded.Bluetooth,
                label = stringResource(R.string.share_mode_nearby),
                selected = selected == ShareEngineMode.NEARBY,
                onClick = { onSelect(ShareEngineMode.NEARBY) }
            )
        }
    }
}

@Composable
private fun ModePill(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f)
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RadioSetupCard(
    mode: ShareEngineMode,
    readiness: RadioReadiness,
    onEnableWifi: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onEnableLocation: () -> Unit,
    onOpenHotspot: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (mode == ShareEngineMode.FAST_WIFI) {
                    stringResource(R.string.share_setup_fast_wifi_title)
                } else {
                    stringResource(R.string.share_setup_nearby_title)
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (mode == ShareEngineMode.FAST_WIFI) {
                    stringResource(R.string.share_setup_fast_wifi_desc)
                } else {
                    stringResource(R.string.share_setup_nearby_desc)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!readiness.isWifiEnabled && (mode == ShareEngineMode.NEARBY || !readiness.isFastWifiReady)) {
                    OutlinedButton(
                        onClick = onEnableWifi,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_turn_on_wifi),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                if (mode == ShareEngineMode.FAST_WIFI && !readiness.isFastWifiReady) {
                    OutlinedButton(
                        onClick = onOpenHotspot,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_open_hotspot),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                if (mode == ShareEngineMode.NEARBY && !readiness.isBluetoothEnabled) {
                    OutlinedButton(
                        onClick = onEnableBluetooth,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Rounded.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_turn_on_bt),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                if (mode == ShareEngineMode.NEARBY && readiness.isLocationRequired && !readiness.isLocationEnabled) {
                    OutlinedButton(
                        onClick = onEnableLocation,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(Icons.Rounded.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_turn_on_location),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayServicesUnavailableCard(onSwitchToFastWifi: () -> Unit) {
    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = stringResource(R.string.share_play_services_unavailable_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.share_play_services_unavailable_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onSwitchToFastWifi,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(text = stringResource(R.string.action_use_fast_wifi))
            }
        }
    }
}

@Composable
private fun ShareIdleView(
    mode: ShareEngineMode,
    readiness: RadioReadiness,
    onSendClick: () -> Unit,
    onReceiveClick: () -> Unit
) {
    val extended = LocalMediaSaverColors.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.share_header_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = stringResource(R.string.share_header_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShareActionCard(
                modifier = Modifier
                    .weight(1f)
                    .testTag("share_send_button"),
                icon = Icons.Rounded.ArrowUpward,
                title = stringResource(R.string.action_send),
                subtitle = stringResource(R.string.share_send_desc),
                highlighted = true,
                onClick = onSendClick
            )
            ShareActionCard(
                modifier = Modifier
                    .weight(1f)
                    .testTag("share_receive_button"),
                icon = Icons.Rounded.ArrowDownward,
                title = stringResource(R.string.action_receive),
                subtitle = stringResource(R.string.share_receive_desc),
                highlighted = false,
                onClick = onReceiveClick
            )
        }

        SectionCard {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (mode == ShareEngineMode.FAST_WIFI) {
                        Icons.Rounded.Bolt
                    } else {
                        Icons.Rounded.WifiTethering
                    },
                    contentDescription = null,
                    tint = if (mode == ShareEngineMode.FAST_WIFI && readiness.isFastWifiReady) {
                        extended.success
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = if (mode == ShareEngineMode.FAST_WIFI) {
                        stringResource(R.string.share_fast_wifi_note)
                    } else {
                        stringResource(R.string.share_high_speed_note)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ShareActionCard(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMediaSaverColors.current
    val container = if (highlighted) MaterialTheme.colorScheme.primary else extended.cardContainer
    val contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val subColor = if (highlighted) contentColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = modifier
            .height(156.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = container,
        border = if (highlighted) null else BorderStroke(1.dp, extended.cardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        if (highlighted) contentColor.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (highlighted) contentColor else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = contentColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SenderDiscoveryView(
    mode: ShareEngineMode,
    uiState: NearbyTransferUiState,
    onSelectDevice: (DiscoveredDevice) -> Unit,
    onConnectByIp: (String) -> Unit,
    onPickMoreFiles: () -> Unit,
    onCancel: () -> Unit
) {
    var manualIp by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Selected files summary
        SectionCard {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            R.string.share_files_selected,
                            uiState.selectedFiles.size
                        ),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = FormatUtils.formatBytes(uiState.totalBytes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                FileListPreview(files = uiState.selectedFiles)
                OutlinedButton(
                    onClick = onPickMoreFiles,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(text = stringResource(R.string.share_change_files))
                }
            }
        }

        // Nearby devices list
        SectionCard {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (uiState.phase == SharePhase.CONNECTING) {
                            stringResource(
                                R.string.share_connecting_to,
                                uiState.connectedPeerName.orEmpty()
                            )
                        } else {
                            stringResource(R.string.share_searching_devices)
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                }

                if (uiState.discoveredDevices.isEmpty()) {
                    Text(
                        text = stringResource(R.string.share_open_receive_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    uiState.discoveredDevices.forEach { device ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectDevice(device) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, LocalMediaSaverColors.current.cardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.deviceName,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = stringResource(R.string.share_tap_to_connect),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Direct IP fallback in Fast Wi-Fi mode if router blocks UDP discovery
                if (mode == ShareEngineMode.FAST_WIFI) {
                    HorizontalDivider(color = LocalMediaSaverColors.current.cardBorder)
                    Text(
                        text = stringResource(R.string.share_direct_ip_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = manualIp,
                            onValueChange = { manualIp = it },
                            placeholder = { Text("192.168.43.1") },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onConnectByIp(manualIp) },
                            enabled = manualIp.isNotBlank(),
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                        ) {
                            Text(text = stringResource(R.string.action_connect))
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("share_cancel_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(text = stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ReceiverWaitingView(
    mode: ShareEngineMode,
    deviceName: String,
    hostIp: String?,
    hostPort: Int,
    onCancel: () -> Unit
) {
    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                strokeWidth = 3.dp
            )
            Text(
                text = stringResource(R.string.share_visible_as, deviceName),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.share_waiting_sender),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (mode == ShareEngineMode.FAST_WIFI && !hostIp.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.share_receiver_ip_badge, "$hostIp:$hostPort"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("share_stop_receive_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
private fun ConfirmationView(
    uiState: NearbyTransferUiState,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onCancel: () -> Unit
) {
    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Devices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )

            Text(
                text = uiState.connectedPeerName.orEmpty(),
                style = MaterialTheme.typography.titleLarge
            )

            // 4-digit connection verification code
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.share_connection_code_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = uiState.connectionCode ?: "----",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 28.sp,
                            letterSpacing = 6.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (uiState.role == ShareRole.RECEIVE) {
                HorizontalDivider(color = LocalMediaSaverColors.current.cardBorder)
                if (uiState.incomingFiles.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.share_loading_file_list),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(
                                R.string.share_incoming_files,
                                uiState.incomingFiles.size
                            ),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = FormatUtils.formatBytes(uiState.totalBytes),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    FileListPreview(files = uiState.incomingFiles)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onReject,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("share_reject_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(text = stringResource(R.string.action_reject))
                        }
                        Button(
                            onClick = onAccept,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("share_accept_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text(text = stringResource(R.string.action_accept))
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.share_waiting_receiver_accept),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }
        }
    }
}

@Composable
private fun TransferProgressView(
    uiState: NearbyTransferUiState,
    onCancel: () -> Unit
) {
    val percent = (uiState.progressFraction * 100f).toInt().coerceIn(0, 100)

    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (uiState.role == ShareRole.SEND) {
                    stringResource(R.string.share_sending_to, uiState.connectedPeerName.orEmpty())
                } else {
                    stringResource(R.string.share_receiving_from, uiState.connectedPeerName.orEmpty())
                },
                style = MaterialTheme.typography.titleMedium
            )

            uiState.currentFileName?.let { name ->
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LinearProgressIndicator(
                progress = { uiState.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${FormatUtils.formatBytes(uiState.transferredBytes)} / ${FormatUtils.formatBytes(uiState.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = FormatUtils.formatSpeed(uiState.speedBytesPerSec),
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = stringResource(
                        R.string.transfer_eta,
                        FormatUtils.formatEta(uiState.etaSeconds)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("share_transfer_cancel_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cancel,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
private fun TransferCompletedView(
    uiState: NearbyTransferUiState,
    onDone: () -> Unit
) {
    val extended = LocalMediaSaverColors.current
    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = extended.success,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = stringResource(R.string.share_transfer_complete),
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = stringResource(
                    R.string.share_transfer_complete_detail,
                    uiState.completedFileCount,
                    FormatUtils.formatBytes(uiState.totalBytes)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(text = stringResource(R.string.action_done))
            }
        }
    }
}

@Composable
private fun TransferFailedView(
    mode: ShareEngineMode,
    uiState: NearbyTransferUiState,
    onRetry: () -> Unit,
    onSwitchToFastWifi: () -> Unit,
    onBack: () -> Unit
) {
    val isRadioError = uiState.errorDetail == NearbyTransferManager.ERROR_RADIO_UNAVAILABLE

    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = if (uiState.phase == SharePhase.CANCELLED) {
                    stringResource(R.string.status_cancelled)
                } else {
                    stringResource(R.string.status_failed)
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.error
            )
            val detailText = when {
                isRadioError -> stringResource(R.string.share_radio_error_friendly)
                else -> uiState.errorDetail
            }
            detailText?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            if (mode == ShareEngineMode.NEARBY && isRadioError) {
                Button(
                    onClick = onSwitchToFastWifi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.action_use_fast_wifi))
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(text = stringResource(R.string.action_close))
                }
                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("share_retry_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.action_retry))
                }
            }
        }
    }
}

@Composable
private fun FileListPreview(files: List<TransferFileItem>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        files.take(5).forEach { file ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.InsertDriveFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = FormatUtils.formatBytes(file.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (files.size > 5) {
            Text(
                text = stringResource(R.string.share_more_files, files.size - 5),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Minimal runtime permissions needed for Zapya-style Fast Wi-Fi/Hotspot transfer.
 */
fun requiredFastWifiPermissions(context: Context): List<String> {
    val required = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        required += Manifest.permission.POST_NOTIFICATIONS
    }
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        required += Manifest.permission.WRITE_EXTERNAL_STORAGE
    }
    return required.filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }
}

/**
 * Returns runtime permissions required by Nearby Connections for the current Android API level.
 */
fun requiredNearbyPermissions(context: Context): List<String> {
    val required = mutableListOf<String>()
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            required += Manifest.permission.BLUETOOTH_SCAN
            required += Manifest.permission.BLUETOOTH_ADVERTISE
            required += Manifest.permission.BLUETOOTH_CONNECT
            required += Manifest.permission.NEARBY_WIFI_DEVICES
            required += Manifest.permission.POST_NOTIFICATIONS
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            required += Manifest.permission.BLUETOOTH_SCAN
            required += Manifest.permission.BLUETOOTH_ADVERTISE
            required += Manifest.permission.BLUETOOTH_CONNECT
            required += Manifest.permission.ACCESS_FINE_LOCATION
        }
        else -> {
            required += Manifest.permission.ACCESS_FINE_LOCATION
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                required += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }
    }
    return required.filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }
}
