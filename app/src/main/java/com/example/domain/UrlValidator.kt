package com.example.domain

import java.net.URI
import java.util.Locale

/**
 * Validates direct file URLs, extracts URLs from shared text, and enforces
 * the strict host blocklist before any network request is made.
 */
object UrlValidator {

    private val URL_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

    /**
     * Exact and subdomain blocklist (social and streaming platforms are not supported).
     */
    private val BLOCKED_DOMAINS = setOf(
        "youtube.com",
        "youtu.be",
        "googlevideo.com",
        "ytimg.com",
        "facebook.com",
        "fb.watch",
        "fbcdn.net",
        "instagram.com",
        "cdninstagram.com",
        "pinimg.com",
        "tiktok.com",
        "tiktokcdn.com",
        "x.com",
        "twitter.com",
        "twimg.com"
    )

    val SUPPORTED_MEDIA_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mp3", "m4a", "aac", "wav"
    )

    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus")

    /**
     * Extracts the first HTTP/HTTPS URL from shared or pasted text.
     */
    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        return URL_REGEX.find(rawText)?.value?.trimEnd('.', ',', ';', ')', ']', '"', '\'')
    }

    /**
     * Extracts all unique HTTP/HTTPS URLs from pasted or shared text.
     */
    fun extractAllUrls(rawText: String?): List<String> {
        if (rawText.isNullOrBlank()) return emptyList()
        return URL_REGEX.findAll(rawText)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '"', '\'') }
            .distinct()
            .toList()
    }

    /**
     * Parses and validates that the input is a syntactically valid http(s) URL with a non-empty host.
     */
    fun parseHttpUri(rawUrl: String): URI? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US)
            val host = uri.host?.lowercase(Locale.US)
            if ((scheme == "http" || scheme == "https") && !host.isNullOrBlank() && host.contains('.')) {
                uri
            } else {
                null
            }
        }.getOrNull()
    }

    /**
     * Returns true if the URL's host matches any blocked domain or subdomain,
     * including all pinterest.* top-level and country domains.
     */
    fun isBlockedUrl(rawUrl: String): Boolean {
        val host = parseHttpUri(rawUrl)?.host ?: return false
        return isBlockedHost(host)
    }

    /**
     * Checks whether a normalized host matches the blocklist.
     */
    fun isBlockedHost(rawHost: String?): Boolean {
        if (rawHost.isNullOrBlank()) return false
        val host = rawHost.trim().trimEnd('.').lowercase(Locale.US)

        // Match all Pinterest domains (pinterest.com, in.pinterest.com, pinterest.co.uk, etc.)
        if (host == "pinterest" ||
            host.startsWith("pinterest.") ||
            host.contains(".pinterest.")
        ) {
            return true
        }

        return BLOCKED_DOMAINS.any { blocked ->
            host == blocked || host.endsWith(".$blocked")
        }
    }

    /**
     * Returns the lowercased file extension from a URL path if present.
     */
    fun extractPathExtension(url: String): String? {
        val path = parseHttpUri(url)?.path ?: return null
        val lastSegment = path.substringAfterLast('/', "")
        val dotIndex = lastSegment.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == lastSegment.lastIndex) return null
        return lastSegment.substring(dotIndex + 1).lowercase(Locale.US)
    }

    fun hasSupportedMediaExtension(url: String): Boolean {
        val ext = extractPathExtension(url) ?: return false
        return ext in SUPPORTED_MEDIA_EXTENSIONS
    }
}
