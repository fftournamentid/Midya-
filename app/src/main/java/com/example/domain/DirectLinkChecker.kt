package com.example.domain

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.local.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Metadata for a verified direct media file offered by a server.
 */
data class DirectFileCandidate(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val formatLabel: String,
    val mediaKind: MediaKind,
    val sizeBytes: Long,
    val qualityLabel: String? = null,
    val supportsRange: Boolean = false
)

/**
 * Outcome of validating and probing a direct file URL.
 */
sealed class LinkCheckResult {
    data class Success(val files: List<DirectFileCandidate>) : LinkCheckResult()
    data object BlockedSource : LinkCheckResult()
    data object InvalidUrl : LinkCheckResult()
    data object NoInternet : LinkCheckResult()
    data object NotDirectFile : LinkCheckResult()
    data class ServerError(val code: Int? = null, val message: String? = null) : LinkCheckResult()
}

/**
 * Probes direct media file links with OkHttp (HEAD with fallback to GET Range: bytes=0-0).
 * Strictly enforces the blocklist before any request and after redirects.
 */
class DirectLinkChecker(
    private val context: Context,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {

    suspend fun checkInput(rawInput: String): LinkCheckResult = withContext(Dispatchers.IO) {
        val urls = UrlValidator.extractAllUrls(rawInput)
        if (urls.isEmpty()) {
            // If user typed a bare domain or malformed URL, still check blocklist first
            val trimmed = rawInput.trim()
            if (trimmed.isNotEmpty() && UrlValidator.isBlockedUrl("https://$trimmed")) {
                return@withContext LinkCheckResult.BlockedSource
            }
            return@withContext LinkCheckResult.InvalidUrl
        }

        // Enforce host blocklist BEFORE any network request
        for (url in urls) {
            if (UrlValidator.parseHttpUri(url) == null) {
                return@withContext LinkCheckResult.InvalidUrl
            }
            if (UrlValidator.isBlockedUrl(url)) {
                return@withContext LinkCheckResult.BlockedSource
            }
        }

        if (!isNetworkAvailable()) {
            return@withContext LinkCheckResult.NoInternet
        }

        val candidates = mutableListOf<DirectFileCandidate>()
        val seenUrls = mutableSetOf<String>()
        var lastError: LinkCheckResult? = null

        for (url in urls.take(5)) {
            when (val probe = probeSingleUrl(url, inspectAlternates = true)) {
                is ProbeOutcome.Found -> {
                    for (item in probe.candidates) {
                        if (seenUrls.add(item.url)) {
                            candidates.add(item)
                        }
                    }
                }
                is ProbeOutcome.Blocked -> return@withContext LinkCheckResult.BlockedSource
                is ProbeOutcome.NotDirect -> if (lastError == null) lastError = LinkCheckResult.NotDirectFile
                is ProbeOutcome.ServerErr -> lastError = LinkCheckResult.ServerError(probe.code, probe.message)
                is ProbeOutcome.NoNet -> return@withContext LinkCheckResult.NoInternet
            }
        }

        if (candidates.isNotEmpty()) {
            LinkCheckResult.Success(candidates)
        } else {
            lastError ?: LinkCheckResult.NotDirectFile
        }
    }

    private sealed class ProbeOutcome {
        data class Found(val candidates: List<DirectFileCandidate>) : ProbeOutcome()
        data object Blocked : ProbeOutcome()
        data object NotDirect : ProbeOutcome()
        data object NoNet : ProbeOutcome()
        data class ServerErr(val code: Int?, val message: String?) : ProbeOutcome()
    }

    private fun probeSingleUrl(url: String, inspectAlternates: Boolean): ProbeOutcome {
        // 1. Try HTTP HEAD first
        val headResult = executeProbe(url, useRangeGet = false)
        val effective = when (headResult) {
            is RawProbe.Blocked -> return ProbeOutcome.Blocked
            is RawProbe.NetworkError -> return ProbeOutcome.NoNet
            is RawProbe.Success -> headResult
            is RawProbe.FallbackNeeded -> executeProbe(url, useRangeGet = true)
            is RawProbe.HttpError -> {
                // Some servers reject HEAD with 403/405/501; fall back to Range GET
                if (headResult.code in setOf(400, 403, 405, 501)) {
                    executeProbe(url, useRangeGet = true)
                } else {
                    return ProbeOutcome.ServerErr(headResult.code, headResult.message)
                }
            }
        }

        return when (effective) {
            is RawProbe.Blocked -> ProbeOutcome.Blocked
            is RawProbe.NetworkError -> ProbeOutcome.NoNet
            is RawProbe.HttpError -> ProbeOutcome.ServerErr(effective.code, effective.message)
            is RawProbe.FallbackNeeded -> ProbeOutcome.NotDirect
            is RawProbe.Success -> {
                val primary = effective.candidate ?: return ProbeOutcome.NotDirect
                val results = mutableListOf(primary)

                // If server exposes alternate direct files via RFC 5988 Link headers, probe them too
                if (inspectAlternates && effective.alternateUrls.isNotEmpty()) {
                    for (altUrl in effective.alternateUrls.take(6)) {
                        if (altUrl == primary.url || UrlValidator.isBlockedUrl(altUrl)) continue
                        val altProbe = probeSingleUrl(altUrl, inspectAlternates = false)
                        if (altProbe is ProbeOutcome.Found) {
                            results.addAll(altProbe.candidates)
                        }
                    }
                }
                ProbeOutcome.Found(results)
            }
        }
    }

    private sealed class RawProbe {
        data class Success(
            val candidate: DirectFileCandidate?,
            val alternateUrls: List<String>
        ) : RawProbe()

        data object FallbackNeeded : RawProbe()
        data object Blocked : RawProbe()
        data object NetworkError : RawProbe()
        data class HttpError(val code: Int, val message: String?) : RawProbe()
    }

    private fun executeProbe(url: String, useRangeGet: Boolean): RawProbe {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "MediaSaver/1.0 (Android)")

        if (useRangeGet) {
            requestBuilder.get().header("Range", "bytes=0-0")
        } else {
            requestBuilder.head()
        }

        return try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val finalUrl = response.request.url.toString()
                // Re-check final redirected host against blocklist
                if (UrlValidator.isBlockedHost(response.request.url.host)) {
                    return RawProbe.Blocked
                }

                if (!response.isSuccessful && response.code != 206) {
                    return RawProbe.HttpError(response.code, response.message)
                }

                val rawContentType = response.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase(Locale.US)
                    .orEmpty()

                val disposition = response.header("Content-Disposition").orEmpty()
                val isAttachment = disposition.contains("attachment", ignoreCase = true) ||
                    disposition.contains("filename", ignoreCase = true)

                val isHtmlOrWebPage = rawContentType.startsWith("text/html") ||
                    rawContentType == "application/xhtml+xml"
                val isDirectFileMime = rawContentType.startsWith("video/") ||
                    rawContentType.startsWith("audio/") ||
                    rawContentType.startsWith("image/") ||
                    rawContentType == "application/octet-stream" ||
                    rawContentType == "application/pdf" ||
                    rawContentType == "application/zip" ||
                    rawContentType == "application/x-rar-compressed" ||
                    rawContentType == "application/x-7z-compressed" ||
                    rawContentType == "application/vnd.android.package-archive" ||
                    (rawContentType.startsWith("application/") && !rawContentType.contains("json") && !rawContentType.contains("xml"))

                val pathExt = UrlValidator.extractPathExtension(finalUrl)
                    ?: UrlValidator.extractPathExtension(url)
                val hasMediaOrFileExt = UrlValidator.hasSupportedMediaExtension(finalUrl) ||
                    UrlValidator.hasSupportedMediaExtension(url) ||
                    (pathExt != null && pathExt !in setOf("html", "htm", "php", "asp", "aspx", "jsp"))

                // If HEAD returned no helpful headers, try Range GET once
                if (!useRangeGet && !isDirectFileMime && !hasMediaOrFileExt && !isAttachment && rawContentType.isBlank()) {
                    return RawProbe.FallbackNeeded
                }

                // Reject HTML web pages; accept any direct file response
                if (isHtmlOrWebPage || (!isDirectFileMime && !hasMediaOrFileExt && !isAttachment)) {
                    return RawProbe.Success(candidate = null, alternateUrls = emptyList())
                }

                val sizeBytes = parseTotalSize(response)
                if (!useRangeGet && sizeBytes < 0L) {
                    // Range GET 0-0 often returns Content-Range with total size when HEAD omits Content-Length
                    val rangeRetry = executeProbe(finalUrl, useRangeGet = true)
                    if (rangeRetry is RawProbe.Success && rangeRetry.candidate != null) {
                        return rangeRetry
                    }
                }

                val fileName = extractFileName(response, finalUrl, rawContentType)
                val effectiveMime = if (rawContentType.isNotBlank() && rawContentType != "application/octet-stream") {
                    rawContentType
                } else {
                    FormatUtils.inferMimeFromExtension(fileName, rawContentType.ifBlank { "application/octet-stream" })
                }
                val formatLabel = FormatUtils.inferFormatLabel(effectiveMime, fileName)
                val mediaKind = FormatUtils.inferMediaKind(effectiveMime, fileName)
                val qualityLabel = FormatUtils.inferQualityLabel(fileName, finalUrl)
                val supportsRange = response.code == 206 ||
                    response.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true

                val alternates = parseAlternateLinks(response)

                RawProbe.Success(
                    candidate = DirectFileCandidate(
                        url = finalUrl,
                        fileName = fileName,
                        mimeType = effectiveMime,
                        formatLabel = formatLabel,
                        mediaKind = mediaKind,
                        sizeBytes = sizeBytes,
                        qualityLabel = qualityLabel,
                        supportsRange = supportsRange
                    ),
                    alternateUrls = alternates
                )
            }
        } catch (_: IOException) {
            RawProbe.NetworkError
        } catch (_: Exception) {
            RawProbe.HttpError(0, null)
        }
    }

    private fun parseTotalSize(response: Response): Long {
        // Content-Range: bytes 0-0/123456789
        response.header("Content-Range")?.let { range ->
            val totalPart = range.substringAfter('/', "").trim()
            if (totalPart.isNotEmpty() && totalPart != "*") {
                totalPart.toLongOrNull()?.let { if (it >= 0L) return it }
            }
        }
        // Only trust Content-Length on 200 OK (not 206 single-byte response)
        if (response.code != 206) {
            response.header("Content-Length")?.trim()?.toLongOrNull()?.let {
                if (it >= 0L) return it
            }
        }
        return -1L
    }

    private fun extractFileName(response: Response, finalUrl: String, contentType: String): String {
        val disposition = response.header("Content-Disposition")
        if (!disposition.isNullOrBlank()) {
            // Try RFC 5987 filename*=UTF-8''...
            val starMatch = Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')([^;\r\n]+)""")
                .find(disposition)?.groupValues?.getOrNull(1)
            if (!starMatch.isNullOrBlank()) {
                val decoded = runCatching { URLDecoder.decode(starMatch.trim('"'), "UTF-8") }
                    .getOrDefault(starMatch)
                return FormatUtils.sanitizeFileName(decoded, extensionForMime(contentType))
            }
            val plainMatch = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""")
                .find(disposition)?.groupValues?.getOrNull(1)
            if (!plainMatch.isNullOrBlank()) {
                return FormatUtils.sanitizeFileName(plainMatch, extensionForMime(contentType))
            }
        }

        val pathName = UrlValidator.parseHttpUri(finalUrl)?.path
            ?.substringAfterLast('/')
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .orEmpty()

        return FormatUtils.sanitizeFileName(pathName, extensionForMime(contentType))
    }

    private fun extensionForMime(mimeType: String): String? = when {
        mimeType.contains("mp4") && mimeType.startsWith("video/") -> "mp4"
        mimeType.contains("matroska") -> "mkv"
        mimeType.contains("webm") -> "webm"
        mimeType.contains("mpeg") || mimeType.contains("mp3") -> "mp3"
        mimeType.contains("mp4") && mimeType.startsWith("audio/") -> "m4a"
        mimeType.contains("aac") -> "aac"
        mimeType.contains("wav") -> "wav"
        else -> null
    }

    private fun parseAlternateLinks(response: Response): List<String> {
        val headers = response.headers("Link")
        if (headers.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        val regex = Regex("""<([^>]+)>[^,]*rel\s*=\s*"?alternate"?""", RegexOption.IGNORE_CASE)
        for (header in headers) {
            regex.findAll(header).forEach { match ->
                val resolved = response.request.url.resolve(match.groupValues[1])?.toString()
                if (resolved != null && !UrlValidator.isBlockedUrl(resolved)) {
                    result.add(resolved)
                }
            }
        }
        return result
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
