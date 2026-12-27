package com.alo.downloader.core.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TelegramArchiveTest {
    @get:Rule val folder = TemporaryFolder()

    private fun photo(href: String, n: Int) =
        """<a class="tgme_widget_message_photo_wrap" href="$href" style="background-image:url('https://cdn/$n.jpg')"></a>"""

    private fun video(href: String, n: Int) =
        """<a class="tgme_widget_message_video_player" href="$href"><video src="https://cdn/$n.mp4" class="tgme_widget_message_video"></video></a>"""

    private val album = TelegramEmbedParser.parse(
        photo("https://t.me/Durov/42?single", 1) + video("https://t.me/Durov/43?single", 2) + photo("https://t.me/Durov/44?single", 3),
    )

    @Test
    fun `remembers added files across runs`() {
        val file = folder.root.resolve("telegram.txt")
        val key = TelegramArchive.accountKey(-1001234567890, 55)
        assertFalse(key in TelegramArchive(file))
        TelegramArchive(file).apply { add(key); add(key) }
        val later = TelegramArchive(file)
        assertTrue(key in later)
        assertFalse(TelegramArchive.accountKey(-1001234567890, 5) in later)
        assertEquals(listOf(key), file.readLines())
    }

    @Test
    fun `an album item has the same key whichever way it was linked`() {
        val whole = album.postFiles(TelegramLink.PublicPost("Durov", 42, false))
        val second = TelegramEmbedParser.parse(video("https://t.me/durov/43?single", 2)).postFiles(TelegramLink.PublicPost("durov", 43, true))
        assertEquals(3, whole.map { it.archiveKey }.toSet().size)
        assertEquals(second.single().archiveKey, whole[1].archiveKey)
        assertEquals(second.single().archiveKey, album.channelFiles("durov", 30)[1].archiveKey)
    }

    @Test
    fun `files of a page without message links still get their own keys`() {
        val same = TelegramEmbedParser.parse(photo("#", 1) + photo("#", 2)).postFiles(TelegramLink.PublicPost("durov", 42, false))
        assertEquals(listOf("durov_42_1", "durov_42_2"), same.map { it.name })
        assertEquals(2, same.map { it.archiveKey }.toSet().size)
        assertNull(TelegramEmbedParser.parse(photo("#", 1)).channelFiles("durov", 5).single().archiveKey)
    }

    @Test
    fun `channel files are named after their posts, newest last`() {
        assertEquals(listOf("Durov_43", "Durov_44"), album.channelFiles("Durov", 2).map { it.name })
        assertEquals(listOf("https://cdn/2.mp4", "https://cdn/3.jpg"), album.channelFiles("Durov", 2).map { it.url })
    }
}
