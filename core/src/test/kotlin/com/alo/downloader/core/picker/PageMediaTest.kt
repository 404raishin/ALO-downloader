package com.alo.downloader.core.picker

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageMediaTest {
    private val page = "https://example.com/gallery/post.html"

    @Test
    fun `offered only for websites where nothing was found`() {
        assertTrue(PageMedia.offerAfterFailure(Platform.GENERIC, FailureReason.UNSUPPORTED_URL))
        assertTrue(PageMedia.offerAfterFailure(Platform.GENERIC, FailureReason.NO_MEDIA))
        assertTrue(PageMedia.offerAfterFailure(Platform.GENERIC, FailureReason.METHODS_OFF))
        assertFalse(PageMedia.offerAfterFailure(Platform.GENERIC, FailureReason.LOGIN_REQUIRED))
        assertFalse(PageMedia.offerAfterFailure(Platform.GENERIC, FailureReason.NETWORK))
        assertFalse(PageMedia.offerAfterFailure(Platform.INSTAGRAM, FailureReason.NO_MEDIA))
        assertFalse(PageMedia.offerAfterFailure(Platform.GENERIC, null))
    }

    @Test
    fun `script result becomes a listing with videos first`() {
        val script = """
            {"title":"My gallery","items":[
              {"u":"/img/a.jpg","s":"img","w":1200,"h":800},
              {"u":"b.png","s":"img","w":40,"h":40},
              {"u":"data:image/png;base64,AAAA","s":"img"},
              {"u":"blob:https://example.com/123","s":"video"},
              {"u":"https://cdn.example.com/v/clip.mp4","s":"video","p":"poster.jpg"},
              {"u":"/img/a.jpg#zoom","s":"link"},
              {"u":"https://example.com/about.html","s":"link"},
              {"u":"https://example.com/full/c.webp","s":"link"},
              {"u":"https://example.com/og.jpg","s":"meta","k":"image"},
              {"u":"https://example.com/anim.gif","s":"img"}
            ]}
        """.trimIndent()
        val network = listOf(
            "https://cdn.example.com/hls/master.m3u8",
            "https://cdn.example.com/hls/720p/index-v1.m3u8",
            "https://cdn.example.com/hls/720p/seg-1.ts",
            "https://cdn.example.com/track.js",
        )
        val listing = PageMedia.listing(PageMedia.parseScript(page, script, network))
        assertEquals(EngineType.BROWSER, listing.engine)
        assertEquals("My gallery", listing.title)
        val urls = listing.items.map { it.url }
        assertEquals(
            listOf(
                "https://cdn.example.com/v/clip.mp4",
                "https://cdn.example.com/hls/master.m3u8",
                "https://cdn.example.com/hls/720p/index-v1.m3u8",
                "https://example.com/img/a.jpg",
                "https://example.com/gallery/b.png",
                "https://example.com/full/c.webp",
                "https://example.com/og.jpg",
                "https://example.com/anim.gif",
            ),
            urls,
        )
        assertEquals((1..urls.size).toList(), listing.items.map { it.index })
        val clip = listing.items.first()
        assertEquals(MediaKind.VIDEO, clip.kind)
        assertEquals("https://example.com/gallery/poster.jpg", clip.thumbnailUrl)
        val a = listing.items.first { it.url == "https://example.com/img/a.jpg" }
        assertEquals(1200, a.width)
        assertEquals(a.url, a.thumbnailUrl)
        assertEquals(MediaKind.GIF, listing.items.last().kind)
        // The small picture is listed but not ticked by default.
        val b = listing.items.first { it.url!!.endsWith("b.png") }
        assertTrue(PickerRules.isLikelyNoise(b))
        assertFalse(b.index in PickerRules.defaultSelection(listing.items))
    }

    @Test
    fun `quoted script result and broken input`() {
        val quoted = "\"{\\\"title\\\":\\\"T\\\",\\\"items\\\":[{\\\"u\\\":\\\"x.jpg\\\",\\\"s\\\":\\\"img\\\"}]}\""
        val scan = PageMedia.parseScript(page, quoted)
        assertEquals("T", scan.title)
        assertEquals(1, scan.finds.size)
        assertTrue(PageMedia.parseScript(page, "null").finds.isEmpty())
        assertTrue(PageMedia.parseScript(page, "not json").finds.isEmpty())
        assertTrue(PageMedia.listing(PageMedia.parseScript(page, null)).items.isEmpty())
    }

    @Test
    fun `resolve keeps only web addresses`() {
        assertEquals("https://example.com/gallery/x%20y.jpg", PageMedia.resolve(page, "x y.jpg"))
        assertEquals("https://other.org/a.png", PageMedia.resolve(page, "//other.org/a.png"))
        assertNull(PageMedia.resolve(page, "javascript:void(0)"))
        assertNull(PageMedia.resolve(page, "data:image/gif;base64,R0lGOD"))
        assertNull(PageMedia.resolve(page, ""))
    }

    @Test
    fun `picked items are stored as addresses and survive the database`() {
        val listing = PageMedia.listing(
            PageMedia.parseScript(page, """{"items":[{"u":"a.jpg","s":"img"},{"u":"v.mp4","s":"video"}]}"""),
        )
        val options = PickerRules.applySelection(DownloadOptions(), listing, setOf(1))!!
        assertEquals(EngineType.BROWSER, options.itemsEngine)
        assertFalse(options.useArchive)
        assertNull(options.playlistItems)
        assertEquals(listOf(PageMediaRef("https://example.com/gallery/v.mp4", MediaKind.VIDEO, "v.mp4")), options.pageMedia)
        assertEquals(options, DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(options)))
        assertEquals(EngineType.BROWSER to false, PickerRules.engineRouting(options, null, true))
    }

    @Test
    fun `a single find is still shown in the picker`() {
        val one = MediaListing(EngineType.BROWSER, listOf(MediaItem(1, MediaKind.IMAGE, url = "https://e.com/a.jpg")))
        assertTrue(PickerRules.shouldShow(Platform.GENERIC, one))
        assertFalse(PickerRules.shouldShow(Platform.GENERIC, one.copy(engine = EngineType.GALLERY_DL)))
        assertFalse(PickerRules.shouldShow(Platform.GENERIC, one.copy(items = emptyList())))
    }

    @Test
    fun `each grab gets a domain folder and a title and date folder`() {
        val utc = java.time.ZoneId.of("UTC")
        val at = java.time.Instant.parse("2026-12-19T12:45:00Z").toEpochMilli()
        assertEquals("example.com/Summer photos 2026-12-19 1245", PageMedia.batchFolder("https://www.example.com/a/b", "Summer photos", at, utc))
        assertEquals("example.com/A_B C 2026-12-19 1245".replace("_", " "), PageMedia.batchFolder("https://example.com/", "A/B: C", at, utc))
        assertEquals("example.com/2026-12-19 1245", PageMedia.batchFolder("https://example.com/", null, at, utc))
        assertEquals("example.com/2026-12-19 1245", PageMedia.batchFolder("https://example.com/", "  ?? ", at, utc))
        assertEquals("example.com/2026-12-19 1245", PageMedia.batchFolder("https://example.com/", "https://example.com/page", at, utc))
        val long = PageMedia.batchFolder("https://example.com/", "x".repeat(200), at, utc)
        assertEquals("example.com/" + "x".repeat(PageMedia.MAX_TITLE_CHARS) + " 2026-12-19 1245", long)
        assertEquals("website/2026-12-19 1245", PageMedia.batchFolder("not a url", null, at, utc))
    }

    @Test
    fun `page title is kept with the picked items`() {
        val listing = PageMedia.listing(PageMedia.parseScript(page, """{"title":"My page","items":[{"u":"a.jpg","s":"img"}]}"""))
        val options = PickerRules.applySelection(DownloadOptions(), listing, setOf(1))!!
        assertEquals("My page", options.pageTitle)
        assertEquals("My page", DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(options)).pageTitle)
    }

    @Test
    fun `typed folder names are made safe and the choice is kept`() {
        assertEquals("My pics/Trip", PageMedia.cleanFolder("  My pics / Trip "))
        assertEquals("a/b", PageMedia.cleanFolder("../a/./b/.."))
        assertEquals("x y", PageMedia.cleanFolder("x:y"))
        assertNull(PageMedia.cleanFolder("  /  "))
        assertNull(PageMedia.cleanFolder(null))
        val at = java.time.Instant.parse("2026-12-19T12:45:00Z").toEpochMilli()
        assertNull(PageMedia.folderFor(page, "T", "", at))
        assertEquals("Mine", PageMedia.folderFor(page, "T", "Mine", at))
        assertTrue(PageMedia.folderFor(page, "Trip", null, at)!!.startsWith("example.com/Trip 2026-12-1"))
        val listing = PageMedia.listing(PageMedia.parseScript(page, """{"items":[{"u":"a.jpg","s":"img"}]}"""))
        val options = PickerRules.applySelection(DownloadOptions(), listing, setOf(1), "Mine/Trip")!!
        assertEquals("Mine/Trip", DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(options)).pageFolder)
        val none = PickerRules.applySelection(DownloadOptions(), listing, setOf(1), "")!!
        assertEquals("", DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(none)).pageFolder)
        assertNull(DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(DownloadOptions())).pageFolder)
    }

    @Test
    fun `engine listings keep a chosen folder and nothing otherwise`() {
        val listing = MediaListing(EngineType.GALLERY_DL, listOf(MediaItem(1, MediaKind.IMAGE), MediaItem(2, MediaKind.IMAGE)))
        val withFolder = PickerRules.applySelection(DownloadOptions(), listing, setOf(1, 2), "example.com/Pics 2026-12-19 1418")!!
        assertEquals("example.com/Pics 2026-12-19 1418", withFolder.pageFolder)
        assertEquals("1-2", withFolder.playlistItems)
        assertNull(PickerRules.applySelection(DownloadOptions(), listing, setOf(1), "")!!.pageFolder)
        assertNull(PickerRules.applySelection(DownloadOptions(), listing, setOf(1), null)!!.pageFolder)
    }
}
