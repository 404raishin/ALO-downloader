package com.alo.downloader.core.telegram

import java.io.File

/** What "Skip already downloaded" remembers of Telegram: one line per saved file, like yt-dlp's archive. */
class TelegramArchive(private val file: File) {
    private val known: MutableSet<String> = if (file.isFile) file.readLines().toMutableSet() else mutableSetOf()

    @Synchronized
    operator fun contains(key: String): Boolean = key in known

    @Synchronized
    fun add(key: String) {
        if (known.add(key)) file.appendText("$key\n")
    }

    companion object {
        /** A message read with the user's account; it holds one file. */
        fun accountKey(chatId: Long, messageId: Long): String = "telegram $chatId/$messageId"

        /** File number [item] of a post read from the web preview. */
        fun previewKey(username: String, messageId: Long, item: Int): String =
            "telegram @${username.lowercase()}/$messageId $item"
    }
}

/** One file of the web preview: its address, its file name without extension and its archive key. */
data class TelegramPreviewFile(val url: String, val name: String, val archiveKey: String?)

/** The files of the post [link]. Numbered before any are skipped, so names do not shift between runs. */
fun TelegramEmbed.postFiles(link: TelegramLink.PublicPost): List<TelegramPreviewFile> {
    val base = "${link.username}_${link.messageId}"
    val seen = mutableMapOf<Long, Int>()
    return mediaUrls.mapIndexed { i, url ->
        val message = messageIds.getOrNull(i) ?: link.messageId
        val item = seen.merge(message, 1, Int::plus)!!
        TelegramPreviewFile(
            url = url,
            name = if (mediaUrls.size == 1) base else "${base}_${i + 1}",
            archiveKey = TelegramArchive.previewKey(link.username, message, item),
        )
    }
}

/** The last [limit] files of a channel's preview, named after their posts: new posts shift the numbers. */
fun TelegramEmbed.channelFiles(username: String, limit: Int): List<TelegramPreviewFile> {
    val seen = mutableMapOf<Long, Int>()
    return mediaUrls.mapIndexed { i, url ->
        val message = messageIds.getOrNull(i) ?: return@mapIndexed TelegramPreviewFile(url, "${username}_recent_${i + 1}", null)
        val item = seen.merge(message, 1, Int::plus)!!
        TelegramPreviewFile(
            url = url,
            name = "${username}_$message" + if (item > 1) "_$item" else "",
            archiveKey = TelegramArchive.previewKey(username, message, item),
        )
    }.takeLast(limit)
}
