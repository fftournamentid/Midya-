package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.MediaKind
import com.example.domain.DirectFileCandidate
import com.example.domain.DirectLinkChecker
import com.example.domain.LinkCheckResult
import com.example.domain.UrlValidator
import com.example.service.DownloadEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class FormatFilter {
    ALL,
    AUDIO,
    VIDEO
}

data class LinkUiState(
    val urlInput: String = "",
    val isChecking: Boolean = false,
    val checkResult: LinkCheckResult? = null,
    val formatFilter: FormatFilter = FormatFilter.ALL,
    val selectedCandidateUrl: String? = null,
    val downloadQueuedFileName: String? = null
) {
    val allCandidates: List<DirectFileCandidate>
        get() = (checkResult as? LinkCheckResult.Success)?.files.orEmpty()

    val filteredCandidates: List<DirectFileCandidate>
        get() = when (formatFilter) {
            FormatFilter.ALL -> allCandidates
            FormatFilter.AUDIO -> allCandidates.filter { it.mediaKind == MediaKind.AUDIO }
            FormatFilter.VIDEO -> allCandidates.filter { it.mediaKind == MediaKind.VIDEO }
        }

    val selectedCandidate: DirectFileCandidate?
        get() = filteredCandidates.firstOrNull { it.url == selectedCandidateUrl }
            ?: filteredCandidates.firstOrNull()
}

/**
 * ViewModel for the Link tab: handles manual paste/input, incoming ACTION_SEND links,
 * blocklist enforcement, direct file probing, format/quality selection, and download queuing.
 */
class LinkViewModel(
    private val linkChecker: DirectLinkChecker,
    private val downloadEngine: DownloadEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(LinkUiState())
    val uiState: StateFlow<LinkUiState> = _uiState.asStateFlow()

    fun onUrlInputChanged(value: String) {
        _uiState.update {
            it.copy(
                urlInput = value,
                downloadQueuedFileName = null
            )
        }
    }

    fun onPasteText(pasted: String) {
        val extracted = UrlValidator.extractAllUrls(pasted).joinToString("\n").ifBlank { pasted.trim() }
        _uiState.update {
            it.copy(
                urlInput = extracted,
                checkResult = null,
                selectedCandidateUrl = null,
                downloadQueuedFileName = null
            )
        }
    }

    /**
     * Handles incoming ACTION_SEND text/plain share intents: extracts the first URL,
     * pre-fills the input field, and immediately runs the exact same checks as manual input.
     */
    fun handleSharedText(sharedText: String) {
        val firstUrl = UrlValidator.extractFirstUrl(sharedText) ?: sharedText.trim()
        _uiState.update {
            it.copy(
                urlInput = firstUrl,
                checkResult = null,
                selectedCandidateUrl = null,
                formatFilter = FormatFilter.ALL,
                downloadQueuedFileName = null
            )
        }
        checkLink()
    }

    fun clearInput() {
        _uiState.value = LinkUiState()
    }

    fun checkLink() {
        val input = _uiState.value.urlInput.trim()
        if (input.isEmpty()) {
            _uiState.update { it.copy(checkResult = LinkCheckResult.InvalidUrl) }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isChecking = true,
                    checkResult = null,
                    selectedCandidateUrl = null,
                    formatFilter = FormatFilter.ALL,
                    downloadQueuedFileName = null
                )
            }
            val result = linkChecker.checkInput(input)
            val firstCandidate = (result as? LinkCheckResult.Success)?.files?.firstOrNull()
            _uiState.update {
                it.copy(
                    isChecking = false,
                    checkResult = result,
                    selectedCandidateUrl = firstCandidate?.url
                )
            }
        }
    }

    fun selectFormatFilter(filter: FormatFilter) {
        _uiState.update { current ->
            val next = current.copy(formatFilter = filter)
            val validSelected = next.filteredCandidates.firstOrNull { it.url == current.selectedCandidateUrl }
                ?: next.filteredCandidates.firstOrNull()
            next.copy(selectedCandidateUrl = validSelected?.url)
        }
    }

    fun selectCandidate(url: String) {
        _uiState.update { it.copy(selectedCandidateUrl = url) }
    }

    fun startSelectedDownload(onStarted: () -> Unit = {}) {
        val candidate = _uiState.value.selectedCandidate ?: return
        viewModelScope.launch {
            downloadEngine.enqueue(candidate)
            _uiState.update { it.copy(downloadQueuedFileName = candidate.fileName) }
            onStarted()
        }
    }

    fun dismissQueuedBanner() {
        _uiState.update { it.copy(downloadQueuedFileName = null) }
    }

    companion object {
        fun factory(
            linkChecker: DirectLinkChecker,
            downloadEngine: DownloadEngine
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LinkViewModel(linkChecker, downloadEngine) as T
            }
        }
    }
}
