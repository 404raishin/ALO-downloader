package com.alo.downloader.core.picker

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerRulesTest {

    @Test
    fun `only websites and Telegram get the picker`() {
        assertTrue(PickerRules.appliesTo(Platform.GENERIC))
        assertTrue(PickerRules.appliesTo(Platform.TELEGRAM))
        Platform.entries.filter { it != Platform.GENERIC && it != Platform.TELEGRAM }.forEach {
            assertFalse("$it must download directly", PickerRules.appliesTo(it))
        }
    }

    @Test
    fun `picker needs more than one item`() {
        assertFalse(PickerRules.shouldShow(Platform.GENERIC, 0))
        assertFalse(PickerRules.shouldShow(Platform.GENERIC, 1))
        assertTrue(PickerRules.shouldShow(Platform.GENERIC, 2))
        assertTrue(PickerRules.shouldShow(Platform.TELEGRAM, 12))
        assertFalse(PickerRules.shouldShow(Platform.INSTAGRAM, 10))
        assertFalse(PickerRules.shouldShow(Platform.X, 4))
        assertFalse(PickerRules.shouldShow(Platform.YOUTUBE, 50))
    }

    @Test
    fun `rule follows the platform of real links`() {
        fun show(url: String, n: Int) = PickerRules.shouldShow(PlatformResolver.resolve(url), n)
        assertTrue(show("https://example.com/gallery/page.html", 5))
        assertTrue(show("https://t.me/somechannel/123", 3))
        assertTrue(show("https://t.me/somechannel", 20))
        assertFalse(show("https://www.instagram.com/p/ABC123/", 8))
        assertFalse(show("https://x.com/user/status/1", 4))
        assertFalse(show("https://www.reddit.com/gallery/abc", 6))
        assertFalse(show("https://www.pixiv.net/artworks/1", 6))
        assertFalse(show("https://www.bilibili.com/video/BV1", 3))
    }

    @Test
    fun `icons, tiny files and svg are noise, videos never`() {
        val icon = MediaItem(1, MediaKind.IMAGE, width = 32, height = 32)
        val banner = MediaItem(2, MediaKind.IMAGE, width = 1200, height = 90)
        val photo = MediaItem(3, MediaKind.IMAGE, width = 1600, height = 1200)
        val tinyGif = MediaItem(4, MediaKind.GIF, sizeBytes = 43)
        val bigGif = MediaItem(5, MediaKind.GIF, sizeBytes = 2_000_000)
        val svg = MediaItem(6, MediaKind.IMAGE, url = "https://example.com/logo.svg?v=2")
        val unknown = MediaItem(7, MediaKind.IMAGE, url = "https://example.com/photo.jpg")
        val smallVideo = MediaItem(8, MediaKind.VIDEO, width = 64, height = 64, sizeBytes = 100)
        assertTrue(PickerRules.isLikelyNoise(icon))
        assertTrue(PickerRules.isLikelyNoise(banner))
        assertFalse(PickerRules.isLikelyNoise(photo))
        assertTrue(PickerRules.isLikelyNoise(tinyGif))
        assertFalse(PickerRules.isLikelyNoise(bigGif))
        assertTrue(PickerRules.isLikelyNoise(svg))
        assertFalse(PickerRules.isLikelyNoise(unknown))
        assertFalse(PickerRules.isLikelyNoise(smallVideo))
    }

    @Test
    fun `default selection skips noise but never leaves nothing ticked`() {
        val items = listOf(
            MediaItem(1, MediaKind.VIDEO),
            MediaItem(2, MediaKind.IMAGE, width = 16, height = 16),
            MediaItem(3, MediaKind.IMAGE, width = 800, height = 600),
            MediaItem(4, MediaKind.GIF, sizeBytes = 900),
        )
        assertEquals(setOf(1, 3), PickerRules.defaultSelection(items))
        val allNoise = listOf(MediaItem(1, MediaKind.IMAGE, width = 10, height = 10), MediaItem(2, MediaKind.GIF, sizeBytes = 5))
        assertEquals(setOf(1, 2), PickerRules.defaultSelection(allNoise))
        assertEquals(emptySet<Int>(), PickerRules.defaultSelection(emptyList()))
    }

    private val listing = MediaListing(EngineType.GALLERY_DL, (1..8).map { MediaItem(it, MediaKind.IMAGE) })

    @Test
    fun `selection becomes a range bound to the listing engine`() {
        val base = DownloadOptions(audioOnly = true, proxy = "http://p:1")
        val options = PickerRules.applySelection(base, listing, listOf(5, 1, 2, 3, 8))!!
        assertTrue(options.downloadPlaylist)
        assertEquals("1-3,5,8", options.playlistItems)
        assertEquals(EngineType.GALLERY_DL, options.itemsEngine)
        // Everything else is kept.
        assertTrue(options.audioOnly)
        assertEquals("http://p:1", options.proxy)
    }

    @Test
    fun `empty or unknown selection downloads nothing`() {
        assertNull(PickerRules.applySelection(DownloadOptions(), listing, emptyList()))
        assertNull(PickerRules.applySelection(DownloadOptions(), listing, listOf(0, 9, 42)))
        assertEquals("2", PickerRules.applySelection(DownloadOptions(), listing, listOf(2, 99))!!.playlistItems)
    }

    @Test
    fun `a picked selection pins its engine and turns fallback off`() {
        val picked = PickerRules.applySelection(DownloadOptions(), listing, listOf(1))!!
        assertEquals(EngineType.GALLERY_DL to false, PickerRules.engineRouting(picked, null, true))
        assertEquals(EngineType.GALLERY_DL to false, PickerRules.engineRouting(picked, EngineType.YT_DLP, true))
        assertEquals(EngineType.YT_DLP to true, PickerRules.engineRouting(DownloadOptions(), EngineType.YT_DLP, true))
        assertEquals(null to false, PickerRules.engineRouting(DownloadOptions(), null, false))
    }

    @Test
    fun `picked indices only apply to the engine that listed them`() {
        val tg = PickerRules.applySelection(
            DownloadOptions(),
            MediaListing(EngineType.TELEGRAM, (1..6).map { MediaItem(it, MediaKind.IMAGE) }),
            listOf(2, 4, 5),
        )!!
        assertEquals(setOf(2, 4, 5), PickerRules.pickedIndices(tg, EngineType.TELEGRAM))
        assertNull(PickerRules.pickedIndices(tg, EngineType.YT_DLP))
        // A playlist range from the format sheet is not a Telegram selection.
        assertNull(PickerRules.pickedIndices(DownloadOptions(downloadPlaylist = true, playlistItems = "1-3"), EngineType.TELEGRAM))
    }

    @Test
    fun `media kind from extensions and urls`() {
        assertEquals(MediaKind.GIF, MediaKind.fromUrl("https://cdn.example.com/a/b/anim.GIF?x=1"))
        assertEquals(MediaKind.VIDEO, MediaKind.fromUrl("https://cdn.example.com/v.mp4#t=3"))
        assertEquals(MediaKind.IMAGE, MediaKind.fromUrl("https://cdn.example.com/p.webp"))
        assertEquals(MediaKind.AUDIO, MediaKind.fromExtension("m4a"))
        assertEquals(MediaKind.OTHER, MediaKind.fromExtension("zip"))
        assertNull(MediaKind.fromUrl("https://example.com/watch"))
        assertNull(MediaKind.fromUrl(null))
        assertEquals(MediaKind.IMAGE, MediaKind.fromUrl("holiday photo 1.jpg"))
    }
}

class MediaItemDetailsTest {
    @Test
    fun `details join what is known`() {
        assertEquals("1920×1080 · 1:05 · 2.0 MB", MediaItemDetails.text(MediaItem(1, MediaKind.VIDEO, width = 1920, height = 1080, durationSeconds = 65, sizeBytes = 2L * 1024 * 1024)))
        assertEquals("1:01:01", MediaItemDetails.duration(3661))
        assertEquals("", MediaItemDetails.text(MediaItem(1, MediaKind.IMAGE)))
        assertNull(MediaItemDetails.duration(0))
        assertNull(MediaItemDetails.resolution(MediaItem(1, MediaKind.IMAGE, width = 10)))
    }
}
