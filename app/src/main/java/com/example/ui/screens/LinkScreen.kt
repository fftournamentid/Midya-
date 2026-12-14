package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.MediaKind
import com.example.domain.DirectFileCandidate
import com.example.domain.FormatUtils
import com.example.domain.LinkCheckResult
import com.example.ui.components.FriendlyEmptyState
import com.example.ui.components.LinkSkeletonCard
import com.example.ui.components.SectionCard
import com.example.ui.theme.LocalMediaSaverColors
import com.example.ui.viewmodel.FormatFilter
import com.example.ui.viewmodel.LinkUiState
import com.example.ui.viewmodel.LinkViewModel

/**
 * Tab 1: Direct file link checker and download starter.
 */
@Composable
fun LinkScreen(
    viewModel: LinkViewModel,
    onRequestDownloadPermissionAndRun: (action: () -> Unit) -> Unit,
    onOpenLibrary: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current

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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // URL Input Card
            SectionCard {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = uiState.urlInput,
                        onValueChange = viewModel::onUrlInputChanged,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("link_url_input"),
                        placeholder = {
                            Text(text = stringResource(R.string.link_input_hint))
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        singleLine = false,
                        maxLines = 4,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Search
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboard?.hide()
                                viewModel.checkLink()
                            }
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipText = clipboard.getText()?.text.orEmpty()
                                if (clipText.isNotBlank()) {
                                    viewModel.onPasteText(clipText)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("link_paste_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_paste),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                keyboard?.hide()
                                viewModel.clearInput()
                            },
                            enabled = uiState.urlInput.isNotEmpty() || uiState.checkResult != null,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("link_clear_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_clear),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = {
                                keyboard?.hide()
                                viewModel.checkLink()
                            },
                            enabled = !uiState.isChecking && uiState.urlInput.isNotBlank(),
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("link_check_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_check),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Queued confirmation banner
            AnimatedVisibility(
                visible = uiState.downloadQueuedFileName != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                val extended = LocalMediaSaverColors.current
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = extended.success.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, extended.success.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = extended.success,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(
                                R.string.link_download_started,
                                uiState.downloadQueuedFileName.orEmpty()
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            viewModel.dismissQueuedBanner()
                            onOpenLibrary()
                        }) {
                            Text(text = stringResource(R.string.action_view))
                        }
                    }
                }
            }

            // Result / Skeleton / Empty State
            AnimatedContent(
                targetState = Pair(uiState.isChecking, uiState.checkResult),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "link_result_transition"
            ) { (checking, result) ->
                when {
                    checking -> {
                        LinkSkeletonCard()
                    }
                    result == null -> {
                        FriendlyEmptyState(
                            icon = Icons.Rounded.Link,
                            title = stringResource(R.string.link_empty_title),
                            subtitle = stringResource(R.string.link_empty_subtitle)
                        )
                    }
                    result is LinkCheckResult.Success -> {
                        DirectFileResultCard(
                            uiState = uiState,
                            onSelectFilter = viewModel::selectFormatFilter,
                            onSelectCandidate = viewModel::selectCandidate,
                            onDownloadClick = {
                                onRequestDownloadPermissionAndRun {
                                    viewModel.startSelectedDownload()
                                }
                            }
                        )
                    }
                    else -> {
                        LinkErrorCard(result = result)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectFileResultCard(
    uiState: LinkUiState,
    onSelectFilter: (FormatFilter) -> Unit,
    onSelectCandidate: (String) -> Unit,
    onDownloadClick: () -> Unit
) {
    val allFiles = uiState.allCandidates
    val filtered = uiState.filteredCandidates
    val selected = uiState.selectedCandidate
    val hasAudio = allFiles.any { it.mediaKind == MediaKind.AUDIO }
    val hasVideo = allFiles.any { it.mediaKind == MediaKind.VIDEO }

    SectionCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header summary of the selected direct file
            selected?.let { current ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when (current.mediaKind) {
                                MediaKind.AUDIO -> Icons.Rounded.AudioFile
                                MediaKind.VIDEO -> Icons.Rounded.VideoFile
                                MediaKind.OTHER -> Icons.Rounded.InsertDriveFile
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = current.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val typeLabel = when (current.mediaKind) {
                            MediaKind.AUDIO -> stringResource(R.string.type_audio)
                            MediaKind.VIDEO -> stringResource(R.string.type_video)
                            MediaKind.OTHER -> stringResource(R.string.type_file)
                        }
                        val sizeText = if (current.sizeBytes > 0L) {
                            FormatUtils.formatBytes(current.sizeBytes)
                        } else {
                            stringResource(R.string.size_unknown)
                        }
                        Text(
                            text = "$typeLabel • ${current.formatLabel} • $sizeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Format selector chips when server offers both Audio & Video direct files
            if (hasAudio && hasVideo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = uiState.formatFilter == FormatFilter.ALL,
                        onClick = { onSelectFilter(FormatFilter.ALL) },
                        label = { Text(stringResource(R.string.filter_all)) }
                    )
                    FilterChip(
                        selected = uiState.formatFilter == FormatFilter.VIDEO,
                        onClick = { onSelectFilter(FormatFilter.VIDEO) },
                        label = { Text(stringResource(R.string.filter_video_mp4)) }
                    )
                    FilterChip(
                        selected = uiState.formatFilter == FormatFilter.AUDIO,
                        onClick = { onSelectFilter(FormatFilter.AUDIO) },
                        label = { Text(stringResource(R.string.filter_audio_mp3)) }
                    )
                }
            }

            // Format & quality selection list (no transcoding — only server-provided direct files)
            Text(
                text = stringResource(R.string.link_select_file_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filtered.forEach { candidate ->
                    val isSelected = candidate.url == selected?.url
                    CandidateOptionRow(
                        candidate = candidate,
                        selected = isSelected,
                        onClick = { onSelectCandidate(candidate.url) }
                    )
                }
            }

            Button(
                onClick = onDownloadClick,
                enabled = selected != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("link_download_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_download),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun CandidateOptionRow(
    candidate: DirectFileCandidate,
    selected: Boolean,
    onClick: () -> Unit
) {
    val extended = LocalMediaSaverColors.current
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else extended.cardBorder
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                val qualityText = candidate.qualityLabel ?: stringResource(R.string.quality_original)
                Text(
                    text = "${candidate.formatLabel} • $qualityText",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = candidate.fileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (candidate.sizeBytes > 0L) {
                    FormatUtils.formatBytes(candidate.sizeBytes)
                } else {
                    stringResource(R.string.size_unknown)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun LinkErrorCard(result: LinkCheckResult) {
    val (title, message) = when (result) {
        LinkCheckResult.BlockedSource -> Pair(
            stringResource(R.string.error_source_not_supported),
            stringResource(R.string.error_source_not_supported_desc)
        )
        LinkCheckResult.InvalidUrl -> Pair(
            stringResource(R.string.error_invalid_url),
            stringResource(R.string.error_invalid_url_desc)
        )
        LinkCheckResult.NoInternet -> Pair(
            stringResource(R.string.error_no_internet),
            stringResource(R.string.error_no_internet_desc)
        )
        LinkCheckResult.NotDirectFile -> Pair(
            stringResource(R.string.error_not_direct_file),
            stringResource(R.string.error_not_direct_file_desc)
        )
        is LinkCheckResult.ServerError -> Pair(
            stringResource(R.string.error_server),
            if (result.code != null && result.code > 0) {
                stringResource(R.string.error_server_code_desc, result.code)
            } else {
                stringResource(R.string.error_server_desc)
            }
        )
        is LinkCheckResult.Success -> return
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_error_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
