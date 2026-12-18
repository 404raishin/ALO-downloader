package com.alo.downloader.core.picker

import com.alo.downloader.core.media.MediaInfo
import com.alo.downloader.core.model.EngineType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Turns each engine's own description of a link into a [MediaListing]. */
object MediaListings {

    /** yt-dlp `--dump-single-json --flat-playlist` output, already parsed. */
    fun fromYtDlp(info: MediaInfo): MediaListing {
        if (!info.isPlaylist) {
            val item = MediaItem(
                index = 1,
                kind = MediaKind.VIDEO,
                title = info.title,
                url = info.webpageUrl,
                thumbnailUrl = info.thumbnail,
                durationSeconds = info.durationSeconds,
            )
            return MediaListing(EngineType.YT_DLP, listOf(item), info.title)
        }
        val items = info.entries.map { e ->
            val kind = MediaKind.fromExtension(e.ext) ?: MediaKind.fromUrl(e.mediaUrl) ?: MediaKind.VIDEO
            MediaItem(
                index = e.index,
                // yt-dlp lists videos and audio; an unknown extension is most likely a video stream.
                kind = if (kind == MediaKind.OTHER) MediaKind.VIDEO else kind,
                title = e.title,
                url = e.mediaUrl ?: e.url,
                thumbnailUrl = e.thumbnail ?: e.mediaUrl?.takeIf { kind == MediaKind.IMAGE || kind == MediaKind.GIF },
                width = e.width,
                height = e.height,
                durationSeconds = e.durationSeconds,
                sizeBytes = e.sizeBytes,
            )
        }
        return MediaListing(EngineType.YT_DLP, items, info.title)
    }

    /** What gallery-dl's `-j -o output.jsonl=true` printed: one JSON message per line. */
    data class GalleryDlListing(
        val listing: MediaListing,
        /**
         * True when the link leads on to other links (a profile, a list of albums). gallery-dl
         * then counts items per child link, so picked numbers would not line up.
         */
        val hasChildLinks: Boolean,
    )

    private const val MSG_DIRECTORY = 2
    private const val MSG_URL = 3
    private const val MSG_QUEUE = 6
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun fromGalleryDl(lines: List<String>): GalleryDlListing {
        val items = mutableListOf<MediaItem>()
        var title: String? = null
        var queue = false
        for (line in lines) {
            val text = line.trim()
            if (!text.startsWith("[")) continue
            val msg = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: continue
            when ((msg.firstOrNull() as? JsonPrimitive)?.intOrNull) {
                MSG_DIRECTORY -> if (title == null) {
                    val kw = msg.getOrNull(1) as? JsonObject
                    title = kw?.let { it.str("title") ?: it.str("gallery_title") ?: it.str("album") }
                }
                MSG_URL -> {
                    val url = (msg.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: continue
                    val kw = msg.getOrNull(2) as? JsonObject
                    items += galleryDlItem(items.size + 1, url, kw)
                }
                MSG_QUEUE -> queue = true
            }
        }
        return GalleryDlListing(MediaListing(EngineType.GALLERY_DL, items, title), queue)
    }

    private fun galleryDlItem(index: Int, url: String, kw: JsonObject?): MediaItem {
        val ext = kw?.str("extension") ?: MediaKind.extensionOf(url)
        val kind = when {
            url.startsWith("ytdl:") -> MediaKind.VIDEO
            else -> MediaKind.fromExtension(ext) ?: MediaKind.OTHER
        }
        val name = kw?.str("filename")?.let { n -> if (ext != null) "$n.$ext" else n }
            ?: url.substringBefore('?').substringAfterLast('/').takeIf { it.isNotBlank() }
        val web = url.startsWith("http://") || url.startsWith("https://")
        return MediaItem(
            index = index,
            kind = kind,
            title = name,
            url = url.removePrefix("ytdl:"),
            thumbnailUrl = url.takeIf { web && (kind == MediaKind.IMAGE || kind == MediaKind.GIF) },
            width = kw?.int("width"),
            height = kw?.int("height"),
            durationSeconds = kw?.number("duration")?.toLong(),
            sizeBytes = kw?.number("filesize")?.toLong() ?: kw?.number("size")?.toLong(),
        )
    }

    /** A file on Telegram's public web preview. */
    data class WebFile(val url: String, val isVideo: Boolean, val thumbnailUrl: String? = null)

    fun fromTelegramPreview(files: List<WebFile>, title: String?): MediaListing = MediaListing(
        engine = EngineType.TELEGRAM,
        items = files.mapIndexed { i, f ->
            val kind = if (f.isVideo) MediaKind.VIDEO else MediaKind.fromUrl(f.url)?.takeIf { it != MediaKind.OTHER } ?: MediaKind.IMAGE
            MediaItem(
                index = i + 1,
                kind = kind,
                title = f.url.substringBefore('?').substringAfterLast('/'),
                url = f.url,
                thumbnailUrl = f.thumbnailUrl ?: f.url.takeIf { kind == MediaKind.IMAGE || kind == MediaKind.GIF },
            )
        },
        title = title,
    )

    /** A file of a Telegram message as TDLib describes it. */
    data class NamedFile(val name: String, val sizeBytes: Long?)

    fun fromTelegramFiles(files: List<NamedFile>, title: String?): MediaListing = MediaListing(
        engine = EngineType.TELEGRAM,
        items = files.mapIndexed { i, f ->
            MediaItem(
                index = i + 1,
                kind = MediaKind.fromUrl(f.name) ?: MediaKind.OTHER,
                title = f.name,
                sizeBytes = f.sizeBytes?.takeIf { it > 0 },
            )
        },
        title = title,
    )

    private fun JsonObject.prim(key: String): JsonPrimitive? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(key: String): String? = prim(key)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.number(key: String): Double? = prim(key)?.let { it.longOrNull?.toDouble() ?: it.doubleOrNull }
    private fun JsonObject.int(key: String): Int? = number(key)?.toInt()?.takeIf { it > 0 }
}
