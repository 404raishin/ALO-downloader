package com.alo.downloader.core.picker

import com.alo.downloader.core.model.EngineType
import java.net.URI

/** What kind of file a listed item is, as far as the listing can tell. */
enum class MediaKind {
    VIDEO, GIF, IMAGE, AUDIO, OTHER;

    companion object {
        private val video = setOf("mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "ts", "m3u8", "mpd", "gifv")
        private val image = setOf("jpg", "jpeg", "png", "webp", "avif", "heic", "heif", "bmp", "tif", "tiff", "svg", "ico", "jxl")
        private val audio = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav")

        fun fromExtension(ext: String?): MediaKind? = when (ext?.lowercase()?.trim()?.removePrefix(".")) {
            null, "" -> null
            "gif" -> GIF
            in video -> VIDEO
            in image -> IMAGE
            in audio -> AUDIO
            else -> OTHER
        }

        /** Extension of the last path segment of [url] (query and fragment ignored), or null. */
        fun extensionOf(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val path = runCatching { URI(url.trim()).path }.getOrNull()
                ?: url.substringBefore('?').substringBefore('#')
            val name = path.substringAfterLast('/')
            if ('.' !in name) return null
            return name.substringAfterLast('.').lowercase().takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
        }

        fun fromUrl(url: String?): MediaKind? = fromExtension(extensionOf(url))
    }
}

/**
 * One file (or one entry) an engine would download for a link. [index] is 1-based and counts
 * in the engine's own order, which is what `--playlist-items` / `--range` refer to.
 */
data class MediaItem(
    val index: Int,
    val kind: MediaKind,
    val title: String? = null,
    /** Direct link to the file when the listing knows it. */
    val url: String? = null,
    /** Picture to show in the picker; for images this is usually the file itself. */
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationSeconds: Long? = null,
    val sizeBytes: Long? = null,
)

/** Everything [engine] found behind one link, in download order. */
data class MediaListing(
    val engine: EngineType,
    val items: List<MediaItem>,
    val title: String? = null,
)
