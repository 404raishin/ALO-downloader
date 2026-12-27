package com.alo.downloader.core.telegram

import com.alo.downloader.core.picker.MediaListings

/** Media found on the public web preview of a Telegram post. */
data class TelegramEmbed(
    val mediaUrls: List<String>,
    val text: String?,
    val channelTitle: String?,
    /** True when the page says the media must be opened in the app (e.g. too large). */
    val needsApp: Boolean,
    /** The same files as [mediaUrls], in the same order, with their type and preview picture. */
    val files: List<MediaListings.WebFile> = mediaUrls.map { MediaListings.WebFile(it, isVideo = false) },
    /** The message each of [files] belongs to, where the page says so. */
    val messageIds: List<Long?> = emptyList(),
)

/**
 * Reads `https://t.me/<channel>/<id>?embed=1&mode=tme`, the widget page Telegram serves for
 * public posts, and extracts direct links to the photos and videos in it.
 */
object TelegramEmbedParser {
    private val tag = Regex("""<(a|div|video|i)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val classAttr = Regex("""class\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val hrefAttr = Regex("""\shref\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
    private val srcAttr = Regex("""\ssrc\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
    private val bgImage = Regex("""background-image\s*:\s*url\(\s*['"]?([^'")]+)['"]?\s*\)""", RegexOption.IGNORE_CASE)
    private val metaContent = { prop: String ->
        Regex("""<meta\s+(?:property|name)="$prop"\s+content="([^"]*)"""", RegexOption.IGNORE_CASE)
    }

    fun embedUrl(link: TelegramLink.PublicPost): String =
        "https://t.me/${link.username}/${link.messageId}?embed=1&mode=tme" + if (link.single) "&single=1" else ""

    /** Public web preview of a channel; lists its most recent posts. */
    fun channelPreviewUrl(username: String): String = "https://t.me/s/$username"

    fun parse(html: String): TelegramEmbed {
        val found = mutableListOf<Pair<MediaListings.WebFile, Long?>>()
        // The still frame of a video comes just before its <video> tag.
        var videoThumb: String? = null
        // So does the link around it, which names the message.
        var videoMessage: Long? = null
        for (match in tag.findAll(html)) {
            val element = match.value
            val classes = classAttr.find(element)?.groupValues?.get(1).orEmpty()
            when {
                match.groupValues[1].equals("video", true) &&
                    (classes.contains("message_video") || classes.contains("message_roundvideo")) ->
                    srcAttr.find(element)?.groupValues?.get(1)?.let {
                        found += MediaListings.WebFile(decode(it), isVideo = true, thumbnailUrl = videoThumb) to videoMessage
                        videoThumb = null
                        videoMessage = null
                    }
                classes.contains("tgme_widget_message_video_thumb") || classes.contains("tgme_widget_message_roundvideo_thumb") ->
                    videoThumb = bgImage.find(element)?.groupValues?.get(1)?.let(::decode)
                classes.contains("tgme_widget_message_video_player") || classes.contains("tgme_widget_message_roundvideo_player") ->
                    videoMessage = messageId(element)
                classes.contains("tgme_widget_message_photo_wrap") -> {
                    videoThumb = null
                    videoMessage = null
                    bgImage.find(element)?.groupValues?.get(1)?.let {
                        found += MediaListings.WebFile(decode(it), isVideo = false) to messageId(element)
                    }
                }
            }
        }
        val kept = found.distinctBy { it.first.url }.filter { it.first.url.startsWith("http") }
        val files = kept.map { it.first }
        val needsApp = html.contains("tgme_widget_message_video_player") && found.none { (it, _) -> it.url.contains(".mp4") || it.url.contains("video") } ||
            html.contains("Media is too big", ignoreCase = true) ||
            html.contains("tgme_widget_message_document", ignoreCase = true)
        return TelegramEmbed(
            mediaUrls = files.map { it.url },
            text = metaContent("og:description").find(html)?.groupValues?.get(1)?.let(::decode)?.takeIf { it.isNotBlank() },
            channelTitle = metaContent("og:title").find(html)?.groupValues?.get(1)?.let(::decode),
            needsApp = needsApp,
            files = files,
            messageIds = kept.map { it.second },
        )
    }

    private fun messageId(element: String): Long? =
        hrefAttr.find(element)?.let { TelegramLink.parse(decode(it.groupValues[1])) as? TelegramLink.PublicPost }?.messageId

    private fun decode(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
