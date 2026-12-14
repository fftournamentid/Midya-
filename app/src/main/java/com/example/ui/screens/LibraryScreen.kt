package com.example.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.MediaItemEntity
import com.example.data.local.MediaKind
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.domain.FormatUtils
import com.example.service.DownloadEngine
import com.example.ui.components.FriendlyEmptyState
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalMediaSaverColors
import com.example.ui.viewmodel.LibraryViewModel

private enum class LibrarySection {
    MUSIC,
    VIDEO,
    FILES
}

/**
 * Tab 3: Library displaying Active transfers at top, plus Music, Video, and Files sections from Room.
 */
@Composable
fun LibraryScreen(viewModel: LibraryViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedSection by rememberSaveable { mutableStateOf(LibrarySection.VIDEO) }
    var itemPendingDelete by remember { mutableStateOf<MediaItemEntity?>(null) }

    val displayedHistory = when (selectedSection) {
        LibrarySection.MUSIC -> uiState.musicItems
        LibrarySection.VIDEO -> uiState.videoItems
        LibrarySection.FILES -> uiState.fileItems
    }

    itemPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { itemPendingDelete = null },
            title = { Text(stringResource(R.string.library_delete_title)) },
            text = { Text(stringResource(R.string.library_delete_message, target.fileName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteItem(target, deleteUnderlyingFile = true)
                        itemPendingDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { itemPendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Active transfers area
            item(key = "active_section_header") {
                AnimatedVisibility(visible = uiState.activeItems.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.library_section_active),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = uiState.activeItems.size.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            items(
                items = uiState.activeItems,
                key = { "active_${it.id}" }
            ) { item ->
                MediaItemCard(
                    item = item,
                    onPause = { viewModel.pauseItem(item) },
                    onResume = { viewModel.resumeItem(item) },
                    onCancel = { viewModel.cancelItem(item) },
                    onRetry = { viewModel.retryItem(item) },
                    onOpen = {},
                    onShare = {},
                    onDelete = { itemPendingDelete = item }
                )
            }

            // Music / Video / Files segmented switcher
            item(key = "section_switcher") {
                SectionSwitcher(
                    selected = selectedSection,
                    musicCount = uiState.musicItems.size,
                    videoCount = uiState.videoItems.size,
                    filesCount = uiState.fileItems.size,
                    onSelect = { selectedSection = it }
                )
            }

            if (displayedHistory.isEmpty()) {
                item(key = "empty_history") {
                    when (selectedSection) {
                        LibrarySection.MUSIC -> FriendlyEmptyState(
                            icon = Icons.Rounded.LibraryMusic,
                            title = stringResource(R.string.library_empty_music_title),
                            subtitle = stringResource(R.string.library_empty_music_subtitle)
                        )
                        LibrarySection.VIDEO -> FriendlyEmptyState(
                            icon = Icons.Rounded.VideoLibrary,
                            title = stringResource(R.string.library_empty_video_title),
                            subtitle = stringResource(R.string.library_empty_video_subtitle)
                        )
                        LibrarySection.FILES -> FriendlyEmptyState(
                            icon = Icons.Rounded.InsertDriveFile,
                            title = stringResource(R.string.library_empty_files_title),
                            subtitle = stringResource(R.string.library_empty_files_subtitle)
                        )
                    }
                }
            } else {
                items(
                    items = displayedHistory,
                    key = { "history_${it.id}" }
                ) { item ->
                    MediaItemCard(
                        item = item,
                        onPause = { viewModel.pauseItem(item) },
                        onResume = { viewModel.resumeItem(item) },
                        onCancel = { viewModel.cancelItem(item) },
                        onRetry = { viewModel.retryItem(item) },
                        onOpen = {
                            val intent = viewModel.buildOpenIntent(item)
                            if (intent != null) {
                                runCatching { context.startActivity(intent) }.onFailure {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.error_no_app_to_open),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.error_file_not_found),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onShare = {
                            val intent = viewModel.buildShareIntent(item)
                            if (intent != null) {
                                val chooser = Intent.createChooser(
                                    intent,
                                    context.getString(R.string.action_share)
                                )
                                runCatching { context.startActivity(chooser) }
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.error_file_not_found),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onDelete = { itemPendingDelete = item }
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionSwitcher(
    selected: LibrarySection,
    musicCount: Int,
    videoCount: Int,
    filesCount: Int,
    onSelect: (LibrarySection) -> Unit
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
            SegmentButton(
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_tab_music"),
                label = "${stringResource(R.string.library_section_music)} ($musicCount)",
                selected = selected == LibrarySection.MUSIC,
                onClick = { onSelect(LibrarySection.MUSIC) }
            )
            SegmentButton(
                modifier = Modifier
                    .weight(1f)
                    .testTag("library_tab_video"),
                label = "${stringResource(R.string.library_section_video)} ($videoCount)",
                selected = selected == LibrarySection.VIDEO,
                onClick = { onSelect(LibrarySection.VIDEO) }
            )
            if (filesCount > 0 || selected == LibrarySection.FILES) {
                SegmentButton(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("library_tab_files"),
                    label = "${stringResource(R.string.library_section_files)} ($filesCount)",
                    selected = selected == LibrarySection.FILES,
                    onClick = { onSelect(LibrarySection.FILES) }
                )
            }
        }
    }
}

@Composable
private fun SegmentButton(
    modifier: Modifier = Modifier,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0f)
    val textColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun MediaItemCard(
    item: MediaItemEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    SectionCard(
        modifier = Modifier.testTag("library_item_${item.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when (item.mediaKind) {
                            MediaKind.AUDIO -> Icons.Rounded.AudioFile
                            MediaKind.VIDEO -> Icons.Rounded.VideoFile
                            MediaKind.OTHER -> Icons.Rounded.InsertDriveFile
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val sizeText = when {
                        item.totalBytes > 0L && item.status.isActive ->
                            "${FormatUtils.formatBytes(item.transferredBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}"
                        item.totalBytes > 0L -> FormatUtils.formatBytes(item.totalBytes)
                        item.transferredBytes > 0L -> FormatUtils.formatBytes(item.transferredBytes)
                        else -> stringResource(R.string.size_unknown)
                    }
                    val sourceLabel = when (item.direction) {
                        TransferDirection.DOWNLOAD -> stringResource(R.string.source_download)
                        TransferDirection.NEARBY_RECEIVE -> stringResource(R.string.source_received)
                        TransferDirection.NEARBY_SEND -> stringResource(R.string.source_sent)
                    }
                    Text(
                        text = "$sizeText • $sourceLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(status = item.status)
            }

            // Progress & metrics for active / paused items
            if (item.status.isActive) {
                if (item.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { item.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                } else if (item.status == TransferStatus.RUNNING) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val leftMetric = if (item.status == TransferStatus.RUNNING) {
                        "${item.progressPercent}% • ${FormatUtils.formatSpeed(item.speedBytesPerSec)}"
                    } else {
                        "${item.progressPercent}%"
                    }
                    Text(
                        text = leftMetric,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.status == TransferStatus.RUNNING && item.etaSeconds >= 0L) {
                        Text(
                            text = stringResource(
                                R.string.transfer_eta,
                                FormatUtils.formatEta(item.etaSeconds)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Localized error/pause note if applicable
            item.errorMessage?.let { code ->
                val note = when {
                    code == DownloadEngine.ERROR_WIFI_REQUIRED ->
                        stringResource(R.string.error_wifi_only_paused)
                    code == DownloadEngine.ERROR_NO_INTERNET ->
                        stringResource(R.string.error_no_internet)
                    code == DownloadEngine.ERROR_BLOCKED_SOURCE ->
                        stringResource(R.string.error_source_not_supported)
                    code.startsWith(DownloadEngine.ERROR_SERVER) ->
                        stringResource(R.string.error_server)
                    code == DownloadEngine.ERROR_STORAGE ->
                        stringResource(R.string.error_storage)
                    else -> code
                }
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Contextual action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (item.status) {
                    TransferStatus.RUNNING, TransferStatus.QUEUED -> {
                        if (item.direction == TransferDirection.DOWNLOAD) {
                            CompactActionButton(
                                modifier = Modifier.weight(1f),
                                icon = Icons.Rounded.Pause,
                                label = stringResource(R.string.action_pause),
                                onClick = onPause
                            )
                        }
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Close,
                            label = stringResource(R.string.action_cancel),
                            onClick = onCancel
                        )
                    }
                    TransferStatus.PAUSED -> {
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.PlayArrow,
                            label = stringResource(R.string.action_resume),
                            onClick = onResume
                        )
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Close,
                            label = stringResource(R.string.action_cancel),
                            onClick = onCancel
                        )
                    }
                    TransferStatus.FAILED, TransferStatus.CANCELLED -> {
                        if (item.direction == TransferDirection.DOWNLOAD) {
                            CompactActionButton(
                                modifier = Modifier.weight(1f),
                                icon = Icons.Rounded.Refresh,
                                label = stringResource(R.string.action_retry),
                                onClick = onRetry
                            )
                        }
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.action_delete),
                            onClick = onDelete
                        )
                    }
                    TransferStatus.COMPLETED -> {
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.OpenInNew,
                            label = stringResource(R.string.action_open),
                            onClick = onOpen
                        )
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Share,
                            label = stringResource(R.string.action_share),
                            onClick = onShare
                        )
                        CompactActionButton(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.action_delete),
                            onClick = onDelete
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactActionButton(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
