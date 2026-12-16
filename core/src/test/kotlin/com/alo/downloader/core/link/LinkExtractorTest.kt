package com.alo.downloader.core.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkExtractorTest {
    @Test
    fun `extracts link from shared text`() {
        val text = "Check out this video! https://youtu.be/dQw4w9WgXcQ?si=abc via YouTube."
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc", LinkExtractor.extractFirst(text))
    }

    @Test
    fun `chinese punctuation terminates link`() {
        val text = "看看这个https://www.bilibili.com/video/BV1xx411c7mD，很好看"
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD", LinkExtractor.extractFirst(text))
    }

    @Test
    fun `multiple links and www prefix`() {
        val text = "a https://x.com/u/status/1 b www.instagram.com/p/abc/ c https://x.com/u/status/1"
        assertEquals(
            listOf("https://x.com/u/status/1", "https://www.instagram.com/p/abc/"),
            LinkExtractor.extractAll(text),
        )
    }

    @Test
    fun `accepts known platforms without scheme`() {
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ"), LinkExtractor.extractAll("youtu.be/dQw4w9WgXcQ"))
        assertEquals(
            listOf("https://m.youtube.com/watch?v=x", "https://instagram.com/p/abc/"),
            LinkExtractor.extractAll("see m.youtube.com/watch?v=x and instagram.com/p/abc/"),
        )
        // Not doubled when the scheme is present, and unknown bare domains are left alone.
        assertEquals(listOf("https://x.com/u/status/1"), LinkExtractor.extractAll("https://x.com/u/status/1"))
        assertEquals(emptyList<String>(), LinkExtractor.extractAll("example.org/page and me@x.com/a"))
    }

    @Test
    fun `rejects non links`() {
        assertNull(LinkExtractor.extractFirst("hello world"))
        assertNull(LinkExtractor.extractFirst(null))
    }

    @Test
    fun `host without www`() {
        assertEquals("instagram.com", LinkExtractor.hostOf("https://www.instagram.com/p/x"))
    }

    @Test
    fun `keeps the query of links copied from the platform apps`() {
        val cases = mapOf(
            "https://www.instagram.com/reel/C9aBcD/?igsh=MWx0bnV6dGZ3bGg2Yw==" to "https://www.instagram.com/reel/C9aBcD/?igsh=MWx0bnV6dGZ3bGg2Yw==",
            "https://x.com/SpaceX/status/1?s=46&t=AbC-123" to "https://x.com/SpaceX/status/1?s=46&t=AbC-123",
            "https://www.facebook.com/share/v/1AbCd2EfG/?mibextid=wwXIfr" to "https://www.facebook.com/share/v/1AbCd2EfG/?mibextid=wwXIfr",
            "https://vt.tiktok.com/ZSabc123/ " to "https://vt.tiktok.com/ZSabc123/",
            "【标题-哔哩哔哩】 https://b23.tv/AbCdEf" to "https://b23.tv/AbCdEf",
        )
        for ((text, link) in cases) assertEquals(text, link, LinkExtractor.extractFirst(text))
    }

    @Test
    fun `characters java URI rejects are percent encoded instead of dropping the link`() {
        assertEquals("https://example.com/a%7Cb?q=%5E1", LinkExtractor.extractFirst("https://example.com/a|b?q=^1"))
        assertEquals("https://example.com/%7Bid%7D/x", LinkExtractor.extractFirst("https://example.com/{id}/x"))
    }
}
