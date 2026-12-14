package com.example.domain

import com.example.data.local.MediaKind
import java.util.Locale

/**
 * Formatting and file-metadata utilities safe for 10 GB+ files (Long arithmetic).
 */
object FormatUtils {

    private val QUALITY_REGEX = Regex(
        """\b(2160p|1440p|1080p|720p|480p|360p|240p|4k|8k|320kbps|256kbps|192kbps|128kbps|96kbps|64kbps|hd|fhd|uhd)\b""",
        RegexOption.IGNORE_CASE
    )

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "—"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        if (gb < 1024.0) return String.format(Locale.US, "%.2f GB", gb)
        val tb = gb / 1024.0
        return String.format(Locale.US, "%.2f TB", tb)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0.0 MB/s"
        val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
        return if (mbPerSec >= 0.1) {
            String.format(Locale.US, "%.1f MB/s", mbPerSec)
        } else {
            val kbPerSec = bytesPerSec / 1024.0
            String.format(Locale.US, "%.0f KB/s", kbPerSec)
        }
    }

    fun formatEta(etaSeconds: Long): String {
        if (etaSeconds < 0L) return "--"
        if (etaSeconds < 60L) return "${etaSeconds}s"
        val minutes = etaSeconds / 60L
        val secs = etaSeconds % 60L
        if (minutes < 60L) return "${minutes}m ${secs}s"
        val hours = minutes / 60L
        val remMin = minutes % 60L
        return "${hours}h ${remMin}m"
    }

    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "flv", "ts")

    fun inferMediaKind(mimeType: String?, fileName: String): MediaKind {
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        if (mime.startsWith("audio/")) return MediaKind.AUDIO
        if (mime.startsWith("video/")) return MediaKind.VIDEO
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            ext in UrlValidator.AUDIO_EXTENSIONS -> MediaKind.AUDIO
            ext in VIDEO_EXTENSIONS -> MediaKind.VIDEO
            else -> MediaKind.OTHER
        }
    }

    fun inferFormatLabel(mimeType: String?, fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isNotBlank() && ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) {
            return ext.uppercase(Locale.US)
        }
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.contains("mp4") -> "MP4"
            mime.contains("matroska") || mime.contains("mkv") -> "MKV"
            mime.contains("webm") -> "WEBM"
            mime.contains("mpeg") || mime.contains("mp3") -> "MP3"
            mime.contains("aac") -> "AAC"
            mime.contains("mp4a") || mime.contains("m4a") -> "M4A"
            mime.contains("wav") -> "WAV"
            mime.contains("pdf") -> "PDF"
            mime.contains("zip") -> "ZIP"
            mime.contains("android.package-archive") -> "APK"
            mime.startsWith("image/") -> "IMAGE"
            mime.startsWith("audio/") -> "AUDIO"
            mime.startsWith("video/") -> "VIDEO"
            else -> "FILE"
        }
    }

    fun inferMimeFromExtension(fileName: String, fallback: String = "application/octet-stream"): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "opus" -> "audio/opus"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> fallback
        }
    }

    fun inferQualityLabel(fileName: String, url: String? = null): String? {
        val combined = "$fileName ${url.orEmpty()}"
        val match = QUALITY_REGEX.find(combined)?.value ?: return null
        return match.uppercase(Locale.US)
    }

    fun sanitizeFileName(rawName: String, fallbackExt: String? = null): String {
        val cleaned = rawName
            .substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .take(120)
        val base = cleaned.ifBlank { "media_${System.currentTimeMillis()}" }
        return if (!base.contains('.') && !fallbackExt.isNullOrBlank()) {
            "$base.${fallbackExt.lowercase(Locale.US)}"
        } else {
            base
        }
    }
}
