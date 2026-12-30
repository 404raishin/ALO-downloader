package com.alo.downloader.core.engine

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GalleryDlArgsTest {
    private fun List<String>.valueOf(flag: String) = indexOf(flag).takeIf { it >= 0 }?.let { getOrNull(it + 1) }

    @Test
    fun `basic arguments end with url`() {
        val args = GalleryDlArgs.build(
            "https://www.pixiv.net/artworks/1",
            DownloadOptions(requestSleepSeconds = 1.5, proxy = "socks5://h:1"),
            File("/w"), File("/c.txt"), File("/a.sqlite3"),
        )
        assertEquals("https://www.pixiv.net/artworks/1", args.last())
        assertEquals(File("/w").absolutePath, args.valueOf("--directory"))
        assertEquals(File("/c.txt").absolutePath, args.valueOf("--cookies"))
        assertEquals(File("/a.sqlite3").absolutePath, args.valueOf("--download-archive"))
        assertEquals("1.5", args.valueOf("--sleep-request"))
        assertEquals("socks5://h:1", args.valueOf("--proxy"))
        assertTrue("output.mode=pipe" in args)
        assertTrue("fail fast on HTTP 429", "sleep-429=0" in args)
    }

    @Test
    fun `only gallery-dl custom args are used`() {
        val yt = GalleryDlArgs.build("u", DownloadOptions(customArgs = listOf("-x")), File("/w"))
        assertFalse("-x" in yt)
        val gdl = GalleryDlArgs.build("u", DownloadOptions(customArgs = listOf("--range", "1-2"), customArgsEngine = EngineType.GALLERY_DL), File("/w"))
        assertEquals("1-2", gdl.valueOf("--range"))
        assertEquals("1", GalleryDlArgs.build("u", DownloadOptions(requestSleepSeconds = 1.0), File("/w")).valueOf("--sleep-request"))
    }

    @Test
    fun `parses pipe output`() {
        assertEquals(GalleryDlOutput.Line.Downloaded("/w/a.jpg"), GalleryDlOutput.parse("out", "/w/a.jpg"))
        assertEquals(GalleryDlOutput.Line.Skipped("/w/b.jpg"), GalleryDlOutput.parse("out", "# /w/b.jpg"))
        assertEquals(GalleryDlOutput.Line.Downloaded("C:\\w\\a.jpg"), GalleryDlOutput.parse("out", "C:\\w\\a.jpg\r"))
        assertEquals(GalleryDlOutput.Line.Skipped("C:\\w\\b.jpg"), GalleryDlOutput.parse("out", "# C:\\w\\b.jpg"))
        assertEquals(GalleryDlOutput.Line.Log("[instagram][error] x"), GalleryDlOutput.parse("err", "[instagram][error] x"))
    }

    @Test
    fun `generic extractor is tried only for unsupported websites`() {
        val url = "https://example.com/page.html"
        assertTrue(GalleryDlGeneric.shouldTry(url, com.alo.downloader.core.model.Platform.GENERIC, com.alo.downloader.core.model.FailureReason.UNSUPPORTED_URL))
        assertFalse(GalleryDlGeneric.shouldTry(url, com.alo.downloader.core.model.Platform.GENERIC, com.alo.downloader.core.model.FailureReason.NETWORK))
        assertFalse(GalleryDlGeneric.shouldTry(url, com.alo.downloader.core.model.Platform.INSTAGRAM, com.alo.downloader.core.model.FailureReason.UNSUPPORTED_URL))
        assertFalse(GalleryDlGeneric.shouldTry("generic:$url", com.alo.downloader.core.model.Platform.GENERIC, com.alo.downloader.core.model.FailureReason.UNSUPPORTED_URL))
        assertEquals("generic:$url", GalleryDlGeneric.url(url))
        assertEquals("generic:$url", GalleryDlGeneric.url("generic:$url"))
        assertEquals(listOf("--filesize-min", "20k"), GalleryDlGeneric.extraArgs(DownloadOptions()))
        assertTrue(GalleryDlGeneric.extraArgs(DownloadOptions(playlistItems = "2")).isEmpty())
        val args = GalleryDlArgs.build(GalleryDlGeneric.url(url), DownloadOptions(), java.io.File("/w"), extraArgs = GalleryDlGeneric.extraArgs(DownloadOptions()))
        assertEquals(listOf("--filesize-min", "20k", "generic:$url"), args.takeLast(3))
    }

    @Test
    fun `Instagram keeps gallery-dl's own slower pace`() {
        val url = "https://www.instagram.com/stories/someone/"
        fun sleep(seconds: Double) = GalleryDlArgs.build(url, DownloadOptions(requestSleepSeconds = seconds), File("/w")).valueOf("--sleep-request")
        assertEquals(null, sleep(1.0))
        assertEquals("20", sleep(20.0))
        assertEquals(false, "--sleep-request" in GalleryDlArgs.listArgs(url, DownloadOptions(requestSleepSeconds = 1.0)))
    }

    private fun template(replace: Boolean, engine: EngineType = EngineType.GALLERY_DL) = DownloadOptions(
        rateLimit = "1M", requestSleepSeconds = 20.0, proxy = "socks5://h:1",
        customArgs = listOf("--no-skip"), customReplacesDefaults = replace, customArgsEngine = engine,
    )

    private fun full(options: DownloadOptions, url: String = "https://example.com/a") =
        GalleryDlArgs.build(url, options, File("/w"), File("/c.txt"), File("/a.sqlite3"))

    @Test
    fun `a replacing template drops the optional defaults and keeps what ALO needs`() {
        val optional = listOf("--download-archive", "--limit-rate", "--sleep-request")
        val args = full(template(replace = true))
        optional.forEach { assertFalse(it, it in args) }
        listOf("--directory", "--cookies", "--proxy", "output.mode=pipe", "--no-skip").forEach { assertTrue(it, it in args) }
        assertFalse("--sleep-request" in GalleryDlArgs.listArgs("https://example.com/a", template(replace = true)))
        // Added to the defaults, or written for yt-dlp: nothing is dropped.
        optional.forEach { assertTrue(it, it in full(template(replace = false))) }
        optional.forEach { assertTrue(it, it in full(template(replace = true, engine = EngineType.YT_DLP))) }
    }

    @Test
    fun `a replacing template never drops Instagram's pace`() {
        val args = full(template(replace = true), "https://www.instagram.com/someone/")
        assertEquals("20", args.valueOf("--sleep-request"))
        assertTrue("extractor.instagram.browser=chrome:windows" in args)
    }
}
