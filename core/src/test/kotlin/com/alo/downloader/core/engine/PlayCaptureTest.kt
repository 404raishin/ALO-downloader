package com.alo.downloader.core.engine

import com.alo.downloader.core.media.MediaFormat
import com.alo.downloader.core.media.MediaInfo
import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayCaptureTest {
    private fun f(id: String, h: Int?, v: String? = null, a: String? = null) = MediaFormat(id, "mp4", null, null, h, null, v, a, null, null)
    private fun info(vararg formats: MediaFormat) =
        MediaInfo(null, "t", null, null, null, null, null, formats.toList(), emptyList(), emptyList(), false, emptyList())

    @Test
    fun `recognises manifest urls only`() {
        assertTrue(PlayCapture.isManifestUrl("https://cdn.example.com/v/master.m3u8?token=abc"))
        assertTrue(PlayCapture.isManifestUrl("http://cdn.example.com/v/stream.MPD"))
        assertFalse(PlayCapture.isManifestUrl("https://cdn.example.com/v/clip.mp4"))
        assertFalse(PlayCapture.isManifestUrl("https://example.com/page?file=a.m3u8"))
        assertFalse(PlayCapture.isManifestUrl("blob:https://example.com/abc"))
        assertFalse(PlayCapture.isManifestUrl("not a url"))
    }

    @Test
    fun `master lists come first, duplicates dropped, limited`() {
        val urls = listOf(
            "https://c.example.com/480/chunklist.m3u8",
            "https://c.example.com/master.m3u8?t=1",
            "https://c.example.com/480/chunklist.m3u8",
            "https://c.example.com/720/chunklist.m3u8",
            "https://c.example.com/1080/chunklist.m3u8",
            "https://c.example.com/thumb.jpg",
        )
        assertEquals(
            listOf(
                "https://c.example.com/master.m3u8?t=1",
                "https://c.example.com/480/chunklist.m3u8",
                "https://c.example.com/720/chunklist.m3u8",
            ),
            PlayCapture.candidates(urls),
        )
    }

    @Test
    fun `heights ignore audio and unknown sizes`() {
        val i = info(f("a", null, "none", "mp4a"), f("1", 480, "avc1", "mp4a"), f("2", 2160), f("3", 480, "avc1", "none"), f("4", null))
        assertEquals(listOf(480, 2160), PlayCapture.heights(i))
        assertEquals(emptyList<Int>(), PlayCapture.heights(null))
    }

    @Test
    fun `uses the browser only when it finds more`() {
        assertTrue(PlayCapture.shouldUse(listOf(480), listOf(360, 2160)))
        assertTrue(PlayCapture.shouldUse(emptyList(), listOf(720)))
        assertFalse(PlayCapture.shouldUse(listOf(1080), listOf(720, 1080)))
        assertFalse(PlayCapture.shouldUse(listOf(480), emptyList()))
        assertTrue(PlayCapture.worthPlaying(listOf(480, 1080)))
        assertFalse(PlayCapture.worthPlaying(listOf(2160)))
    }

    @Test
    fun `only plain video downloads from general websites`() {
        assertTrue(PlayCapture.eligible(Platform.GENERIC, audioOnly = false, formatId = null, hasItemSelection = false))
        assertFalse(PlayCapture.eligible(Platform.YOUTUBE, false, null, false))
        assertFalse(PlayCapture.eligible(Platform.GENERIC, true, null, false))
        assertFalse(PlayCapture.eligible(Platform.GENERIC, false, "137+140", false))
        assertFalse(PlayCapture.eligible(Platform.GENERIC, false, null, true))
        assertFalse(PlayCapture.eligible(Platform.GENERIC, false, null, false, "https://example.com/files/clip.mp4?x=1"))
        assertTrue(PlayCapture.eligible(Platform.GENERIC, false, null, false, "https://example.com/watch/123"))
    }

    @Test
    fun `direct media links are not played`() {
        assertTrue(PlayCapture.isDirectMedia("https://example.com/a/b/clip.MP4"))
        assertTrue(PlayCapture.isDirectMedia("https://example.com/live/master.m3u8?t=1"))
        assertFalse(PlayCapture.isDirectMedia("https://example.com/video/12345"))
        assertFalse(PlayCapture.isDirectMedia("https://example.com/watch.php?v=a.mp4"))
    }

    @Test
    fun `summary names what was found without urls`() {
        assertEquals(
            "[ALO] Qualities found. Page: 480p. After playing in the browser: 360p, 720p, 2160p. Downloading the best from the browser: 2160p.",
            PlayCapture.summary(listOf(480), listOf(2160, 360, 720), used = true),
        )
        assertEquals(
            "[ALO] Qualities found. Page: no resolution listed. After playing in the browser: no quality list found. Downloading what the page offers.",
            PlayCapture.summary(emptyList(), emptyList(), used = false),
        )
        assertEquals(
            "[ALO] Qualities found. Page: 1080p, 2160p. After playing in the browser: not tried (the page already has 4K). Downloading the best from the page: 2160p.",
            PlayCapture.summary(listOf(1080, 2160), null, used = false),
        )
    }

    @Test
    fun `headers carry the page as referer and its origin`() {
        assertEquals(
            listOf("--referer", "https://www.example.com:8443/v/1?x=2", "--add-headers", "Origin:https://www.example.com:8443"),
            PlayCapture.headerArgs("https://www.example.com:8443/v/1?x=2"),
        )
        assertEquals(
            listOf("--referer", "https://example.com/v", "--add-headers", "Origin:https://example.com"),
            PlayCapture.headerArgs("https://example.com/v"),
        )
    }

    @Test
    fun `title arguments escape yt-dlp syntax`() {
        assertEquals(
            listOf("--parse-metadata", "pre_process:Part 1\\: 100%% fun:%(title)s"),
            PlayCapture.titleArgs("Part 1: 100% fun"),
        )
        assertEquals(listOf("--parse-metadata", "pre_process:%(alo_page_title|Trailer)s:%(title)s"), PlayCapture.titleArgs("Trailer"))
        assertEquals(listOf("--parse-metadata", "pre_process:a b:%(title)s"), PlayCapture.titleArgs("  a\n b "))
        assertEquals(emptyList<String>(), PlayCapture.titleArgs("  "))
        assertEquals(emptyList<String>(), PlayCapture.titleArgs(null))
    }
}
