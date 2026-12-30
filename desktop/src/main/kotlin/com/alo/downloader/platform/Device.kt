package com.alo.downloader.platform

import java.net.InetAddress

/** What Telegram shows in the user's list of devices. */
object Device {
    val model: String
        get() = System.getenv("COMPUTERNAME")?.ifBlank { null } ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "PC"
    val system: String get() = System.getProperty("os.name")
}

fun extensionForMimeType(mimeType: String): String? = EXTENSIONS[mimeType]

private val EXTENSIONS = mapOf(
    "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/pjpeg" to "jpg", "image/png" to "png", "image/apng" to "png",
    "image/gif" to "gif", "image/webp" to "webp", "image/avif" to "avif", "image/heic" to "heic", "image/heif" to "heif",
    "image/svg+xml" to "svg", "image/bmp" to "bmp", "image/x-ms-bmp" to "bmp", "image/tiff" to "tiff",
    "image/x-icon" to "ico", "image/vnd.microsoft.icon" to "ico", "image/jxl" to "jxl",
    "video/mp4" to "mp4", "video/x-m4v" to "m4v", "video/webm" to "webm", "video/quicktime" to "mov",
    "video/x-matroska" to "mkv", "video/3gpp" to "3gp", "video/mp2t" to "ts", "video/x-msvideo" to "avi",
    "video/x-flv" to "flv", "video/mpeg" to "mpeg", "video/ogg" to "ogv",
    "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/aac" to "aac",
    "audio/ogg" to "ogg", "audio/opus" to "opus", "audio/flac" to "flac", "audio/x-flac" to "flac",
    "audio/wav" to "wav", "audio/x-wav" to "wav", "audio/webm" to "weba",
    "application/pdf" to "pdf", "application/zip" to "zip", "application/ogg" to "ogg",
)
